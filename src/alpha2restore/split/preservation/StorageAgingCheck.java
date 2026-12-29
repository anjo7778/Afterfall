package dev.afterfall;

import static dev.afterfall.ColdStorageExposure.Condition.*;
import static dev.afterfall.StorageAging.Status.*;

public final class StorageAgingCheck {
    private static void expect(StorageAging.Estimate actual, long low, long high, StorageAging.Status status) {
        var expected = new StorageAging.Estimate(low, high, status);
        if (!expected.equals(actual)) throw new AssertionError(expected + " vs " + actual);
    }

    public static void main(String[] args) {
        // Synthetic units, matching the 40/40 outage and 80/80/20 final history.
        var policy = new StorageAging(1, 4, 500);
        var start = ColdStorageExposure.start(28);
        var outage = start.observe(28, 68, COLD).observe(68, 108, WARM);
        expect(policy.estimate(40, outage), 240, 240, BELOW_LIMIT);
        var reload = new ColdStorageExposure(28, 108, 40, 0);
        var lag = reload.observe(43, 108, COLD).observe(128, 168, WARM);
        expect(policy.estimate(40, lag), 420, 480, BELOW_LIMIT);
        var restored = lag.observe(168, 208, COLD);
        expect(policy.estimate(40, restored), 460, 500, UNCERTAIN);
        expect(policy.estimate(40, start.observe(28, 208, COLD)), 220, 220, BELOW_LIMIT);
        expect(policy.estimate(40, restored.observe(28, 208, WARM)), 460, 500, UNCERTAIN);
        expect(policy.estimate(40, new ColdStorageExposure(28, 208, 80, 20)), 460, 500, UNCERTAIN);
        var expired = restored.observe(208, 218, WARM);
        expect(policy.estimate(40, expired), 500, 500, EXPIRED);
        expect(policy.estimate(40, expired.observe(218, 300, COLD)), 500, 500, EXPIRED);
        expect(policy.estimate(500, start), 500, 500, EXPIRED);
        var extreme = new StorageAging(0, Long.MAX_VALUE, Long.MAX_VALUE);
        expect(extreme.estimate(1, ColdStorageExposure.start(0).observe(0, Long.MAX_VALUE, UNKNOWN)),
                1, Long.MAX_VALUE, UNCERTAIN);
        System.out.println("PASS control=220 outage=240 lag=420..480 restored=460..500 uncertain expired=500");
    }
}
