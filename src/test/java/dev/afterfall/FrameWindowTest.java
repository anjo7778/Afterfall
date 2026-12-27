package dev.afterfall;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FrameWindowTest {
    @Test
    void countsThresholdsUsingFullPrecision() {
        var window = new FrameWindow();
        assertThrows(IllegalStateException.class, window::summarize);
        assertThrows(IllegalArgumentException.class, () -> window.add(0));
        for (long nanos : new long[] {50_000_001, 25_000_001, 33_333_334, 50_000_000, 25_000_000, 33_333_333}) {
            window.add(nanos);
        }
        var s = window.summarize();
        assertEquals(6, s.frames());
        assertEquals(5, s.over25Ms());
        assertEquals(3, s.below30Fps());
        assertEquals(1, s.over50Ms());
        assertEquals(50.000001, s.worstMs(), 1e-8);
    }

    @Test
    void aLongFrameCannotHideInAHighAverage() {
        var window = new FrameWindow();
        window.add(800_000_000L);
        for (int i = 0; i < 4; i++) window.add(30_000_000L);
        for (int i = 0; i < 95; i++) window.add(8_000_000L);
        var s = window.summarize();
        assertEquals(100 / 1.68, s.fps(), 1e-6);
        assertEquals(8, s.p95Ms());
        assertEquals(30, s.p99Ms());
        assertEquals(800, s.worstMs());
        assertEquals(1, s.below30Fps());
    }

    @Test
    void preservesLongSamples() {
        var window = new FrameWindow();
        for (int i = 0; i < 6000; i++) window.add(10_000_000L);
        var s = window.summarize();
        assertEquals(6000, s.frames());
        assertEquals(60, s.seconds());
        assertEquals(100, s.fps());
        assertEquals(0, s.over25Ms());
    }
}
