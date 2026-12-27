package dev.afterfall;

enum Fatigue {
    OFF, RESTED, TIRED, EXHAUSTED;

    // Use vanilla's per-player rest statistic. Time commands and other players'
    // sleep skips don't add a night of fatigue to a survivor who stayed awake.
    static Fatigue at(int awakeTicks, int minutesPerStage) {
        if (minutesPerStage <= 0) return OFF;
        long interval = minutesPerStage * 60L * 20L;
        if (awakeTicks >= 2 * interval) return EXHAUSTED;
        if (awakeTicks >= interval) return TIRED;
        return RESTED;
    }

    boolean justReached(int awakeTicks, int minutesPerStage) {
        return (this == TIRED || this == EXHAUSTED) && at(awakeTicks - 20, minutesPerStage) != this;
    }
}
