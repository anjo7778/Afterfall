package dev.afterfall;

import java.util.Arrays;

/** Render intervals only. Count slow frames at full precision, then sort once at the end. */
final class FrameWindow {
    record Summary(int frames, double seconds, double fps, double p95Ms, double p99Ms, double worstMs,
                   int over25Ms, int below30Fps, int over50Ms) {}

    private long[] intervals = new long[4096];
    private int count;
    private long elapsed;
    private int over25;
    private int below30;
    private int over50;

    void add(long nanos) {
        if (nanos <= 0) throw new IllegalArgumentException("Non-positive interval");
        if (count == intervals.length) intervals = Arrays.copyOf(intervals, count * 2);
        intervals[count++] = nanos;
        elapsed += nanos;
        if (nanos > 25_000_000L) over25++;
        if (nanos > 1_000_000_000L / 30) below30++;
        if (nanos > 50_000_000L) over50++;
    }

    Summary summarize() {
        if (count == 0) throw new IllegalStateException("No frame intervals");
        Arrays.sort(intervals, 0, count);
        double seconds = elapsed / 1e9;
        return new Summary(count, seconds, count / seconds, percentile(95), percentile(99),
                intervals[count - 1] / 1e6, over25, below30, over50);
    }

    private double percentile(int percent) {
        return intervals[(count * percent - 1) / 100] / 1e6;
    }
}
