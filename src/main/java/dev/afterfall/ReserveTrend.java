package dev.afterfall;

import java.util.OptionalLong;

/**
 * Recent net depletion for one metered reserve, in server ticks. Use distinct instances
 * for each water grade or energy store. Discard history on unload or a supply change.
 */
final class ReserveTrend {
    private static final int INTERVAL = 20;
    private static final int WINDOW = 1200;
    private final int[] history = new int[WINDOW / INTERVAL + 1];
    private int latest;
    private int size;
    private long lastTick;

    void clear() {
        size = 0;
    }

    /** Sample once per server second. Missed observations must not imply zero consumption. */
    OptionalLong sample(long gameTick, int amount) {
        if (amount < 0 || gameTick < 0) throw new IllegalArgumentException("Negative reserve observation");
        if (size != 0 && gameTick != lastTick) {
            // A new supply after exhaustion needs a fresh window. A same-tick correction
            // still replaces the last reading without advancing the clock.
            if (history[latest] == 0 || gameTick < lastTick || gameTick - lastTick != INTERVAL) clear();
            else latest = (latest + 1) % history.length;
        }
        if (size == 0 || gameTick != lastTick) size = Math.min(size + 1, history.length);
        lastTick = gameTick;
        history[latest] = amount;
        if (amount == 0) return OptionalLong.of(0);
        if (size < history.length) return OptionalLong.empty();

        int decrease = history[(latest + 1) % history.length] - amount;
        if (decrease <= 0) return OptionalLong.empty();
        return OptionalLong.of((long) amount * WINDOW / decrease);
    }
}
