package dev.afterfall;

import static dev.afterfall.GuardDuty.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The real rules and the real ledger with simulated guards. Shows nothing about Minecraft or TaCZ. */
class GuardDutyTest {
    private static final String AMMO = "9mm";
    private long now, ids;
    private final Depot depot = new Depot();

    private final class Depot {
        int stock = 64;
        String ammo = AMMO;
        GuardDepot ledger = new GuardDepot("depot", List.of());
        final Set<UUID> served = new HashSet<>();

        void restart() { ledger = new GuardDepot("depot", ledger.save()); }

        boolean promised() { return ledger.save().stream().anyMatch(entry -> !entry.collected()); }
    }

    private final class Guard implements Body {
        final UUID id = new UUID(1, ++ids);
        int loaded = 5, hand, fired, asked, left, reloading;
        boolean armed = true, threat, shelter, blocked, foreign;
        Place at = Place.POST, going;
        Saved disk = Saved.NEW;
        GuardDuty duty;

        Guard() { restart(); }

        void restart() {
            duty = new GuardDuty(disk, () -> new UUID(2, ++ids));
            going = null;
            reloading = 0;
        }

        void tick() { if (duty.wants(this, now)) duty.tick(this, now); }

        @Override public boolean armed() { return armed; }
        @Override public int loaded() { return loaded; }
        @Override public int capacity() { return 30; }
        @Override public int spare() { return hand; }
        @Override public boolean threatened() { return threat; }
        @Override public boolean cover() { return shelter; }
        @Override public boolean at(Place place) { return at == place; }
        @Override public boolean walk(Place place) {
            if (blocked && place == Place.DEPOT) return false;
            if (going != place) {
                going = place;
                left = 5;
                at = null;
            }
            if (--left <= 0) at = place;
            return true;
        }
        @Override public void patrol() { going = null; }
        @Override public void stay() { going = null; }
        @Override public void reload() {
            if (++reloading < 10) return;
            reloading = 0;
            int moved = Math.min(capacity() - loaded, hand);
            hand -= moved;
            loaded += moved;
        }
        @Override public Answer reserve(UUID request, UUID last) {
            asked++;
            if (foreign || hand > 0) return Answer.HANDS_FULL;
            return depot.ledger.reserve(request, id, last, AMMO, capacity() - loaded, matching(), now);
        }
        @Override public Answer collect(UUID request, UUID last) {
            assertEquals(Place.DEPOT, at, "collected from afar");
            int count = depot.ledger.collect(request, id, AMMO, matching());
            if (count == 0) return Answer.NO_STOCK;
            assertTrue(depot.served.add(request), "request served twice");
            depot.stock -= count;
            hand += count;
            return Answer.READY;
        }
        private int matching() { return depot.ammo.equals(AMMO) ? depot.stock : 0; }
        @Override public void release(UUID request) { depot.ledger.release(request); }
        @Override public void save(Saved saved) { disk = saved; }
    }

    private void run(int ticks, Guard... guards) {
        for (int i = 0; i < ticks; i++) {
            now++;
            for (var guard : guards) guard.tick();
        }
    }

    private void runUntil(Guard guard, Step step) {
        for (int i = 0; i < 1000 && guard.duty.step() != step; i++) run(1, guard);
        assertEquals(step, guard.duty.step());
    }

    private void check(Guard guard, int loaded, int hand, int stock) {
        assertEquals(List.of(loaded, hand, stock), List.of(guard.loaded, guard.hand, depot.stock));
    }

    @Test
    void aLowGuardCollectsOnceReloadsAndReturns() {
        var guard = new Guard();
        var steps = new ArrayList<Step>();
        for (int i = 0; i < 200; i++) {
            run(1, guard);
            if (steps.isEmpty() || steps.getLast() != guard.duty.step()) steps.add(guard.duty.step());
        }
        assertEquals(List.of(Step.WALK, Step.RELOAD, Step.RETURN, Step.PATROL), steps);
        check(guard, 30, 0, 39);
        run(3000, guard);
        check(guard, 30, 0, 39);
        assertEquals(1, depot.served.size());
    }

    @Test
    void enoughRoundsAreNoReasonToLeave() {
        var guard = new Guard();
        guard.loaded = 8;
        run(1000, guard);
        assertEquals(0, guard.asked);
        check(guard, 8, 0, 64);
    }

    @Test
    void aThreatenedGuardHidesFirstButNotForever() {
        var guard = new Guard();
        guard.threat = guard.shelter = true;
        run(HIDE, guard);
        assertEquals(Step.COVER, guard.duty.step());
        assertEquals(Place.COVER, guard.at);
        check(guard, 5, 0, 64);
        run(100, guard);
        check(guard, 30, 0, 39);
        assertFalse(guard.duty.wants(guard, now), "a loaded guard has to fight");
    }

    @Test
    void aThreatThatComesAndGoesCannotStarveTheGuard() {
        var guard = new Guard();
        guard.shelter = true;
        for (int i = 0; i < 100; i++) {
            guard.threat = i % 2 == 0;
            run(6, guard);
        }
        check(guard, 30, 0, 39);
    }

    @Test
    void anEmptyDepotIsAskedRarelyAndServesLater() {
        var guard = new Guard();
        depot.stock = 0;
        run(RETRY * 2, guard);
        assertTrue(guard.asked <= 2, "asked " + guard.asked);
        assertFalse(guard.disk.held());
        depot.stock = 64;
        run(RETRY + 100, guard);
        check(guard, 30, 0, 39);
    }

