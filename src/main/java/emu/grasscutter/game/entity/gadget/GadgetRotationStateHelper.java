package emu.grasscutter.game.entity.gadget;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.config.Configuration;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.scripts.constants.ScriptGadgetState;

/**
 * Keeps a rotating gear worktop in step with the poses its group script expects.
 *
 * <p>A compass crane (gadget 70360048, {@code SceneObj_Gear_Other_Compass}) is moved to {@code
 * Action01/02/03} when the player picks the rotate option, and the pose it ends in is reported by
 * the client's own ability invocation. Whenever that invocation is missed - a dropped packet, a
 * re-login mid-animation, a client that runs the animation locally - the gadget stays in an {@code
 * Action} state. The authored group scripts only ever test {@code Default}, {@code GearStop},
 * {@code GearAction1} and {@code GearAction2}, so no rotate option matches any more and the crane
 * stops responding until the whole group is reloaded.
 *
 * <p>Group 133103010 also spells the rotate option out twice - an unconditional handler that sets
 * {@code Action01}, and one handler per pose that sets {@code Action02/03/StatueActive}. Both are
 * subscribed to the same option, so the last one to run wins, and the pose the crane is left on
 * depends on the order the script engine happens to dispatch them in. The rotate chain is
 * therefore driven from the pose this server tracks instead of from the script: one animation is
 * played per option, and the pose it ends in is what lets the next option be selected. The last
 * step - {@code GearAction2} - is accepted by turning the crane to {@code GearStart}, the state
 * the group script's seal trigger waits for.
 */
public final class GadgetRotationStateHelper {
    /** Longer than any of the authored rotate animations, so it never cuts one short. */
    private static final double SETTLE_DELAY_SECONDS = 3.0d;

    /** How long the script thread is given to run an option handler and set its pose. */
    private static final double SCRIPT_DELAY_SECONDS = 0.5d;

    /** Long enough for the option reply to reach the client before the animation starts. */
    private static final double ROTATION_START_DELAY_SECONDS = 0.2d;

    /** The compass crane: the only gear worktop that cycles through four rotations. */
    private static final String COMPASS_GADGET_JSON = "SceneObj_Gear_Other_Compass";

    /** The rotate option group 133103010 puts on every crane; removing it accepts the crane. */
    private static final int ROTATE_OPTION = 31;

    private GadgetRotationStateHelper() {}

    /**
     * Turns a compass crane one step, if that is what the player just picked an option on.
     *
     * <p>The step is resolved from the pose the crane is resting in; a crane still playing its
     * previous rotation is settled on that pose first, so every press advances exactly one step.
     *
     * @param optionId the worktop option the player picked.
     * @return whether {@code gadget} is a compass crane, in which case the caller must not also
     *     deliver the option to the group script.
     */
    public static boolean startRotation(EntityGadget gadget, int optionId) {
        if (!isCompassCrane(gadget) || optionId != ROTATE_OPTION) return false;

        var scene = gadget.getScene();
        if (scene == null || !offersRotateOption(gadget)) return false;

        int pose = poseOf(gadget.getState());
        if (pose < 0) return false;

        int animation = animationFor(pose);
        int next = nextPose(pose);

        // The animation starts from a resting pose; a crane left mid-animation must not rotate
        // twice.
        if (pose != gadget.getState()) gadget.updateState(pose);

        Grasscutter.getLogger()
                .debug(
                        "[CRANE] turn cfg={} pose={} animation={} next={}",
                        gadget.getConfigId(),
                        pose,
                        animation,
                        next < 0 ? "accept" : String.valueOf(next));

        scene.getScheduler()
                .scheduleDelayedTask(
                        () -> {
                            if (scene.getEntityById(gadget.getId()) != gadget) return;
                            if (!offersRotateOption(gadget)) return;

                            gadget.updateState(animation);
                            scene.getScheduler()
                                    .scheduleDelayedTask(
                                            () -> finishRotation(gadget, animation, next),
                                            delayTicks(SETTLE_DELAY_SECONDS));
                        },
                        delayTicks(ROTATION_START_DELAY_SECONDS));
        return true;
    }

    /**
     * Ends the rotation a crane just played: the pose it settled in, or {@code GearStart} when it
     * was the last step of the authored chain.
     */
    private static void finishRotation(EntityGadget gadget, int animation, int next) {
        var scene = gadget.getScene();
        if (scene == null || scene.getEntityById(gadget.getId()) != gadget) return;
        // The group script removes the option once it accepts the crane, so a crane without
        // options has already been taken and must be left alone.
        if (!offersRotateOption(gadget)) return;
        // Another rotation was selected while this one was playing; it owns the crane now.
        if (gadget.getState() != animation) return;

        if (next < 0) {
            // The author leaves the crane on the activation pose and waits for the client to say
            // it ended up aligned; that report never reaches this server, so the pose tracked here
            // is accepted instead.
            Grasscutter.getLogger().debug("[CRANE] accept cfg={}", gadget.getConfigId());
            gadget.updateState(ScriptGadgetState.GearStart);
            return;
        }

        gadget.updateState(next);
    }

