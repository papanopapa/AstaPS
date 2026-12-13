package emu.grasscutter.scripts;

import emu.grasscutter.*;
import emu.grasscutter.config.Configuration;
import emu.grasscutter.game.dungeons.challenge.enums.*;
import emu.grasscutter.game.props.*;
import emu.grasscutter.game.quest.enums.QuestState;
import emu.grasscutter.scripts.constants.*;
import emu.grasscutter.scripts.data.SceneMeta;
import emu.grasscutter.scripts.serializer.*;
import emu.grasscutter.utils.FileUtils;
import java.io.*;
import java.lang.ref.SoftReference;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import javax.script.*;
import lombok.Getter;
import org.luaj.vm2.*;
import org.luaj.vm2.lib.*;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;
import org.luaj.vm2.script.*;

public class ScriptLoader {
    private static ScriptEngineManager sm;
    @Getter private static LuaScriptEngine engine;
    @Getter private static Serializer serializer;
    @Getter private static ScriptLib scriptLib;
    @Getter private static LuaValue scriptLibLua;

    /** Metatable ({@code __index -> ScriptLib}) shared by every per-call context table. */
    private static volatile LuaTable scriptContextMetatable;

    /** suggest GC to remove it if the memory is less */
    private static Map<String, SoftReference<String>> scriptSources = new ConcurrentHashMap<>();

    private static Map<String, SoftReference<CompiledScript>> scriptsCache =
            new ConcurrentHashMap<>();

    /** sceneId - SceneMeta */
    /** The globals every per-script environment is copied from. */
    private static Globals baseGlobals;

    private static Map<Integer, SoftReference<SceneMeta>> sceneMetaCache =
            new ConcurrentHashMap<>();

    private static final AtomicReference<Bindings> currentBindings = new AtomicReference<>(null);
    private static final AtomicReference<ScriptContext> currentContext =
            new AtomicReference<>(null);

    /** How many scripts have gone missing under each folder, so far this run. */
    private static final Map<String, Integer> missingScripts = new ConcurrentHashMap<>();

    /**
     * Reports a script that is not on disk.
     *
     * <p>A scene whose group scripts were never shipped asks for hundreds of them, on every single
     * load. That is routine rather than an error, so all misses are logged at debug; the per-folder
     * counts stay available through {@link #getMissingScripts()}.
     */
    private static void reportMissingScript(String path) {
        var cut = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        var folder = cut > 0 ? path.substring(0, cut) : path;

        int missing = missingScripts.merge(folder, 1, Integer::sum);
        if (missing == 1) {
            Grasscutter.getLogger().debug("Could not find script at path {}", path);
        } else {
            Grasscutter.getLogger()
                    .debug(
                            "Could not find script at path {} ({} missing under {})",
                            path,
                            missing,
                            folder);
        }
    }

    /** How many scripts are missing, by folder - {@code /reload} and friends can report it. */
    public static Map<String, Integer> getMissingScripts() {
        return Collections.unmodifiableMap(missingScripts);
    }

    /**
     * Initializes the script engine, once.
     *
     * <p>A second call returns rather than throwing. ResourceLoader.loadAll only marks itself done
     * at the very end, so any resource that fails to parse leaves the flag false while this engine
     * is already up; the next loadAll then re-entered here and killed the process with "already
     * initialized", burying the parse error that actually caused it under an unrelated one.
     */
    public static synchronized void init() throws Exception {
        if (sm != null) return;

        // Create script engine
        ScriptLoader.sm = new ScriptEngineManager();
        var engine = ScriptLoader.engine = (LuaScriptEngine) sm.getEngineByName("luaj");
        ScriptLoader.serializer = new LuaSerializer();

        // Set the Lua context.
        var ctx = new LuajContext(true, false);
        ctx.setBindings(engine.createBindings(), ScriptContext.ENGINE_SCOPE);
        engine.setContext(ctx);
        ScriptLoader.baseGlobals = ctx.globals;

        // Set the 'require' function handler.
        ctx.globals.set("require", new RequireFunction());

        addEnumByIntValue(ctx, EntityType.values(), "EntityType");
        addEnumByIntValue(ctx, QuestState.values(), "QuestState");
        addEnumByIntValue(ctx, ElementType.values(), "ElementType");

        addEnumByOrdinal(ctx, GroupKillPolicy.values(), "GroupKillPolicy");
        addEnumByOrdinal(ctx, SealBattleType.values(), "SealBattleType");
        addEnumByOrdinal(ctx, FatherChallengeProperty.values(), "FatherChallengeProperty");
        addEnumByOrdinal(ctx, ChallengeEventMarkType.values(), "ChallengeEventMarkType");
        addEnumByOrdinal(ctx, VisionLevelType.values(), "VisionLevelType");

        ctx.globals.set(
                "EventType",
                CoerceJavaToLua.coerce(
                        new EventType())); // TODO - make static class to avoid instantiating a new
        // class every
        // scene
        ctx.globals.set("GadgetState", CoerceJavaToLua.coerce(new ScriptGadgetState()));
        ctx.globals.set("RegionShape", CoerceJavaToLua.coerce(new ScriptRegionShape()));

        scriptLib = new ScriptLib();
        scriptLibLua = CoerceJavaToLua.coerce(scriptLib);
        var scriptLibStub = withMissingApiStubs(scriptLibLua);
        ctx.globals.set("ScriptLib", scriptLibStub);
    }

