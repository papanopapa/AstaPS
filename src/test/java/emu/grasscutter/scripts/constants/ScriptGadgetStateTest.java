package emu.grasscutter.scripts.constants;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

public final class ScriptGadgetStateTest {
    @Test
    @DisplayName("states the authored scripts use are accepted")
    public void authoredStatesAreKnown() {
        assertTrue(ScriptGadgetState.isKnownState(ScriptGadgetState.Default));
        assertTrue(ScriptGadgetState.isKnownState(ScriptGadgetState.GearStart));
        assertTrue(ScriptGadgetState.isKnownState(ScriptGadgetState.GearStop));
        assertTrue(ScriptGadgetState.isKnownState(ScriptGadgetState.GearAction1));
        assertTrue(ScriptGadgetState.isKnownState(ScriptGadgetState.GearAction2));
        assertTrue(ScriptGadgetState.isKnownState(ScriptGadgetState.StatueActive));
        assertTrue(ScriptGadgetState.isKnownState(ScriptGadgetState.Action03));
        assertTrue(ScriptGadgetState.isKnownState(ScriptGadgetState.ChestRock));
    }

    @Test
    @DisplayName("a bare ExecuteGadgetLua parameter that is not a state is rejected")
    public void otherParametersAreNotStates() {
        // 31 is the compass crane's rotate worktop option, 3100007 an ability hash fragment: neither
        // may be written to a gadget as its state.
        assertFalse(ScriptGadgetState.isKnownState(31));
        assertFalse(ScriptGadgetState.isKnownState(3100007));
        assertFalse(ScriptGadgetState.isKnownState(-1));
    }

    @Test
    @DisplayName("rotation animations settle on the pose they were heading for")
    public void transientStatesSettle() {
        assertEquals(ScriptGadgetState.GearStop, ScriptGadgetState.restingStateFor(901));
        assertEquals(ScriptGadgetState.GearAction1, ScriptGadgetState.restingStateFor(902));
        assertEquals(ScriptGadgetState.GearAction2, ScriptGadgetState.restingStateFor(903));
    }

    @Test
    @DisplayName("resting states are left alone")
    public void restingStatesAreNotSettled() {
        assertEquals(-1, ScriptGadgetState.restingStateFor(ScriptGadgetState.Default));
        assertEquals(-1, ScriptGadgetState.restingStateFor(ScriptGadgetState.GearStop));
        assertEquals(-1, ScriptGadgetState.restingStateFor(ScriptGadgetState.GearAction2));
        assertEquals(-1, ScriptGadgetState.restingStateFor(ScriptGadgetState.StatueActive));
    }
}
