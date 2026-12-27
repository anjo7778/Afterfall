package dev.afterfall;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NoiseWindowTest {
    @Test
    void deduplicatesAcrossChunkEdgesWithoutMutingIndependentSources() {
        var window = new NoiseWindow();
        assertTrue(window.admit(new Vec3(-1, 0, 0), 18, 42));
        assertFalse(window.admit(new Vec3(3, 0, 0), 18, 42));
        assertTrue(window.admit(new Vec3(3.01, 0, 0), 18, 42));
        assertTrue(window.admit(new Vec3(-1, 5, 0), 18, 42));
        assertFalse(window.admit(Vec3.ZERO, 10, 46));
        assertTrue(window.admit(Vec3.ZERO, 10, 47));
    }

    @Test
    void louderSoundsGetTheirOwnSearch() {
        var window = new NoiseWindow();
        assertTrue(window.admit(Vec3.ZERO, 10, 1));
        assertTrue(window.admit(Vec3.ZERO, 18, 1));
        assertTrue(window.admit(Vec3.ZERO, 24, 1));
        assertFalse(window.admit(Vec3.ZERO, 24, 2));
        assertFalse(window.admit(Vec3.ZERO, 10, 3));
    }

    @Test
    void floodLimitReleasesOnlyExpiredSlots() {
        var window = new NoiseWindow();
        assertTrue(window.admit(Vec3.ZERO, 10, 0));
        for (int i = 1; i < 8; i++) assertTrue(window.admit(new Vec3(i * 16, 0, 0), 10, 1));
        assertFalse(window.admit(new Vec3(256, 0, 0), 10, 4));
        assertTrue(window.admit(new Vec3(256, 0, 0), 10, 5));
        assertFalse(window.admit(new Vec3(512, 0, 0), 10, 5));
        assertTrue(window.admit(new Vec3(512, 0, 0), 10, 6));
    }
}
