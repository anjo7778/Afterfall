package dev.afterfall;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OutbreakCalendarTest {
    @Test
    void dayChangesAtDawn() {
        assertEquals(1L, OutbreakCalendar.day(-1));
        assertEquals(1L, OutbreakCalendar.day(0));
        assertEquals(1L, OutbreakCalendar.day(23_999));
        assertEquals(2L, OutbreakCalendar.day(24_000));
        assertEquals(4L, OutbreakCalendar.day(72_000));
    }

    @Test
    void reloadRewindAndSkippedDays() {
        assertEquals("message.afterfall.outbreak.alert", OutbreakCalendar.bulletin(1, 0));
        assertNull(OutbreakCalendar.bulletin(1, 1));
        assertNull(OutbreakCalendar.bulletin(1, 3));
        assertEquals("message.afterfall.outbreak.delays", OutbreakCalendar.bulletin(2, 1));
        assertEquals("message.afterfall.outbreak.outages", OutbreakCalendar.bulletin(3, 1));
        assertEquals("message.afterfall.outbreak.emergency", OutbreakCalendar.bulletin(20, 1));
    }
}