    /**
     * Builds the first argument every scene/entity script receives as {@code context}.
     *
     * <p>It used to be {@link ScriptLib} itself, so the data fields scripts read directly off it -
     * {@code context.source_entity_id}, {@code context.target_entity_id}, {@code context.param1..3} -
     * were always nil. Thirty-odd shipped scripts (rotating cubes, monument puzzles, fishing, the
     * BlackBoxPlay modules) compare those ids to {@code GetEntityIdByConfigId} before doing anything,
     * so their handlers could never fire. A fresh table per call exposes the fields while still
     * resolving every {@code context.SomeApi(...)} through the shared ScriptLib metatable.
     */
    public static LuaValue buildScriptContext() {
        if (scriptLib == null) {
            return scriptLibLua == null ? LuaValue.NIL : scriptLibLua;
        }

        var context = new LuaTable();
        var params = scriptLib.getCurrentCallParams();
        if (params != null) {
            context.set("source_entity_id", params.source_eid);
            context.set("target_entity_id", params.target_eid);
            context.set("param1", params.param1);
            context.set("param2", params.param2);
            context.set("param3", params.param3);
            context.set("group_id", params.group_id);
            context.set("event_type", params.type);
            if (params.source != null) {
                context.set("event_source", params.source);
            }
        }

        context.setmetatable(contextMetatable());
        return context;
    }

    /** Names already reported as unimplemented, so the log does not drown. */
    private static final Set<String> reportedMissingApis =
            Collections.synchronizedSet(new HashSet<>());

    /**
     * Wraps the coerced {@link ScriptLib} userdata so that any API the Java side does not
     * implement resolves to a no-op returning 0 instead of {@code nil}.
     *
     * <p>7.2 quest/scene scripts call a lot of helpers AstaPS never implemented (for example
     * {@code SetGroupDead}). A {@code nil} call throws inside the action callback and aborts the
     * whole trigger, which is why gadgets, puzzles and chests silently stop responding until the
     * group is reloaded. Returning 0 keeps the script's happy path alive.
     */
    private static LuaValue withMissingApiStubs(LuaValue backing) {
        var index =
                new VarArgFunction() {
                    @Override
                    public Varargs invoke(Varargs args) {
                        var key = args.arg(2);
                        var resolved = backing.get(key);
                        if (!resolved.isnil()) {
                            return bindScriptLibMember(backing, resolved, key.tojstring());
                        }
                        var name = key.tojstring();
                        if (reportedMissingApis.add(name)) {
                            Grasscutter.getLogger()
                                    .warn(
                                            "[LUA] ScriptLib.{} is not implemented; returning 0 so the script can continue.",
                                            name);
                        }
                        return missingApiStub();
                    }
                };
        var metatable = new LuaTable();
        metatable.set("__index", index);
        var wrapper = new LuaTable();
        wrapper.setmetatable(metatable);
        return wrapper;
    }

