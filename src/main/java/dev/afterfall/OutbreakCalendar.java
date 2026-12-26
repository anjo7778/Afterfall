package dev.afterfall;

/** Use the Overworld calendar so sleep and changes to daylight speed work naturally. */
public final class OutbreakCalendar {
    private OutbreakCalendar() {}

    public static long day(long overworldTime) {
        return 1 + Math.max(0L, overworldTime) / 24_000L;
    }

    public static boolean due(long day, long lastReportedDay) {
        return day > lastReportedDay;
    }
}
