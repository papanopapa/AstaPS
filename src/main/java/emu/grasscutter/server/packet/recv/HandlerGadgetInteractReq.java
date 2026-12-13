package emu.grasscutter.server.packet.recv;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.GadgetInteractReqOuterClass.GadgetInteractReq;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketGadgetInteractRsp;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.stream.Collectors;

@Opcodes(PacketOpcodes.GadgetInteractReq)
public class HandlerGadgetInteractReq extends PacketHandler {

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        GadgetInteractReq req = GadgetInteractReq.parseFrom(payload);
        var entity = session.getPlayer().getScene().getEntityById(req.getGadgetEntityId());
        if (Grasscutter.getLogger().isDebugEnabled()) {
            String target;
            if (entity instanceof emu.grasscutter.game.entity.EntityGadget gadget) {
                var content = gadget.getContent();
                target =
                        "gadget cfg="
                                + gadget.getConfigId()
                                + " group="
                                + gadget.getGroupId()
                                + " gid="
                                + gadget.getGadgetId()
                                + " state="
                                + gadget.getState()
                                + " content="
                                + (content == null ? "null" : content.getClass().getSimpleName());
            } else {
                target = String.valueOf(entity);
            }
            // The F key round trip is otherwise invisible: "the mecanism ignores me" and "the
            // request never reached the server" look the same without this line.
            Grasscutter.getLogger()
                    .debug(
                            "[INTERACT] uid={} entity={} reqGadgetId={} opType={} -> {}",
                            session.getPlayer().getUid(),
                            req.getGadgetEntityId(),
                            req.getGadgetId(),
                            req.getOpType(),
                            target);
        }
        if (entity instanceof emu.grasscutter.game.entity.EntityGadget flower
                && flower.getScene().getBlossomManager() != null
                && flower.getScene().getBlossomManager().hasRewardChest(flower)) {
            // Capture the client's actual C2S bytes before drawing conclusions about the
            // obfuscated Global 7.1 20/40-resin selector. Proto reserialization is not raw wire.
            String fields =
                    req.getAllFields().entrySet().stream()
                            .sorted(Comparator.comparingInt(entry -> entry.getKey().getNumber()))
                            .map(entry -> entry.getKey().getNumber() + "=" + entry.getValue())
                            .collect(Collectors.joining(","));
            Grasscutter.getLogger()
                    .info(
                            "Ley-line client claim wire uid={} op={} resinCostType={} fields=[{}] payloadHex={}",
                            session.getPlayer().getUid(),
                            req.getOpType(),
                            req.getResinCostType(),
                            fields,
                            HexFormat.of().formatHex(payload));
        }
        if (entity instanceof emu.grasscutter.game.entity.EntityGadget gadget
                && (gadget.getContent()
                                instanceof emu.grasscutter.game.entity.gadget.GadgetLiyueDustBell
                        || gadget.getContent()
                                instanceof emu.grasscutter.game.entity.gadget.GadgetLiyueGuizhong
                        || gadget.getContent()
                                instanceof
                                emu.grasscutter.game.entity.gadget.GadgetLiyueJadeMaterials)) {
            session.getPlayer().interactWith(req.getGadgetEntityId(), req);
            return;
        }

        session.getPlayer().interactWith(req.getGadgetEntityId(), req);

        // Objects that live only on the client - Inazuma's 雷极 is a Platform the level data
        // draws, never spawned as an entity here - leave GadgetInteractReq pointing at an id this
        // server cannot resolve. A silent return leaves the client's interact pending, which is
        // the difference between "the mechanism ignores me" and "nothing happened": acknowledge
        // it so the client's own ability can finish the motion.
        if (entity == null || isClientDrivenPlatform(entity)) {
            reportClientOnlyInteract(session, req, entity);
            session.send(
                    new PacketGadgetInteractRsp(
                            req.getGadgetEntityId(), req.getGadgetId(), req.getOpType()));
        }
    }

    /** Entity ids already reported, so a held-down key cannot flood the log. */
    private static final java.util.Set<Integer> reportedClientOnly =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * True for a Platform gadget the client drives by itself (雷极, moving scenery platforms): the
     * entity exists but no {@code GadgetContent} was authored for its type.
     */
    private static boolean isClientDrivenPlatform(emu.grasscutter.game.entity.GameEntity entity) {
        if (!(entity instanceof emu.grasscutter.game.entity.EntityGadget gadget)) return false;
        if (gadget.getContent() != null) return false;
        var data = gadget.getGadgetData();
        return data != null
                && data.getType() == emu.grasscutter.game.props.EntityType.Platform;
    }

    private static void reportClientOnlyInteract(
            GameSession session,
            GadgetInteractReq req,
            emu.grasscutter.game.entity.GameEntity entity) {
        if (Grasscutter.getLogger().isDebugEnabled()) {
            Grasscutter.getLogger()
                    .debug(
                            "[INTERACT] uid={} entity={} reqGadgetId={} opType={} -> client-only ({})",
                            session.getPlayer().getUid(),
                            req.getGadgetEntityId(),
                            req.getGadgetId(),
                            req.getOpType(),
                            entity == null ? "not spawned on this server" : "no server content");
        }
        if (reportedClientOnly.add(req.getGadgetEntityId())) {
            Grasscutter.getLogger()
                    .info(
                            "[INTERACT] acked a client-only interaction uid={} entity={} gid={}",
                            session.getPlayer().getUid(),
                            req.getGadgetEntityId(),
                            req.getGadgetId());
        }
    }
}
