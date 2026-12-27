package dev.afterfall;

/** Overworld service area. No chunk access or saved record needed for untouched districts. */
record District(int x, int z) {
    static final int SIZE = 512;
    static final int MAX_AID = 4;
    static final int MAX_LOSSES = 8;

    enum Stage { OPEN, STRAINED, ISOLATED, OFFLINE }
    record Report(Stage stage, int aid) {}

    static District at(int blockX, int blockZ) {
        return new District(Math.floorDiv(blockX, SIZE), Math.floorDiv(blockZ, SIZE));
    }

    // A district can hold out for zero to three extra days. Stable across restarts.
    private int delay(long seed) {
        long hash = seed ^ (x * 341873128712L) ^ (z * 132897987541L);
        hash = (hash ^ (hash >>> 30)) * 0xbf58476d1ce4e5b9L;
        hash = (hash ^ (hash >>> 27)) * 0x94d049bb133111ebL;
        return (int) ((hash ^ (hash >>> 31)) & 3);
    }

    Report report(long seed, long day, int losses, int used) {
        int pressure = (int) Math.min(day - 1, MAX_LOSSES) + losses - delay(seed);
        Stage stage = pressure < 1 ? Stage.OPEN : pressure < 3 ? Stage.STRAINED
                : pressure < 5 ? Stage.ISOLATED : Stage.OFFLINE;
        // Each day of isolation costs one kit. Closure cuts off any remaining stock.
        int attrition = Math.max(0, pressure - 2);
        int aid = stage == Stage.OFFLINE ? 0 : Math.max(0, MAX_AID - used - attrition);
        return new Report(stage, aid);
    }
}
