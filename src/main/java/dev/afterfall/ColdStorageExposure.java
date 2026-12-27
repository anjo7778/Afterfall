package dev.afterfall;

import java.util.Objects;

/**
 * Temperature history for one continuous period in storage. Times are server game
 * ticks. A power transition alone says nothing about the temperature of the food.
 * This value does not change stack contents or apply a second spoilage timer.
 */
record ColdStorageExposure(long startTick, long throughTick, long warmTicks, long unknownTicks) {
    enum Condition { COLD, WARM, UNKNOWN }

    ColdStorageExposure {
        if (startTick < 0 || throughTick < startTick || warmTicks < 0 || unknownTicks < 0
                || warmTicks > throughTick - startTick || unknownTicks > throughTick - startTick - warmTicks) {
            throw new IllegalArgumentException("Invalid cold storage history");
        }
    }

    static ColdStorageExposure start(long gameTick) {
        return new ColdStorageExposure(gameTick, gameTick, 0, 0);
    }

    long coldTicks() {
        return throughTick - startTick - warmTicks - unknownTicks;
    }

    /**
     * Append [from, until) in server order. Previously accounted ticks are final,
     * even after a retry or clock rollback. An unobserved gap stays unknown.
     */
    ColdStorageExposure observe(long from, long until, Condition condition) {
        Objects.requireNonNull(condition);
        if (from < 0 || until < from) throw new IllegalArgumentException("Invalid observation interval");
        if (from == until || until <= throughTick) return this;

        long first = Math.max(from, throughTick);
        long gap = first - throughTick;
        long observed = until - first;
        return new ColdStorageExposure(startTick, until,
                warmTicks + (condition == Condition.WARM ? observed : 0),
                unknownTicks + gap + (condition == Condition.UNKNOWN ? observed : 0));
    }
}
