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
        assertTrue(OutbreakCalendar.due(1, 0));
        assertFalse(OutbreakCalendar.due(1, 1));
        assertFalse(OutbreakCalendar.due(1, 3));
        assertTrue(OutbreakCalendar.due(20, 1));
    }
}
