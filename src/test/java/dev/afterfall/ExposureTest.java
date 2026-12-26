package dev.afterfall;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ExposureTest {
    @Test
    void protectionVariesWithCondition() {
        assertEquals(3, Exposure.SCRATCH.risk(0, 0));
        assertEquals(15, Exposure.DEEP_SCRATCH.risk(0, 0));
        assertEquals(10, Exposure.BLOOD.risk(0, 0));
        assertEquals(100, Exposure.BITE.risk(0, 0));
        for (Exposure exposure : Exposure.values()) {
            int previous = exposure.risk(0, 0);
            for (int durability = 1; durability <= 100; durability++) {
                int chance = exposure.risk(durability, 100);
                assertTrue(chance > 0 && chance <= previous);
                previous = chance;
            }
            assertTrue(previous < exposure.risk(0, 0));
        }
    }
}
