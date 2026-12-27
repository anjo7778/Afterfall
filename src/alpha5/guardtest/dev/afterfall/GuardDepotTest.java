package dev.afterfall;

import static dev.afterfall.GuardDuty.Answer.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GuardDepotTest {
    private static final UUID GUARD = new UUID(1, 1), OTHER = new UUID(1, 2);
    private static final UUID FIRST = new UUID(2, 1), SECOND = new UUID(2, 2);
    private GuardDepot depot = new GuardDepot("depot", List.of());

    private GuardDuty.Answer reserve(UUID request, UUID guard, UUID last, int wanted, int stock, long now) {
        return depot.reserve(request, guard, last, "9mm", wanted, stock, now);
    }

    @Test
    void oneRequestIsServedOnceAlsoAfterARestart() {
        assertEquals(READY, reserve(FIRST, GUARD, null, 25, 64, 0));
        assertEquals(READY, reserve(FIRST, GUARD, null, 25, 64, 1));
        depot = new GuardDepot("depot", depot.save());
        assertEquals(25, depot.collect(FIRST, GUARD, "9mm", 64));
        assertEquals(0, depot.collect(FIRST, GUARD, "9mm", 39));
        depot = new GuardDepot("depot", depot.save());
        assertEquals(0, depot.collect(FIRST, GUARD, "9mm", 39));
        assertEquals(HELD, reserve(FIRST, GUARD, FIRST, 25, 39, 2));
        assertEquals(READY, reserve(SECOND, GUARD, FIRST, 25, 39, 3));
    }

    @Test
    void onlyTheGuardWhoAskedCanCollect() {
        assertEquals(READY, reserve(FIRST, GUARD, null, 25, 64, 0));
        assertEquals(0, depot.collect(FIRST, OTHER, "9mm", 64));
        assertEquals(0, depot.collect(FIRST, GUARD, "556", 64));
        assertEquals(0, depot.collect(FIRST, GUARD, "9mm", 24));
        assertEquals(0, depot.collect(SECOND, GUARD, "9mm", 64));
        assertEquals(HELD, reserve(FIRST, OTHER, null, 5, 64, 1));
        assertEquals(25, depot.collect(FIRST, GUARD, "9mm", 64));
    }

    @Test
    void promisedRoundsAreNotPromisedAgain() {
        assertEquals(READY, reserve(FIRST, GUARD, null, 25, 30, 0));
        assertEquals(READY, reserve(SECOND, OTHER, null, 25, 30, 0));
        assertEquals(5, depot.collect(SECOND, OTHER, "9mm", 30));
        assertEquals(25, depot.collect(FIRST, GUARD, "9mm", 25));
        depot = new GuardDepot("depot", List.of());
        assertEquals(READY, reserve(FIRST, GUARD, null, 25, 25, 0));
        assertEquals(NO_STOCK, reserve(SECOND, OTHER, null, 25, 25, 0));
        assertEquals(READY, depot.reserve(SECOND, OTHER, null, "556", 25, 25, 0));
    }

    @Test
    void anUnusedReservationRunsOut() {
        assertEquals(READY, reserve(FIRST, GUARD, null, 25, 25, 0));
        assertEquals(NO_STOCK, reserve(SECOND, OTHER, null, 25, 25, GuardDepot.RESERVED - 1));
        assertEquals(READY, reserve(SECOND, OTHER, null, 25, 25, GuardDepot.RESERVED));
        assertEquals(0, depot.collect(FIRST, GUARD, "9mm", 25));
    }

    @Test
    void releasingNeverUndoesACollection() {
        assertEquals(READY, reserve(FIRST, GUARD, null, 25, 25, 0));
        assertEquals(25, depot.collect(FIRST, GUARD, "9mm", 25));
        depot.release(FIRST);
        assertEquals(FIRST, depot.receipt(GUARD));
        assertEquals(1, depot.save().size());
    }

    /** A death clears the record. A copy of the guard from an older save must not start over with its old receipt. */
    @Test
    void aGuardFromBeforeItsDeathIsHeld() {
        assertEquals(READY, reserve(FIRST, GUARD, null, 25, 64, 0));
        assertEquals(25, depot.collect(FIRST, GUARD, "9mm", 64));
        depot.forget(GUARD);
        assertTrue(depot.save().isEmpty());
        assertEquals(HELD, reserve(SECOND, GUARD, FIRST, 25, 39, 1));
    }
}