    @Test
    void wrongAmmunitionAndFullHandsMoveNothing() {
        var guard = new Guard();
        depot.ammo = "556";
        run(1000, guard);
        check(guard, 5, 0, 64);
        depot.ammo = AMMO;
        guard.foreign = true;
        run(1000, guard);
        check(guard, 5, 0, 64);
        assertFalse(guard.disk.held());
    }

    @Test
    void aBlockedGuardGivesItsReservationBack() {
        var guard = new Guard();
        depot.stock = 25;
        guard.blocked = true;
        run(10, guard);
        assertTrue(depot.promised());
        run(NO_ROUTE, guard);
        assertFalse(depot.promised());
        var other = new Guard();
        run(100, guard, other);
        check(other, 30, 0, 0);
        depot.stock = 25;
        guard.blocked = false;
        run(RETRY + 100, guard);
        check(guard, 30, 0, 0);
    }

    @Test
    void competingGuardsNeverShareRounds() {
        var first = new Guard();
        var second = new Guard();
        depot.stock = 30;
        run(200, first, second);
        check(first, 30, 0, 0);
        check(second, 10, 0, 0);
    }

    @Test
    void stockTakenOnTheWayIsNoFault() {
        var guard = new Guard();
        runUntil(guard, Step.WALK);
        depot.stock = 0;
        run(100, guard);
        check(guard, 5, 0, 0);
        assertFalse(guard.disk.held() || depot.promised());
    }

    @Test
    void roundsInTheHandAreLoadedBeforeAskingAgain() {
        var guard = new Guard();
        runUntil(guard, Step.RELOAD);
        check(guard, 5, 25, 39);
        guard.restart();
        depot.restart();
        guard.threat = true;
        run(200, guard);
        check(guard, 30, 0, 39);
    }

    @Test
    void withoutAUsableGunNothingHappens() {
        var guard = new Guard();
        guard.armed = false;
        run(1000, guard);
        assertEquals(0, guard.asked);
        guard.armed = true;
        runUntil(guard, Step.WALK);
        guard.armed = false;
        run(1, guard);
        assertEquals(Step.PATROL, guard.duty.step());
        assertFalse(depot.promised());
        check(guard, 5, 0, 64);
    }

    @Test
    void aRestartOnTheWayContinuesTheSameRequest() {
        var guard = new Guard();
        runUntil(guard, Step.WALK);
        var request = guard.disk.request();
        guard.restart();
        depot.restart();
        run(200, guard);
        check(guard, 30, 0, 39);
        assertEquals(Set.of(request), depot.served);
    }

    /** The depot was saved with the rounds gone, the guard was not. */
    @Test
    void anOlderGuardIsHeld() {
        for (boolean asked : List.of(true, false)) {
            var guard = new Guard();
            depot.stock = 64;
            if (asked) runUntil(guard, Step.WALK);
            var older = guard.disk;
            runUntil(guard, Step.RELOAD);
            guard.disk = older;
            guard.hand = 0;
            guard.restart();
            depot.restart();
            run(3000, guard);
            assertTrue(guard.disk.held());
            check(guard, 5, 0, 39);
        }
    }

    /** The guard was saved with the rounds, the depot was not. The copy in the depot stays there. */
    @Test
    void anOlderDepotGivesThisGuardNothingMore() {
        var guard = new Guard();
        runUntil(guard, Step.WALK);
        var older = depot.ledger.save();
        runUntil(guard, Step.PATROL);
        depot.ledger = new GuardDepot("depot", older);
        depot.stock = 64;
        guard.loaded = 0;
        guard.restart();
        run(3000, guard);
        assertTrue(guard.disk.held());
        check(guard, 0, 0, 64);
    }

    /** Fights, thefts, blocked ways, deliveries and clean restarts in any order. No round appears or disappears. */
    @Test
    void randomInterruptionsNeverChangeTheTotal() {
        for (int seed = 0; seed < 300; seed++) {
            var random = new Random(seed);
            depot.ledger = new GuardDepot("depot", List.of());
            depot.stock = 40;
            var guards = new Guard[] {new Guard(), new Guard()};
            int total = 50;
            for (int step = 0; step < 400; step++) {
                var guard = guards[random.nextInt(2)];
                switch (random.nextInt(12)) {
                    case 0 -> guard.threat = !guard.threat;
                    case 1 -> guard.shelter = !guard.shelter;
                    case 2 -> guard.blocked = !guard.blocked;
                    case 3 -> guard.armed = random.nextInt(4) > 0;
                    case 4 -> {
                        int taken = Math.min(depot.stock, random.nextInt(20));
                        depot.stock -= taken;
                        total -= taken;
                    }
                    case 5 -> {
                        depot.stock += 10;
                        total += 10;
                    }
                    case 6 -> {
                        for (var each : guards) each.restart();
                        depot.restart();
                    }
                    case 7 -> now += random.nextInt(1500);
                    case 8 -> {
                        int shots = Math.min(guard.loaded, random.nextInt(30));
                        guard.loaded -= shots;
                        guard.fired += shots;
                    }
                    default -> {}
                }
                run(random.nextInt(20), guards);
                int sum = depot.stock;
                for (var each : guards) {
                    sum += each.loaded + each.hand + each.fired;
                    assertFalse(each.disk.held(), "held without a crash, seed " + seed);
                }
                assertEquals(total, sum, "seed " + seed + " step " + step);
                assertTrue(depot.stock >= 0);
            }
        }
        assertTrue(depot.served.size() >= 300, "hardly anything collected: " + depot.served.size());
    }
}
