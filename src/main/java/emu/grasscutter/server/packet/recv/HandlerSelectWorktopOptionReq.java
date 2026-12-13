package emu.grasscutter.server.packet.recv;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.game.dungeons.fallback.MissingDomainFallbackManager;
import emu.grasscutter.game.entity.*;
import emu.grasscutter.game.entity.gadget.GadgetRotationStateHelper;
import emu.grasscutter.game.entity.gadget.GadgetWorktop;
import emu.grasscutter.game.quest.enums.QuestContent;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.net.proto.SelectWorktopOptionReqOuterClass.SelectWorktopOptionReq;
import emu.grasscutter.scripts.constants.EventType;
import emu.grasscutter.scripts.data.ScriptArgs;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketSelectWorktopOptionRsp;

@Opcodes(PacketOpcodes.SelectWorktopOptionReq)
public class HandlerSelectWorktopOptionReq extends PacketHandler {

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        SelectWorktopOptionReq req = SelectWorktopOptionReq.parseFrom(payload);

        var retcode = Retcode.RET_FAIL;
        try {
            var player = session.getPlayer();
            var scene = player.getScene();
            var entity = scene == null ? null : scene.getEntityById(req.getGadgetEntityId());

            if (!(entity instanceof EntityGadget gadget)) {
                retcode = Retcode.RET_GADGET_NOT_EXIST;
                return;
            }

            if (Grasscutter.getLogger().isDebugEnabled()) {
                // Whether the option exists at all is the difference between "the puzzle script
                // never added it" and "the player picked something the gadget does not offer".
                String offered =
                        gadget.getContent() instanceof GadgetWorktop worktop
                                ? worktop.getWorktopOptions().toString()
                                : "not-a-worktop("
                                        + (gadget.getContent() == null
                                                ? "null"
                                                : gadget.getContent().getClass().getSimpleName())
                                        + ")";
                Grasscutter.getLogger()
                        .debug(
                                "[WORKTOP] uid={} entity={} gid={} cfg={} group={} state={} option={} offered={}",
                                player.getUid(),
                                entity.getId(),
                                gadget.getGadgetId(),
                                gadget.getConfigId(),
                                gadget.getGroupId(),
                                gadget.getState(),
                                req.getOptionId(),
                                offered);
            }

            if (gadget.getContent()
                    instanceof emu.grasscutter.game.entity.gadget.GadgetLiyueJadeMaterials jade) {
                retcode =
                        jade.openCage(player, req.getOptionId())
                                ? Retcode.RET_SUCC
                                : Retcode.RET_WORKTOP_OPTION_NOT_EXIST;
                return;
            }
            if (!(gadget.getContent() instanceof GadgetWorktop worktop)
                    || !worktop.getWorktopOptions().contains(req.getOptionId())) {
                retcode = Retcode.RET_WORKTOP_OPTION_NOT_EXIST;
                return;
            }

            // The compass cranes are turned here and not by their group script: that script
            // subscribes two handlers to the same option (one sets Action01 unconditionally, one
            // sets Action02/03/StatueActive from the current pose), so they overwrite each other,
            // and the pose report the authored chain waits for is never sent by the client.
            boolean craneRotation =
                    GadgetRotationStateHelper.startRotation(gadget, req.getOptionId());
            // A gadget the script left on an Action pose is settled first, otherwise none of the
            // authored conditions match the transient state and the option would do nothing.
            if (!craneRotation) GadgetRotationStateHelper.settleBeforeNextOption(gadget);

            // Andrius first: avoid lua suite-3 CreateMonster stacking a second boss.
            if (emu.grasscutter.game.world.AndriusTrialStartHelper.tryStart(
                    player, gadget, req.getOptionId())) {
                retcode = Retcode.RET_SUCC;
                return;
            }

            // Ley-line encounters dispatch their original EVENT_SELECT_OPTION once.
            // Do not also deliver the legacy EVENT_SELECT_OPTION trigger.
            boolean notifyLua =
                    !craneRotation
                            && !(scene.getBlossomManager() != null
                                    && scene.getBlossomManager()
                                            .isAuthoredWorktop(
                                                    gadget.getGroupId(), gadget.getGadgetId())
                                    && req.getOptionId() == 187);
            scene.selectWorktopOptionWith(req);
            if (notifyLua) {
                scene.getScriptManager()
                        .callEvent(
                                new ScriptArgs(
                                        entity.getGroupId(),
                                        EventType.EVENT_SELECT_OPTION,
                                        entity.getConfigId(),
                                        req.getOptionId()));
                // The option may have started a rotation animation; make sure it ends even if the
                // client's completion invocation never arrives.
                GadgetRotationStateHelper.scheduleSettle(gadget);
            }
            session.getPlayer()
                    .getQuestManager()
                    .queueEvent(
                            QuestContent.QUEST_CONTENT_WORKTOP_SELECT,
                            entity.getConfigId(),
                            req.getOptionId());

            MissingDomainFallbackManager.handleSelectWorktopOption(
                    session.getPlayer().getScene(), entity, req.getOptionId());

            // Secret-realm entrance: the option enters the domain. This is the private-server F
            // fallback;
            // officially it goes through the activity page EnterReq.
            if (entity instanceof EntityGadget leyGadget
                    && emu.grasscutter.game.activity.leylinechallenge.LeyLineChallengeGroupLoader
                            .isEntranceGadget(leyGadget)
                    && req.getOptionId()
                            == emu.grasscutter.game.activity.leylinechallenge
                                    .LeyLineChallengeGroupLoader.ENTER_OPTION_ID) {
                emu.grasscutter.game.activity.leylinechallenge.LeyLineChallengeEnterFlow.enter(
                        session.getPlayer(), 1, true);
            }
            retcode = Retcode.RET_SUCC;
        } finally {
            // Always send packet
            session.send(
                    new PacketSelectWorktopOptionRsp(
                            req.getGadgetEntityId(), req.getOptionId(), retcode));
            Grasscutter.getLogger()
                    .debug(
                            "[WORKTOP] uid={} entity={} option={} retcode={}",
                            session.getPlayer().getUid(),
                            req.getGadgetEntityId(),
                            req.getOptionId(),
                            retcode);
        }
    }
}
