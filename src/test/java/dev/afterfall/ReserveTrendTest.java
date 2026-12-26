package dev.afterfall;

import static org.junit.jupiter.api.Assertions.*;

import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

class ReserveTrendTest {
    @Test
    void requiresACompleteMinuteAndReplacesDuplicateSamples() {
        var trend = new ReserveTrend();
        for (int i = 0; i < 60; i++) {
            assertTrue(trend.sample(i * 20, 8000 - i * 10).isEmpty());
            assertTrue(trend.sample(i * 20, 8000 - i * 10).isEmpty());
        }
        assertEquals(OptionalLong.of(14800), trend.sample(1200, 7400));
        assertEquals(OptionalLong.of(8400), trend.sample(1200, 7000));
        assertEquals(OptionalLong.of(8388), trend.sample(1220, 6990));
    }

    @Test
    void emptyIsKnownButStableAndRefillingStoresHaveNoExhaustionTime() {
        var trend = new ReserveTrend();
        assertEquals(OptionalLong.of(0), trend.sample(0, 0));
        for (int i = 1; i <= 61; i++) assertTrue(trend.sample(i * 20, 500).isEmpty());
        assertTrue(trend.sample(1240, 600).isEmpty());
        assertEquals(OptionalLong.of(0), trend.sample(1260, 0));
    }

    @Test
    void refillAfterExhaustionCannotInheritThePreOutageRate() {
        var trend = new ReserveTrend();
        for (int i = 0; i < 60; i++) trend.sample(i * 20, 6000 - i * 100);
        assertEquals(OptionalLong.of(0), trend.sample(1200, 0));
        for (int i = 0; i < 60; i++) {
            assertTrue(trend.sample(1220 + i * 20, 500 - i).isEmpty());
        }
        assertEquals(OptionalLong.of(8800), trend.sample(2420, 440));
    }

    @Test
    void correctingAnEmptyReadingWithinTheTickKeepsContinuousHistory() {
        var trend = new ReserveTrend();
        for (int i = 0; i < 60; i++) trend.sample(i * 20, 6000 - i * 10);
        assertEquals(OptionalLong.of(0), trend.sample(1200, 0));
        assertEquals(OptionalLong.of(10800), trend.sample(1200, 5400));
    }

    @Test
    void missingReadingsRollbackAndSupplyChangesInvalidateEarlierUse() {
        for (long nextTick : new long[]{1240, 200, 1220}) {
            var trend = new ReserveTrend();
            for (int i = 0; i <= 60; i++) trend.sample(i * 20, 500 - i);
            if (nextTick == 1220) trend.clear();
            for (int i = 0; i < 60; i++) assertTrue(trend.sample(nextTick + i * 20, 400 - i).isEmpty());
            assertEquals(OptionalLong.of(6800), trend.sample(nextTick + 1200, 340));
        }
    }

    @Test
    void preservesSmallDrawsAgainstLargeReservesAndRejectsInvalidReadings() {
        var trend = new ReserveTrend();
        for (int i = 0; i < 60; i++) trend.sample(i * 20, Integer.MAX_VALUE);
        assertEquals(OptionalLong.of((Integer.MAX_VALUE - 1L) * 1200), trend.sample(1200, Integer.MAX_VALUE - 1));
        assertThrows(IllegalArgumentException.class, () -> trend.sample(-1, 1));
        assertThrows(IllegalArgumentException.class, () -> trend.sample(1220, -1));
    }
}
