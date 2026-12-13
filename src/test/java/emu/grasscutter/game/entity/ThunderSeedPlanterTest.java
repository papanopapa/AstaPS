package emu.grasscutter.game.entity;

import static org.junit.jupiter.api.Assertions.*;

import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.GadgetData;
import emu.grasscutter.game.entity.gadget.GadgetObject;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.game.world.TestWorld;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.GadgetInteractReqOuterClass.GadgetInteractReq;
import emu.grasscutter.net.proto.GadgetInteractRspOuterClass.GadgetInteractRsp;
import emu.grasscutter.net.proto.InterOpTypeOuterClass.InterOpType;
import emu.grasscutter.net.proto.InteractTypeOuterClass.InteractType;
import emu.grasscutter.scripts.constants.ScriptGadgetState;
import emu.grasscutter.scripts.data.SceneGadget;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.utils.JsonUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The Inazuma Thunder Seed planter (gadget 70330064) is an ordinary {@code Gadget} with no gather
 * data, so its interaction ended inside {@link GadgetObject} without a packet and without a state
 * change: pressing F did nothing and the seed never grew.
 */
final class ThunderSeedPlanterTest {
    private static final int SCENE = 9873;
    private static final int PLANTER = 991760;
    private static final String PLANTER_JSON = "Property_Ani_Foliage_ThunderSeedCreate_01";
    private static final String SHADER_JSON =
            "SceneObj_Area_Dq_Property_Ani_Foliage_ThunderSeedCreateShader_01";

    private final List<Runnable> restore = new ArrayList<>();
    private final RecordingPlayer host = new RecordingPlayer();
    private final TestWorld world = TestWorld.create(host);
    private final TestWorld.TestScene scene =
            new TestWorld.TestScene(world, SCENE, SceneType.SCENE_WORLD);

    ThunderSeedPlanterTest() {
        host.setScene(scene);
        host.setSession(new RecordingSession(host));
    }

    @AfterEach
    void restoreFixtures() {
        restore.reversed().forEach(Runnable::run);
    }

    @Test
    void pressingTheKeyGrowsTheSeedAndLeavesThePlanterInTheScene() throws Exception {
        var planter = planter(PLANTER_JSON, 35);

        planter.onInteract(host, GadgetInteractReq.getDefaultInstance());

        var reply = reply();
        assertEquals(planter.getId(), reply.getGadgetEntityId());
        assertEquals(PLANTER, reply.getGadgetId());
        assertEquals(InteractType.InteractType_INTERACT_GATHER, reply.getInteractType());
        assertEquals(ScriptGadgetState.GearStart, planter.getState());
        assertEquals(0, scene.kills);
        assertEquals(List.of(PLANTER), host.interactedGadgets);
    }

    @Test
    void theAnswerEchoesTheOperationTheClientStarted() throws Exception {
        var planter = planter(PLANTER_JSON, 35);
        var request =
                GadgetInteractReq.newBuilder()
                        .setGadgetId(PLANTER)
                        .setGadgetEntityId(planter.getId())
                        .setOpType(InterOpType.InterOpType_INTER_OP_START)
                        .build();

        planter.onInteract(host, request);

        assertEquals(InterOpType.InterOpType_INTER_OP_START, reply().getOpType());
    }

    @Test
    void aGrownSeedIsNotReplayedOnEveryFurtherPress() {
        var planter = planter(PLANTER_JSON, 35);
        planter.onInteract(host, GadgetInteractReq.getDefaultInstance());

        host.packets.clear();
        planter.onInteract(host, GadgetInteractReq.getDefaultInstance());

        assertEquals(ScriptGadgetState.GearStart, planter.getState());
        assertEquals(
                0,
                host.packets.stream()
                        .filter(packet -> packet.getOpcode() == PacketOpcodes.GadgetStateNotify)
                        .count());
    }

    @Test
    void otherFoliageAndMechanismsKeepTheirSilence() {
        var shader = planter(SHADER_JSON, 35);
        shader.onInteract(host, GadgetInteractReq.getDefaultInstance());
        assertEquals(ScriptGadgetState.Default, shader.getState());
        assertTrue(host.packets.isEmpty());

        var mechanism = planter(PLANTER_JSON, 0);
        mechanism.onInteract(host, GadgetInteractReq.getDefaultInstance());
        assertEquals(ScriptGadgetState.Default, mechanism.getState());
        assertTrue(host.packets.isEmpty());
    }

    private GadgetInteractRsp reply() throws Exception {
        for (var packet : host.packets) {
            if (packet.getOpcode() == PacketOpcodes.GadgetInteractRsp) {
                return GadgetInteractRsp.parseFrom(packet.getData());
            }
        }
        return fail("the interaction was answered with no GadgetInteractRsp: " + host.packets);
    }

    private EntityGadget planter(String jsonName, int interactId) {
        replace(
                GameData.getGadgetDataMap(),
                PLANTER,
                JsonUtils.decode(
                        "{id:%d,type:'Gadget',jsonName:'%s'}".formatted(PLANTER, jsonName),
                        GadgetData.class));
        var gadget = new EntityGadget(scene, PLANTER, new Position());
        var meta = new SceneGadget();
        meta.config_id = 1;
        meta.interact_id = interactId;
        gadget.setMetaGadget(meta);
        gadget.replaceContent(new GadgetObject(gadget));
        return gadget;
    }

    private <T> void replace(Map<Integer, T> map, int id, T value) {
        var old = map.put(id, value);
        restore.add(
                () -> {
                    if (old == null) map.remove(id);
                    else map.put(id, old);
                });
    }

    /** Records the packets the entity answers with. */
    private static final class RecordingPlayer extends TestWorld.TestPlayer {
        final List<BasePacket> packets = new ArrayList<>();

        @Override
        public void sendPacket(BasePacket packet) {
            packets.add(packet);
        }
    }

    /** Receives the broadcast state notification as well as the direct reply. */
    private static final class RecordingSession extends GameSession {
        private final Player player;

        RecordingSession(Player player) {
            super(null);
            this.player = player;
        }

        @Override
        public Player getPlayer() {
            return player;
        }

        @Override
        public void send(BasePacket packet) {
            ((RecordingPlayer) player).packets.add(packet);
        }
    }
}
