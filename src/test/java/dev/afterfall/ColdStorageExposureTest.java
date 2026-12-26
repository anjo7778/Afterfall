package dev.afterfall;

import static dev.afterfall.ColdStorageExposure.Condition.*;
import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ColdStorageExposureTest {
    @Test
    void coolingAfterReloadDoesNotEraseWarmTimeOrCoverTheMissingInterval() {
        var saved = ColdStorageExposure.start(100).observe(100, 160, COLD).observe(160, 180, WARM);
        var restored = new ColdStorageExposure(saved.startTick(), saved.throughTick(),
                saved.warmTicks(), saved.unknownTicks());
        var result = restored.observe(300, 320, COLD);
        assertEquals(80, result.coldTicks());
        assertEquals(20, result.warmTicks());
        assertEquals(120, result.unknownTicks());
        assertEquals(result, result.observe(180, 300, COLD));
    }

    @Test
    void coolingCanLagPowerLossAndRestorationWithoutErasingAnUnobservedGap() {
        // Power fails at 100, but the compartment remains cold until 120.
        var before = ColdStorageExposure.start(80).observe(80, 100, COLD).observe(100, 120, COLD)
                .observe(120, 160, WARM);
        // Power returns during unload. The first observed interval is still warm.
        var after = before.observe(220, 250, WARM).observe(250, 270, COLD);
        assertEquals(60, after.coldTicks());
        assertEquals(70, after.warmTicks());
        assertEquals(60, after.unknownTicks());
        assertEquals(190, after.throughTick() - after.startTick());
        assertEquals(after, after.observe(160, 250, COLD));
    }

    @Test
    void retriesRollbackAndOverlapOnlyAddUnseenTicks() {
        var outage = ColdStorageExposure.start(40).observe(40, 100, WARM);
        assertEquals(outage, outage.observe(40, 100, WARM));
        assertEquals(outage, outage.observe(0, 20, COLD));
        assertEquals(outage, outage.observe(140, 140, COLD));
        var recovered = outage.observe(80, 120, COLD).observe(120, 130, UNKNOWN);
        assertEquals(60, recovered.warmTicks());
        assertEquals(20, recovered.coldTicks());
        assertEquals(10, recovered.unknownTicks());
    }

    @Test
    void splittingAnObservationDoesNotChangeTheHistory() {
        var initial = ColdStorageExposure.start(10).observe(10, 30, COLD);
        for (var condition : ColdStorageExposure.Condition.values()) {
            for (long from : new long[]{20, 30, 50}) {
                for (long split = from; split <= 80; split++) {
                    var result = initial.observe(from, split, condition).observe(split, 80, condition);
                    assertEquals(initial.observe(from, 80, condition), result);
                    assertEquals(70, result.coldTicks() + result.warmTicks() + result.unknownTicks());
                }
            }
        }
    }

    @Test
    void identicalStoresCanExperienceIndependentOutages() {
        var initial = ColdStorageExposure.start(0);
        var clinic = initial.observe(0, 200, COLD);
        var kitchen = initial.observe(0, 40, COLD).observe(40, 180, WARM).observe(180, 200, COLD);
        assertEquals(200, clinic.coldTicks());
        assertEquals(60, kitchen.coldTicks());
        assertEquals(140, kitchen.warmTicks());
    }

    @Test
    void rejectsImpossibleSavedTotalsWithoutOverflow() {
        assertThrows(IllegalArgumentException.class, () -> ColdStorageExposure.start(-1));
        assertThrows(IllegalArgumentException.class, () -> new ColdStorageExposure(10, 9, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ColdStorageExposure(10, 20, 7, 4));
        assertThrows(IllegalArgumentException.class, () -> new ColdStorageExposure(0, Long.MAX_VALUE, Long.MAX_VALUE, 1));
        var history = ColdStorageExposure.start(0).observe(Long.MAX_VALUE - 1, Long.MAX_VALUE, WARM);
        assertEquals(Long.MAX_VALUE - 1, history.unknownTicks());
        assertEquals(1, history.warmTicks());
        assertEquals(0, history.coldTicks());
        assertThrows(IllegalArgumentException.class, () -> history.observe(5, 4, COLD));
    }
}
