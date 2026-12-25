package dev.afterfall;

/** Use the Overworld calendar so sleep and changes to daylight speed work naturally. */
public final class OutbreakCalendar {
    private OutbreakCalendar() {}

    public static long day(long overworldTime) {
        return 1 + Math.max(0L, overworldTime) / 24_000L;
    }

    // Report the current situation only. Never replay missed days or duplicate a bulletin.
    public static String bulletin(long currentDay, long lastReportedDay) {
        if (currentDay <= lastReportedDay) return null;
        if (currentDay == 1) return "message.afterfall.outbreak.alert";
        if (currentDay == 2) return "message.afterfall.outbreak.delays";
        if (currentDay == 3) return "message.afterfall.outbreak.outages";
        return "message.afterfall.outbreak.emergency";
    }
}
