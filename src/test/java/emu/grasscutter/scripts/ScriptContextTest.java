package emu.grasscutter.scripts;

import static org.junit.jupiter.api.Assertions.*;

import emu.grasscutter.ServerResourceFixture;
import emu.grasscutter.scripts.constants.EventType;
import emu.grasscutter.scripts.data.ScriptArgs;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.luaj.vm2.script.LuajContext;

/**
 * Guards the per-call script context.
 *
 * <p>Scene scripts read {@code context.source_entity_id}/{@code target_entity_id} directly and call
 * the library as {@code ScriptLib.GetX(context, ...)}. Both stopped working when the context was a
 * plain LuaLib userdata without data fields, and again when it became a table that the coerced Java
 * methods rejected.
 */
@ExtendWith(ServerResourceFixture.class)
final class ScriptContextTest {

    @BeforeAll
    static void loadScriptEngine() throws Exception {
        ScriptLoader.init();
    }

    @Test
    @DisplayName("the context exposes the event ids the rotating-cube scripts compare")
    void contextExposesEventIds() {
        var params =
                new ScriptArgs(133210058, EventType.EVENT_NONE, 58001, 70330081)
                        .setSourceEntityId(1111)
                        .setTargetEntityId(2222)
                        .setParam3(9);

        ScriptLoader.getScriptLib()
                .withCallParams(
                        params,
                        () -> {
                            var context = ScriptLoader.buildScriptContext();

                            assertEquals(1111, context.get("source_entity_id").toint());
                            assertEquals(2222, context.get("target_entity_id").toint());
                            assertEquals(58001, context.get("param1").toint());
                            assertEquals(9, context.get("param3").toint());
                            assertEquals(133210058, context.get("group_id").toint());
                            return null;
                        });
    }

    @Test
    @DisplayName("context.SomeApi() and context.SomeApi(context, ...) both reach ScriptLib")
    void contextCallsScriptLibWithAndWithoutExplicitContext() {
        ScriptLoader.getScriptLib()
                .withCallParams(
                        new ScriptArgs(133210058, EventType.EVENT_NONE),
                        () -> {
                            var context = ScriptLoader.buildScriptContext();

                            assertEquals(0, context.get("GetDungeonId").call().toint());
                            assertEquals(0, context.get("GetDungeonId").call(context).toint());
                            return null;
                        });
    }

    @Test
    @DisplayName("the global ScriptLib binding still accepts a context table")
    void globalScriptLibAcceptsContextTable() {
        ScriptLoader.getScriptLib()
                .withCallParams(
                        new ScriptArgs(133210058, EventType.EVENT_NONE),
                        () -> {
                            var engineContext =
                                    (LuajContext) ScriptLoader.getEngine().getContext();
                            engineContext.globals.set(
                                    "probeContext", ScriptLoader.buildScriptContext());

                            var result =
                                    engineContext.globals
                                            .load(
                                                    "return ScriptLib.GetDungeonId(probeContext)",
                                                    "probe")
                                            .call();
                            assertEquals(0, result.toint());
                            return null;
                        });
    }
}
