package dev.afterfall;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FatigueTest {
    @Test
    void respectsRestAndConfigurableIntervals() {
        assertEquals(Fatigue.OFF, Fatigue.at(Integer.MAX_VALUE, 0));
        assertEquals(Fatigue.RESTED, Fatigue.at(23_999, 20));
        assertEquals(Fatigue.TIRED, Fatigue.at(24_000, 20));
        assertEquals(Fatigue.TIRED, Fatigue.at(47_999, 20));
        assertEquals(Fatigue.EXHAUSTED, Fatigue.at(48_000, 20));
        assertEquals(Fatigue.RESTED, Fatigue.at(48_000, 60));
        assertEquals(Fatigue.EXHAUSTED, Fatigue.at(Integer.MAX_VALUE, 1440));
        assertEquals(Fatigue.RESTED, Fatigue.at(0, 20));
    }

    @Test
    void eachSecondSamplingOffsetSeesEachWarningOnlyOnce() {
        for (int offset = 0; offset < 20; offset++) {
            int warnings = 0;
            for (int ticks = offset; ticks < 72_000; ticks += 20) {
                var state = Fatigue.at(ticks, 20);
                if (state.justReached(ticks, 20)) {
                    warnings++;
                    assertEquals(warnings == 1 ? Fatigue.TIRED : Fatigue.EXHAUSTED, state);
                }
            }
            assertEquals(2, warnings);
        }
    }
}
