package dev.afterfall;

import java.util.HashSet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DistrictTest {
    @Test
    void boundariesAreSymmetricAroundZero() {
        assertEquals(new District(0, 0), District.at(0, 511));
        assertEquals(new District(1, -1), District.at(512, -1));
        assertEquals(new District(-1, -2), District.at(-512, -513));
    }

    @Test
    void allDistrictsLoseServicesGraduallyWithNoRestockOrTimeOverflow() {
        var closingDays = new HashSet<Integer>();
        for (int x = -64; x <= 64; x++) {
            District d = new District(x, -17);
            District.Report previous = d.report(94L, 1, 0, 0);
            assertEquals(new District.Report(District.Stage.OPEN, 4), previous);
            for (int day = 2; day <= 9; day++) {
                District.Report next = d.report(94L, day, 0, 0);
                int change = next.stage().ordinal() - previous.stage().ordinal();
                assertTrue(change == 0 || change == 1);
                assertTrue(next.aid() <= previous.aid());
                if (change == 1 && next.stage() == District.Stage.OFFLINE) closingDays.add(day);
                previous = next;
            }
            assertEquals(new District.Report(District.Stage.OFFLINE, 0), previous);
            assertEquals(previous, d.report(94L, Long.MAX_VALUE, 0, 0));
        }
        assertEquals(java.util.Set.of(6, 7, 8, 9), closingDays);
    }

    @Test
    void isolationCanStartAndEndBetweenDawnReports() {
        // Seed 3770. One casualty on Day 3, then three more late on Day 4.
        District d = District.at(52, 34);
        assertEquals(District.Stage.OPEN, d.report(3770L, 3, 1, 0).stage());
        assertEquals(District.Stage.STRAINED, d.report(3770L, 4, 1, 0).stage());
        assertEquals(District.Stage.STRAINED, d.report(3770L, 4, 2, 0).stage());
        assertEquals(District.Stage.ISOLATED, d.report(3770L, 4, 3, 0).stage());
        assertEquals(District.Stage.ISOLATED, d.report(3770L, 4, 4, 0).stage());
        assertEquals(District.Stage.OFFLINE, d.report(3770L, 5, 4, 0).stage());
    }

    @Test
    void localLossesAdvancePressureAndSpendingCanExhaustAidBeforeClosure() {
        District d = new District(0, 0);
        assertEquals(d.report(0, 4, 0, 0), d.report(0, 1, 3, 0));
        assertEquals(new District.Report(District.Stage.ISOLATED, 2), d.report(0, 4, 0, 1));
        assertEquals(new District.Report(District.Stage.ISOLATED, 0), d.report(0, 5, 0, 3));
        assertEquals(new District.Report(District.Stage.OFFLINE, 0), d.report(0, 1, 5, 0));
    }
}
