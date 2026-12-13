package emu.grasscutter.game.entity.gadget;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.proto.GadgetInteractReqOuterClass.GadgetInteractReq;
import emu.grasscutter.net.proto.InteractTypeOuterClass.InteractType;
import emu.grasscutter.scripts.constants.ScriptGadgetState;
import emu.grasscutter.server.packet.send.PacketGadgetInteractRsp;

/**
 * The Inazuma Thunder Seed planter.
 *
 * <p>Gadget 70330064 ({@code Property_Ani_Foliage_ThunderSeedCreate_01}) is the animate foliage
 * that holds a Thunder Seed. Nothing authored has to run for it: its group script (133220522)
 * holds the gadget and no trigger at all, and {@code GadgetMapping} points it at the {@code
 * SetSakuraActive} controller, whose only function is to translate a client state request into
 * {@code SetGadgetState}. The interaction itself is spelled out by the client data - {@code
 * GadgetInteractExcelConfigData} interact id 35 sets the gadget to {@code 201} and then asks for
 * the gadget chain buff, {@code INTERACT_ACTION_SET_GADGET_CHAIN_BUFF}.
 *
 * <p>That chain buff is a server buff: the client only knows its duration and level, so the seed
 * that circles the character - and with it every mechanism that checks for one, such as the
 * Thunder Barriers - only exists once the server grants it. Chain 100002 is the Sacred Sakura's
 * favour, buffs 500301..500315 are its levels 1..15, and the authored initial level is 1.
 *
 * <p>The planter has no gather data, so the interaction used to end inside {@link GadgetObject}
 * without a packet and without a state change: pressing F did nothing at all and the seed never
 * grew.
 */
public final class ThunderSeedInteractHelper {
    /** The {@code interact_id} the planter is authored with in its group. */
    private static final int INTERACT_ID = 35;

    /** The planter itself; its UGC and Shader variants are separate prefabs with their own rows. */
    private static final String PLANTER_JSON_NAME =
            "Property_Ani_Foliage_ThunderSeedCreate_01";

    /** The {@code INTERACT_ACTION_STATE} of interact id 35: the pose that grows the seed. */
    private static final int GROWN_STATE = ScriptGadgetState.GearStart;

    /** The gadget chain the Sacred Sakura's offering raises, one level per rank. */
    private static final int SEED_CHAIN_ID = 100002;

    /** Chain level {@code n} is served by server buff {@code SEED_BUFF_BASE + n}. */
    private static final int SEED_BUFF_BASE = 500300;

    /** The authored {@code initLevel} and {@code maxLevel} of chain 100002. */
    private static final int MIN_SEED_LEVEL = 1;

    private static final int MAX_SEED_LEVEL = 15;

    private ThunderSeedInteractHelper() {}

    /**
     * Answers the F key on the planter, growing the seed it holds.
     *
     * <p>The state change is what the client waits for; it is broadcast to everyone in the scene,
     * so the planter opens for the whole party and not only for the player who pressed the key.
     *
     * @return whether {@code gadget} is the planter, in which case the caller has nothing left to
     *     do for this interaction.
     */
    public static boolean tryInteract(
            Player player, EntityGadget gadget, GadgetInteractReq request) {
        if (player == null || gadget == null) return false;

        var meta = gadget.getMetaGadget();
        if (meta == null || meta.interact_id != INTERACT_ID) return false;

        var data = gadget.getGadgetData();
        if (data == null || !PLANTER_JSON_NAME.equals(data.getJsonName())) return false;

        player.sendPacket(
                new PacketGadgetInteractRsp(
                        gadget, InteractType.InteractType_INTERACT_GATHER, request.getOpType()));
        gadget.updateState(GROWN_STATE);
        grantSeed(player);
        return true;
    }

    /**
     * Hands the player the Thunder Seed that the planter just grew.
     *
     * <p>The seed is a team server buff: the client shows it circling the active character and
     * uses it for the mechanisms that ask for one, while the server owns its level and duration.
     * Re-pressing F on a grown planter refreshes it, which is what the authored {@code
     * consumeItemNum} interaction does as well.
     */
    static void grantSeed(Player player) {
        var buffManager = player.getBuffManager();
        if (buffManager == null) return;

        int level = seedLevel(player);
        Grasscutter.getLogger()
                .debug(
                        "[INTERACT] Thunder Seed uid={} chain={} level={}",
                        player.getUid(),
                        SEED_CHAIN_ID,
                        level);
        buffManager.addBuff(seedBuffId(level));
    }

    /** The Sacred Sakura favour level the seed is served at; level 1 before any offering. */
    static int seedLevel(Player player) {
        var levels = OfferingHelper.getGadgetChainLevels(player);
        return levels.getOrDefault(SEED_CHAIN_ID, MIN_SEED_LEVEL);
    }

    /**
     * The server buff that carries one Thunder Seed level.
     *
     * @param level the chain level reported for the player, clamped to the authored 1..15.
     */
    static int seedBuffId(int level) {
        int clamped = Math.max(MIN_SEED_LEVEL, Math.min(MAX_SEED_LEVEL, level));
        return SEED_BUFF_BASE + clamped;
    }
}
