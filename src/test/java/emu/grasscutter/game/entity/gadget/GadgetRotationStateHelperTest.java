package emu.grasscutter.game.entity.gadget;

import static org.junit.jupiter.api.Assertions.assertEquals;

import emu.grasscutter.scripts.constants.ScriptGadgetState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Group 133103010 rotates a compass crane with one option per pose and accepts the crane when the
 * client reports the pose it ended up in. That report never reaches this server, so the chain is
 * walked from the pose the server tracks; these are the steps it walks.
 */
public final class GadgetRotationStateHelperTest {
    @Test
    @DisplayName("the rotation animation is chosen from the pose the crane is resting in")
    public void animationsStartFromTheCurrentPose() {
        assertEquals(
                ScriptGadgetState.Action01,
                GadgetRotationStateHelper.animationFor(ScriptGadgetState.Default));
        assertEquals(
                ScriptGadgetState.Action02,
                GadgetRotationStateHelper.animationFor(ScriptGadgetState.GearStop));
        assertEquals(
                ScriptGadgetState.Action03,
                GadgetRotationStateHelper.animationFor(ScriptGadgetState.GearAction1));
        assertEquals(
                ScriptGadgetState.StatueActive,
                GadgetRotationStateHelper.animationFor(ScriptGadgetState.GearAction2));
    }

    @Test
    @DisplayName("one press moves the crane on by exactly one pose")
    public void theChainAdvancesOnePosePerPress() {
        int pose = ScriptGadgetState.Default;
        pose = GadgetRotationStateHelper.nextPose(pose);
        assertEquals(ScriptGadgetState.GearStop, pose);
        pose = GadgetRotationStateHelper.nextPose(pose);
        assertEquals(ScriptGadgetState.GearAction1, pose);
        pose = GadgetRotationStateHelper.nextPose(pose);
        assertEquals(ScriptGadgetState.GearAction2, pose);
    }

    @Test
    @DisplayName("the last rotation has no next pose: the crane is accepted instead")
    public void theLastRotationIsAccepted() {
        assertEquals(-1, GadgetRotationStateHelper.nextPose(ScriptGadgetState.GearAction2));
        assertEquals(
                ScriptGadgetState.StatueActive,
                GadgetRotationStateHelper.animationFor(ScriptGadgetState.GearAction2));
    }

    @Test
    @DisplayName("a crane left mid-animation is settled on the pose the animation was heading for")
    public void transientPosesAreSettled() {
        assertEquals(
                ScriptGadgetState.GearStop,
                GadgetRotationStateHelper.poseOf(ScriptGadgetState.Action01));
        assertEquals(
                ScriptGadgetState.GearAction1,
                GadgetRotationStateHelper.poseOf(ScriptGadgetState.Action02));
        assertEquals(
                ScriptGadgetState.GearAction2,
                GadgetRotationStateHelper.poseOf(ScriptGadgetState.Action03));
        assertEquals(
                ScriptGadgetState.GearAction2,
                GadgetRotationStateHelper.poseOf(ScriptGadgetState.StatueActive));
    }

    @Test
    @DisplayName("resting poses are their own pose")
    public void restingPosesAreLeftAlone() {
        assertEquals(
                ScriptGadgetState.Default,
                GadgetRotationStateHelper.poseOf(ScriptGadgetState.Default));
        assertEquals(
                ScriptGadgetState.GearStop,
                GadgetRotationStateHelper.poseOf(ScriptGadgetState.GearStop));
        assertEquals(
                ScriptGadgetState.GearAction1,
                GadgetRotationStateHelper.poseOf(ScriptGadgetState.GearAction1));
        assertEquals(
                ScriptGadgetState.GearAction2,
                GadgetRotationStateHelper.poseOf(ScriptGadgetState.GearAction2));
    }

    @Test
    @DisplayName("a state that is not part of the crane's cycle is not driven")
    public void unrelatedStatesAreIgnored() {
        assertEquals(-1, GadgetRotationStateHelper.poseOf(ScriptGadgetState.GearStart));
        assertEquals(-1, GadgetRotationStateHelper.poseOf(ScriptGadgetState.ChestOpened));
        assertEquals(-1, GadgetRotationStateHelper.animationFor(ScriptGadgetState.GearStart));
        assertEquals(-1, GadgetRotationStateHelper.animationFor(31));
    }
}
