package dev.afterfall;

/**
 * Trial adapter for a single storage interval. All rates use the same integral
 * age units per game tick. Entry age is immutable, never a previous estimate.
 * Only use when this calculation is the sole aging authority for the interval.
 */
record StorageAging(long coldRate, long warmRate, long shelfLife) {
    enum Status { BELOW_LIMIT, UNCERTAIN, EXPIRED }
    record Estimate(long minimumAge, long maximumAge, Status status) {}

    StorageAging {
        if (coldRate < 0 || warmRate < coldRate || shelfLife <= 0)
            throw new IllegalArgumentException("Invalid storage rates or shelf life");
    }

    // Recompute from the saved counters so a replay cannot charge the same interval twice.
    Estimate estimate(long entryAge, ColdStorageExposure history) {
        if (entryAge < 0) throw new IllegalArgumentException("Negative entry age");
        long known = accrue(Math.min(entryAge, shelfLife), history.coldTicks(), coldRate);
        known = accrue(known, history.warmTicks(), warmRate);
        long low = accrue(known, history.unknownTicks(), coldRate);
        long high = accrue(known, history.unknownTicks(), warmRate);
        Status status = low == shelfLife ? Status.EXPIRED
                : high == shelfLife ? Status.UNCERTAIN : Status.BELOW_LIMIT;
        return new Estimate(low, high, status);
    }

    // Age saturates at expiry, including when ticks * rate would overflow.
    private long accrue(long age, long ticks, long rate) {
        return rate != 0 && ticks > (shelfLife - age) / rate ? shelfLife : age + ticks * rate;
    }
}
