package emu.grasscutter.scripts.constants;

import java.util.Set;

public class ScriptGadgetState {
    public static final int Default = 0;
    public static final int GatherDrop = 1;
    public static final int ChestLocked = 101;
    public static final int ChestOpened = 102;
    public static final int ChestTrap = 103;
    public static final int ChestBramble = 104;
    public static final int ChestFrozen = 105;
    public static final int ChestRock = 106;
    public static final int GearStart = 201;
    public static final int GearStop = 202;
    public static final int GearAction1 = 203;
    public static final int GearAction2 = 204;
    public static final int CrystalResonate1 = 301;
    public static final int CrystalResonate2 = 302;
    public static final int CrystalExplode = 303;
    public static final int CrystalDrain = 304;
    public static final int StatueActive = 401;
    public static final int Action01 = 901;
    public static final int Action02 = 902;
    public static final int Action03 = 903;

    /**
     * Every state the authored scene scripts and the gadget controllers actually ask for.
     *
     * <p>Used to decide whether a bare {@code ExecuteGadgetLua} parameter names a gadget state:
     * a gadget without a controller script has no other way to learn what the client asked for, but
     * applying an arbitrary number as the state would leave it showing an animation that does not
     * exist.
     */
    private static final Set<Integer> KNOWN_STATES =
            Set.of(
                    Default,
                    GatherDrop,
                    ChestLocked,
                    ChestOpened,
                    ChestTrap,
                    ChestBramble,
                    ChestFrozen,
                    ChestRock,
                    GearStart,
                    GearStop,
                    GearAction1,
                    GearAction2,
                    CrystalResonate1,
                    CrystalResonate2,
                    CrystalExplode,
                    CrystalDrain,
                    StatueActive,
                    Action01,
                    Action02,
                    Action03);

    public static boolean isKnownState(int state) {
        return KNOWN_STATES.contains(state);
    }

    /**
     * The state a transient rotation animation returns to once it has played.
     *
     * <p>The Qingyun Peak compass cranes (and the other gear worktops that share their controller)
     * are moved to {@code Action01/02/03} when the player picks the rotate option, and the client
     * reports the pose it ended in afterwards. That report is an ability invocation this server
     * does not always receive, and a crane stranded in an {@code Action} state matches none of the
     * group script's conditions, so it stops answering F entirely. Falling back to the resting pose
     * is what lets the next rotation be selected.
     *
     * @return the resting state, or {@code -1} when {@code state} is not transient.
     */
    public static int restingStateFor(int state) {
        return switch (state) {
            case Action01 -> GearStop;
            case Action02 -> GearAction1;
            case Action03 -> GearAction2;
            default -> -1;
        };
    }
}
