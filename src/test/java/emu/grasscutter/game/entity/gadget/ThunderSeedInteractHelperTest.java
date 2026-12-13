package emu.grasscutter.game.entity.gadget;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The Thunder Seed is served by the Sacred Sakura's gadget chain: chain 100002 is the favour
 * level, and levels 1..15 are the server buffs 500301..500315.
 */
public final class ThunderSeedInteractHelperTest {
    @Test
    @DisplayName("every Sacred Sakura favour level names its own server buff")
    public void seedLevelsNameTheirBuff() {
        assertEquals(500301, ThunderSeedInteractHelper.seedBuffId(1));
        assertEquals(500304, ThunderSeedInteractHelper.seedBuffId(4));
        assertEquals(500308, ThunderSeedInteractHelper.seedBuffId(8));
        assertEquals(500315, ThunderSeedInteractHelper.seedBuffId(15));
    }

    @Test
    @DisplayName("a level outside the authored 1..15 is clamped, not looked up as a missing buff")
    public void outOfRangeLevelsAreClamped() {
        assertEquals(500301, ThunderSeedInteractHelper.seedBuffId(0));
        assertEquals(500301, ThunderSeedInteractHelper.seedBuffId(-3));
        assertEquals(500315, ThunderSeedInteractHelper.seedBuffId(16));
        assertEquals(500315, ThunderSeedInteractHelper.seedBuffId(Integer.MAX_VALUE));
    }
}