    /**
     * Repairs a compass crane that was cached mid-rotation, before the client draws it.
     *
     * <p>The group instance caches every gadget state, so a crane abandoned in an {@code Action}
     * pose comes back that way on the next load and no option matches it any more.
     */
    public static void normalizeState(EntityGadget gadget) {
        if (!isCompassCrane(gadget)) return;

        int pose = poseOf(gadget.getState());
        if (pose < 0 || pose == gadget.getState()) return;

        // setState, not updateState: nothing is watching a gadget that is still being created.
        gadget.setState(pose);
    }

    /**
     * Ends a rotation that is still playing, so the option the player just picked can be evaluated
     * against a resting state.
     *
     * @return whether a transient state was settled.
     */
    public static boolean settleBeforeNextOption(EntityGadget gadget) {
        var resting = ScriptGadgetState.restingStateFor(gadget.getState());
        if (resting < 0) return false;

        gadget.updateState(resting);
        return true;
    }

    /**
     * Schedules the pose a rotation ends in, for every gear worktop that is not a compass crane.
     *
     * <p>The option handler runs on the script thread, so the animation state only appears after
     * the packet handler returned; reading it immediately would always see the old pose and settle
     * nothing.
     */
    public static void scheduleSettle(EntityGadget gadget) {
        var scene = gadget.getScene();
        if (scene == null) return;

        scene.getScheduler()
                .scheduleDelayedTask(
                        () -> {
                            if (scene.getEntityById(gadget.getId()) != gadget) return;

                            int transientState = gadget.getState();
                            int resting = ScriptGadgetState.restingStateFor(transientState);
                            if (resting < 0) return;

                            scene.getScheduler()
                                    .scheduleDelayedTask(
                                            () -> {
                                                if (scene.getEntityById(gadget.getId()) != gadget)
                                                    return;
                                                if (gadget.getState() != transientState) return;

                                                gadget.updateState(resting);
                                            },
                                            delayTicks(SETTLE_DELAY_SECONDS));
                        },
                        delayTicks(SCRIPT_DELAY_SECONDS));
    }

    /**
     * The pose a crane is in, settling whichever animation it may be stuck on.
     *
     * @return the resting pose, or {@code -1} when {@code state} is not part of the crane's cycle.
     */
    static int poseOf(int state) {
        return switch (state) {
            case ScriptGadgetState.Default,
                    ScriptGadgetState.GearStop,
                    ScriptGadgetState.GearAction1,
                    ScriptGadgetState.GearAction2 -> state;
            case ScriptGadgetState.Action01 -> ScriptGadgetState.GearStop;
            case ScriptGadgetState.Action02 -> ScriptGadgetState.GearAction1;
            case ScriptGadgetState.Action03 -> ScriptGadgetState.GearAction2;
            // The activation pose the group script plays from GearAction2 before accepting.
            case ScriptGadgetState.StatueActive -> ScriptGadgetState.GearAction2;
            default -> -1;
        };
    }

    /**
     * The animation the authored option handler plays from {@code pose}.
     *
     * @return the animation state, or {@code -1} when {@code pose} is not one the chain starts
     *     from.
     */
    static int animationFor(int pose) {
        return switch (pose) {
            case ScriptGadgetState.Default -> ScriptGadgetState.Action01;
            case ScriptGadgetState.GearStop -> ScriptGadgetState.Action02;
            case ScriptGadgetState.GearAction1 -> ScriptGadgetState.Action03;
            case ScriptGadgetState.GearAction2 -> ScriptGadgetState.StatueActive;
            default -> -1;
        };
    }

    /**
     * The pose the animation started from {@code pose} ends in.
     *
     * <p>Mirrors the authored option handlers of group 133103010, which rotate a crane from {@code
     * Default} to {@code GearStop}, from there to {@code GearAction1}, then to {@code GearAction2}.
     *
     * @return the next pose, or {@code -1} when the rotation is the last one of the chain and the
     *     crane has to be accepted instead.
     */
    static int nextPose(int pose) {
        return switch (pose) {
            case ScriptGadgetState.Default -> ScriptGadgetState.GearStop;
            case ScriptGadgetState.GearStop -> ScriptGadgetState.GearAction1;
            case ScriptGadgetState.GearAction1 -> ScriptGadgetState.GearAction2;
            default -> -1;
        };
    }

    /** Whether this gadget cycles through the poses {@link #nextPose(int)} describes. */
    public static boolean isCompassCrane(EntityGadget gadget) {
        return gadget.getGadgetData() != null
                && COMPASS_GADGET_JSON.equals(gadget.getGadgetData().getJsonName());
    }

    private static boolean offersRotateOption(EntityGadget gadget) {
        return gadget.getContent() instanceof GadgetWorktop worktop
                && worktop.getWorktopOptions().contains(ROTATE_OPTION);
    }

    private static int delayTicks(double seconds) {
        int tickRateMs = Math.max(1, Configuration.GAME_INFO.tickRateMs);
        return Math.max(1, (int) Math.ceil(seconds * 1000d / tickRateMs));
    }
}