    private static LuaValue missingApiStub() {
        return new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs stubArgs) {
                return LuaValue.ZERO;
            }
        };
    }

    /**
     * Binds a ScriptLib method so it can be called through a context table.
     *
     * <p>LuaJ requires the first argument of a coerced Java instance method to be the instance
     * itself. Scene scripts are written for the reference server, where {@code context} <em>is</em>
     * the ScriptLib userdata, so every call passes it explicitly:
     * {@code ScriptLib.GetGroupVariableValue(context, "x")}. Once {@code context} became a table the
     * first argument no longer satisfied that check ("userdata expected, got table") and every such
     * call failed. Here the context argument is dropped and the real ScriptLib userdata is prepended
     * in its place, keeping both spellings - with and without the leading {@code context} - working.
     */
    private static LuaValue bindScriptLibMember(LuaValue backing, LuaValue member, String name) {
        if (member == null || !member.isfunction()) {
            return member;
        }

        var cached = boundMembers.get(name);
        if (cached != null) return cached;

        var bound =
                new VarArgFunction() {
                    @Override
                    public Varargs invoke(Varargs args) {
                        var start = 1;
                        if (args.narg() >= 1) {
                            var first = args.arg(1);
                            if (first.istable() && first.getmetatable() == scriptContextMetatable) {
                                start = 2;
                            }
                        }
                        var count = Math.max(0, args.narg() - start + 1);
                        var forwarded = new LuaValue[count + 1];
                        forwarded[0] = backing;
                        for (var i = 0; i < count; i++) {
                            forwarded[i + 1] = args.arg(start + i);
                        }
                        return member.invoke(LuaValue.varargsOf(forwarded));
                    }
                };
        boundMembers.put(name, bound);
        return bound;
    }

    /** Bound member wrappers, keyed by the member's string form; ScriptLib is a singleton. */
    private static final Map<String, LuaValue> boundMembers = new ConcurrentHashMap<>();

    /** The metatable every context table carries; the marker bound methods look for. */
    private static LuaTable contextMetatable() {
        var metatable = scriptContextMetatable;
        if (metatable != null) return metatable;

        synchronized (ScriptLoader.class) {
            if (scriptContextMetatable != null) return scriptContextMetatable;

            var created = new LuaTable();
            created.set(
                    "__index",
                    new TwoArgFunction() {
                        @Override
                        public LuaValue call(LuaValue table, LuaValue key) {
                            var member = scriptLibLua.get(key);
                            if (member.isnil()) {
                                var name = key.tojstring();
                                if (reportedMissingApis.add(name)) {
                                    Grasscutter.getLogger()
                                            .warn(
                                                    "[LUA] ScriptLib.{} is not implemented; returning 0 so the script can continue.",
                                                    name);
                                }
                                return missingApiStub();
                            }
                            return bindScriptLibMember(scriptLibLua, member, key.tojstring());
                        }
                    });
            scriptContextMetatable = created;
            return created;
        }
    }


    private static <T extends Enum<T>> void addEnumByOrdinal(
            LuajContext ctx, T[] enumArray, String name) {
        LuaTable table = new LuaTable();
        Arrays.stream(enumArray)
                .forEach(e -> {
                    table.set(e.name(), e.ordinal());
                    table.set(e.name().toUpperCase(), e.ordinal());
                });
        ctx.globals.set(name, table);
    }

    private static <T extends Enum<T> & IntValueEnum> void addEnumByIntValue(
            LuajContext ctx, T[] enumArray, String name) {
        LuaTable table = new LuaTable();
        Arrays.stream(enumArray)
                .forEach(e -> {
                    table.set(e.name(), e.getValue());
                    table.set(e.name().toUpperCase(), e.getValue());
                });
        ctx.globals.set(name, table);
    }

    public static <T> Optional<T> tryGet(SoftReference<T> softReference) {
        try {
            return Optional.ofNullable(softReference.get());
        } catch (NullPointerException npe) {
            return Optional.empty();
        }
    }

    /**
     * Performs a smart evaluation. This allows for 'require' to work.
     *
     * @param script The script to evaluate.
     * @param bindings The bindings to use.
     * @return The result of the evaluation.
     */
    public static Object eval(CompiledScript script, Bindings bindings) throws ScriptException {
        // Nested requires (one Common module requiring another) run while the outer evaluation is
        // still using the bindings; clearing the reference in the inner call used to leave the outer
        // module's remaining requires evaluating into the engine's own globals, where their
        // definitions were lost.
        var previous = currentBindings.get();
        currentBindings.set(bindings);
        try {
            return script.eval(bindings);
        } finally {
            currentBindings.set(previous);
        }
    }

    static final class RequireFunction extends OneArgFunction {
        @Override
        public LuaValue call(LuaValue arg) {
            // Resolve the script path.
            var scriptName = arg.checkjstring();
            var scriptPath = "Common/" + scriptName + ".lua";

            // Load & compile the script.
            var script = ScriptLoader.getScript(scriptPath);
            if (script == null) {
                return LuaValue.NONE;
            }

            // Append the script to the context.
            try {
                var bindings = currentBindings.get();

                if (bindings != null) {
                    ScriptLoader.eval(script, bindings);
                } else {
                    script.eval();
                }
            } catch (Exception exception) {
                if (DebugConstants.LOG_MISSING_LUA_SCRIPTS) {
                    Grasscutter.getLogger()
                            .error(
                                    "Loading script {} failed! - {}",
                                    scriptPath,
                                    exception.getLocalizedMessage());
                }
            }

            // TODO: What is the proper return value?
            return LuaValue.NONE;
        }
    }

    /**
     * Loads the sources of a script.
     *
     * @param path The path of the script.
     * @return The sources of the script.
     */
    public static String readScript(String path) {
        return readScript(path, false);
    }

    /**
     * Loads the sources of a script.
     *
     * @param path The path of the script.
     * @param useAbsPath Use path as-is; don't look under Scripts resources.
     * @return The sources of the script.
     */
    public static String readScript(String path, boolean useAbsPath) {
        // Check if the path is cached.
        var cached = ScriptLoader.tryGet(ScriptLoader.scriptSources.get(path));
        if (cached.isPresent()) {
            return cached.get();
        }

        // Attempt to load the script.
        var scriptPath = useAbsPath ? Paths.get(path) : FileUtils.getScriptPath(path);
        if (!Files.exists(scriptPath)) {
            reportMissingScript(path);
            return null;
        }

        try {
            var source = Files.readString(scriptPath);
            ScriptLoader.scriptSources.put(path, new SoftReference<>(source));

            return source;
        } catch (IOException exception) {
            Grasscutter.getLogger()
                    .error("Loading script {} failed! - {}", path, exception.getLocalizedMessage());
            return null;
        }
    }

    static String extractRequiredScriptName(String line) {
        if (line == null) return null;

        var trimmed = line.strip();
        if (!trimmed.startsWith("require")) return null;

        // Do not rely on fixed offsets. Splitting CRLF text on "\\n" leaves a trailing
        // '\\r', which previously made the closing quote part of the script path.
        int firstQuote = trimmed.indexOf('"');
        int lastQuote = trimmed.lastIndexOf('"');
        if (firstQuote < 0 || lastQuote <= firstQuote) return null;

        return trimmed.substring(firstQuote + 1, lastQuote);
    }

    /** How deep nested module requires are followed before they are left to run time. */
    private static final int MAX_REQUIRE_DEPTH = 8;

    /**
     * Replaces {@code require "X"} lines with the source of {@code Common/X.lua}, recursively.
     *
     * <p>Generated modules read locals declared by the group script ({@code defs}, {@code base_info}),
     * which only works when the module's code ends up in the same chunk. A module inlined once is
     * skipped, so a diamond include does not define its globals twice.
     */
    static String inlineRequiredScripts(
            String sources, boolean useAbsPath, Set<String> inlined, int depth) {
        if (sources == null || depth > MAX_REQUIRE_DEPTH || !sources.contains("require")) {
            return sources;
        }

        var output = new StringBuilder(sources.length());
        for (var line : sources.split("\n")) {
            var scriptName = extractRequiredScriptName(line);
            if (scriptName == null) {
                output.append(line).append('\n');
                continue;
            }

            var scriptPath = "Common/" + scriptName + ".lua";
            var scriptSource = readScript(scriptPath, useAbsPath);
            if (scriptSource == null) continue;
            if (!inlined.add(scriptPath)) continue;

            output.append(inlineRequiredScripts(scriptSource, useAbsPath, inlined, depth + 1))
                    .append('\n');
        }
        return output.toString();
    }

    /**
     * Fetches a script and compiles it, or uses the cached varient.
     *
     * @param path The path of the script.
     * @return The compiled script.
     */
    public static CompiledScript getScript(String path) {
        return getScript(path, false);
    }

    /**
     * Fetches a script and compiles it, or uses the cached varient.
     *
     * @param path The path of the script.
     * @param useAbsPath Use path as-is; don't look under Scripts resources.
     * @return The compiled script.
     */
    public static CompiledScript getScript(String path, boolean useAbsPath) {
        // Check if the script is cached.
        var sc = ScriptLoader.tryGet(ScriptLoader.scriptsCache.get(path));
        if (sc.isPresent()) {
            return sc.get();
        }

        // The engine may not be initialized yet (early startup, unit tests). Without the template
        // globals a prototype cannot be compiled, and the callers already treat null as a missing
        // script, so do not turn this into a NullPointerException.
        if (ScriptLoader.baseGlobals == null) {
            Grasscutter.getLogger()
                    .debug("Script engine is not initialized; cannot load script {}.", path);
            return null;
        }

        try {
            // Load the script sources. fastRequire now only decides whether Common scripts are
            // inlined - the compile path is shared, because a prototype is what lets each
            // evaluation get its own environment.
            var sources = ScriptLoader.readScript(path, useAbsPath);
            if (sources == null) return null;

            // Check to see if the script references other scripts.
            // Inline Common modules into the script that requires them. A module can require another
            // module (LightSquare_V2 -> LightSquare), and the generated modules read the group
            // script's file-local `defs`; only textual inlining puts them in that chunk's scope, so
            // this has to recurse rather than leave nested requires for run time.
            if (!Configuration.FAST_REQUIRE && sources.contains("require")) {
                sources = inlineRequiredScripts(sources, useAbsPath, new HashSet<>(), 0);
            }

            // Compile a prototype rather than a closure. The closure is built per evaluation,
            // against its own globals.
            var prototype =
                    ScriptLoader.baseGlobals.compilePrototype(new StringReader(sources), path);
            CompiledScript script = new IsolatedCompiledScript(prototype);

            // Cache the script.
            ScriptLoader.scriptsCache.put(path, new SoftReference<>(script));
            return script;
        } catch (Exception e) {
            Grasscutter.getLogger()
                    .error("Loading script {} failed! - {}", path, e.getLocalizedMessage());
            return null;
        }
    }

    /**
     * Builds a private Lua environment for one set of bindings.
     *
     * <p>LuaJ's script engine keeps ONE Globals for every script and just re-points its metatable
     * at whichever bindings ran last. Group scripts evaluated at different times therefore see each
     * other's globals - `gadgets`, `monsters`, `defs` - and the loser fails with "attempt to index
     * ? (a nil value)", nondeterministically, depending on load order. Each script gets its own
     * copy of the template instead, with a metatable bound to its own bindings for good.
     */
    private static Globals createScriptGlobals(Bindings bindings) {
        var globals = new Globals();

        // Copy the library globals - math, string, ScriptLib, EventType and friends.
        for (var key : ScriptLoader.baseGlobals.keys()) {
            globals.rawset(key, ScriptLoader.baseGlobals.rawget(key));
        }
        // _G has to name the new environment, not the template it came from.
        globals.rawset("_G", globals);
        globals.setmetatable(new BindingsMetatable(bindings));

        return globals;
    }

    private static final class BindingsMetatable extends LuaTable {
        private BindingsMetatable(Bindings bindings) {
            this.rawset(
                    LuaValue.INDEX,
                    new TwoArgFunction() {
                        @Override
                        public LuaValue call(LuaValue table, LuaValue key) {
                            if (!key.isstring()) return LuaValue.NIL;
                            var value = bindings.get(key.tojstring());
                            if (value == null) return LuaValue.NIL;
                            if (value instanceof LuaValue luaValue) return luaValue;
                            return CoerceJavaToLua.coerce(value);
                        }
                    });
            this.rawset(
                    LuaValue.NEWINDEX,
                    new ThreeArgFunction() {
                        @Override
                        public LuaValue call(LuaValue table, LuaValue key, LuaValue value) {
                            if (!key.isstring()) return LuaValue.NIL;
                            var keyString = key.tojstring();
                            if (value.isnil()) {
                                bindings.remove(keyString);
                            } else {
                                bindings.put(keyString, value);
                            }
                            return LuaValue.NONE;
                        }
                    });
        }
    }

    /** A cached prototype whose closure is rebuilt, with fresh globals, for every evaluation. */
    private static final class IsolatedCompiledScript extends CompiledScript {
        private final Prototype prototype;

        private IsolatedCompiledScript(Prototype prototype) {
            this.prototype = prototype;
        }

        @Override
        public Object eval(Bindings bindings) throws ScriptException {
            try {
                new LuaClosure(this.prototype, createScriptGlobals(bindings)).invoke(LuaValue.NONE);
                return null;
            } catch (LuaError error) {
                throw new ScriptException(error);
            }
        }

        @Override
        public Object eval(ScriptContext context) throws ScriptException {
            var bindings = context.getBindings(ScriptContext.ENGINE_SCOPE);
            if (bindings == null) {
                bindings = ScriptLoader.getEngine().getBindings(ScriptContext.ENGINE_SCOPE);
            }
            return this.eval(bindings);
        }

        @Override
        public ScriptEngine getEngine() {
            return ScriptLoader.getEngine();
        }
    }

    public static SceneMeta getSceneMeta(int sceneId) {
        return tryGet(sceneMetaCache.get(sceneId))
                .orElseGet(() -> {
                    var instance = SceneMeta.of(sceneId);
                    sceneMetaCache.put(sceneId, new SoftReference<>(instance));
                    return instance;
                });
    }
}
