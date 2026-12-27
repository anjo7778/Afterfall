package dev.afterfall;

import static dev.afterfall.ShelterDispatch.Circuit.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ShelterDispatchTest {
    private static final Map<ShelterDispatch.Circuit, Integer> LOADS =
            Map.of(MEDICAL, 2, PUMPS, 6, VENTILATION, 3, LIGHTING, 3, INDUSTRY, 5);

    @Test
    void batteryTakesOverCriticalLoadsThenYieldsToRestoredGeneration() {
        var outage = ShelterDispatch.plan(0, 0, 100, LOADS);
        assertEquals(2, outage.grant(MEDICAL));
        assertEquals(6, outage.grant(PUMPS));
        assertEquals(3, outage.grant(VENTILATION));
        assertEquals(0, outage.grant(LIGHTING));
        assertEquals(0, outage.grant(INDUSTRY));
        assertEquals(new ShelterDispatch.Debit(0, 11),
                outage.debit(Map.of(MEDICAL, 2, PUMPS, 6, VENTILATION, 3)));

        var partial = ShelterDispatch.plan(1, 15, 89, LOADS);
        assertEquals(2, partial.grant(LIGHTING));
        assertEquals(2, partial.grant(INDUSTRY));
        var restored = ShelterDispatch.plan(2, 19, 89, LOADS);
        assertEquals(new ShelterDispatch.Debit(19, 0), restored.debit(LOADS));
    }

    @Test
    void shareShortfallsAndRotateSingleFeAcrossActiveCircuits() {
        var reduced = ShelterDispatch.plan(0, 4, 4, LOADS);
        assertEquals(2, reduced.grant(MEDICAL));
        assertEquals(3, reduced.grant(PUMPS));
        assertEquals(3, reduced.grant(VENTILATION));
        assertEquals(0, reduced.grant(LIGHTING));
        var two = Map.of(PUMPS, 2, VENTILATION, 2, INDUSTRY, 100);
        for (long tick : new long[]{12, 13, Long.MAX_VALUE}) {
            var plan = ShelterDispatch.plan(tick, 0, 1, two);
            assertEquals(0, plan.grant(MEDICAL));
            assertEquals(0, plan.grant(INDUSTRY));
            assertEquals(tick % 2 == 0 ? 1 : 0, plan.grant(PUMPS));
            assertEquals(tick % 2 == 0 ? 0 : 1, plan.grant(VENTILATION));
        }
    }

    @Test
    void rejectedOrPartiallyAcceptedOffersNeverCostExtraFe() {
        var plan = ShelterDispatch.plan(0, 5, 6, LOADS);
        assertEquals(new ShelterDispatch.Debit(0, 0), plan.debit(Map.of()));
        assertEquals(new ShelterDispatch.Debit(3, 0), plan.debit(Map.of(PUMPS, 3)));
        assertEquals(new ShelterDispatch.Debit(5, 2), plan.debit(Map.of(MEDICAL, 2, PUMPS, 5)));
        assertThrows(IllegalArgumentException.class, () -> plan.debit(Map.of(PUMPS, 7)));
        assertThrows(IllegalArgumentException.class, () -> plan.debit(Map.of(LIGHTING, 1)));
        assertThrows(IllegalArgumentException.class, () -> plan.debit(Map.of(MEDICAL, -1)));
        assertThrows(IllegalArgumentException.class, () -> ShelterDispatch.plan(0, -1, 0, LOADS));
        assertThrows(IllegalArgumentException.class, () -> ShelterDispatch.plan(0, 0, -1, LOADS));
        assertThrows(IllegalArgumentException.class, () -> ShelterDispatch.plan(0, 0, 0, Map.of(PUMPS, -1)));
    }

    @Test
    void repeatedPlanningAfterReloadHasNoHiddenBalanceOrCursor() {
        var demand = new EnumMap<ShelterDispatch.Circuit, Integer>(LOADS);
        var before = ShelterDispatch.plan(23, 2, 2, demand);
        demand.clear();
        var after = ShelterDispatch.plan(23, 2, 2, LOADS);
        for (var circuit : ShelterDispatch.Circuit.values()) assertEquals(before.grant(circuit), after.grant(circuit));
        assertEquals(2, after.grant(VENTILATION));
        var isolated = ShelterDispatch.plan(24, 8, 4, Map.of(PUMPS, 3, INDUSTRY, 10));
        assertEquals(0, isolated.grant(VENTILATION));
        assertEquals(5, isolated.grant(INDUSTRY));
    }

    @Test
    void everySmallSupplyCombinationConservesFe() {
        for (int primary = 0; primary <= 21; primary++) {
            for (int backup = 0; backup <= 12; backup++) {
                var plan = ShelterDispatch.plan(primary + backup, primary, backup, LOADS);
                var accepted = new EnumMap<ShelterDispatch.Circuit, Integer>(ShelterDispatch.Circuit.class);
                LOADS.forEach((circuit, requested) -> {
                    int grant = plan.grant(circuit);
                    assertTrue(grant >= 0 && grant <= requested);
                    accepted.put(circuit, grant);
                });
                assertEquals(Math.min(11, primary + backup),
                        accepted.get(MEDICAL) + accepted.get(PUMPS) + accepted.get(VENTILATION));
                assertEquals(Math.clamp(primary - 11, 0, 8), accepted.get(LIGHTING) + accepted.get(INDUSTRY));
                var debit = plan.debit(accepted);
                assertEquals(Math.min(primary, 19), debit.generation());
                assertEquals(Math.min(backup, Math.max(0, 11 - primary)), debit.battery());
            }
        }
    }

    @Test
    void combinedOffersCanExceedOneIntWithoutOverflow() {
        int max = Integer.MAX_VALUE;
        var loads = Map.of(MEDICAL, max, PUMPS, max, INDUSTRY, max);
        var plan = ShelterDispatch.plan(0, max, max, loads);
        assertEquals(0, plan.grant(INDUSTRY));
        assertEquals(new ShelterDispatch.Debit(max, max), plan.debit(Map.of(MEDICAL, max, PUMPS, max)));
    }
}
