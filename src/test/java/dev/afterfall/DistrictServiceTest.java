package dev.afterfall;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DistrictServiceTest {
    @Test
    void declineNeverRestoresSpentCalls() {
        for (var service : DistrictService.values()) {
            for (int spent = 0; spent <= 2; spent++) {
                int previous = 2 - spent;
                for (var stage : District.Stage.values()) {
                    int left = service.remaining(stage, spent);
                    assertTrue(left >= 0 && left <= previous);
                    previous = left;
                }
                assertEquals(0, previous);
            }
        }
    }
}
