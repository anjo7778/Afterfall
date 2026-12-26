package dev.afterfall;

import static dev.afterfall.Construction.*;
import static dev.afterfall.SettlementRoster.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ConstructionTest {
    private static Order job(int n, Plan plan) {
        return new Order(new UUID(1, n), plan, n * 4, -60, 0);
    }

    private static Settlement site(Owner kind) {
        return new Settlement(new UUID(2, kind.ordinal()), kind, new UUID(3, 4), 0, 0, Optional.empty());
    }

    @Test
    void billsProgressAndPromotionAreIdenticalForBothOwners() {
        for (Owner kind : Owner.values()) {
            var first = job(1, Plan.SHELTER_V1);
            var second = job(2, Plan.BARRICADE_V1);
            var home = enqueue(enqueue(site(kind), first), second);
            assertEquals(8, first.plan().remaining(Material.OAK_LOG, 0));
            assertEquals(9, first.plan().remaining(Material.OAK_PLANKS, 0));
            assertEquals(3, second.plan().remaining(Material.COBBLESTONE, 0));
            assertSame(home, next(home, first.at(0), Material.COBBLESTONE));
            for (int i = 0; i < 17; i++) {
                var material = i < 8 ? Material.OAK_LOG : Material.OAK_PLANKS;
                home = next(home, first.at(i), material);
                assertSame(home, next(home, first.at(i), material));
            }
            assertEquals(List.of(second), home.queue());
            assertEquals(second.at(0), home.project().orElseThrow());
            for (int i = 0; i < 3; i++) home = next(home, second.at(i), Material.COBBLESTONE);
            assertTrue(home.queue().isEmpty());
            assertTrue(home.project().isEmpty());
        }
    }

    @Test
    void claimsAndCheckpointsCannotBeBypassed() {
        var roster = new SettlementRoster();
        var order = job(1, Plan.SHELTER_V1);
        var home = enqueue(site(Owner.PLAYER), order);
        assertTrue(roster.found(home));
        assertFalse(roster.advance(home.id(), order.id(), 9));
        var overlap = new Order(new UUID(1, 9), Plan.BARRICADE_V1, 6, -58, 1);
        assertSame(home, enqueue(home, overlap));
        assertFalse(roster.found(enqueue(site(Owner.FACTION), overlap)));
        assertTrue(roster.replace(home, cancel(home, 0)));
        assertFalse(roster.replace(home, cancel(home, 0)));
        assertTrue(roster.found(enqueue(site(Owner.FACTION), overlap)));
        assertThrows(IllegalArgumentException.class, () -> validate(List.of(order), Optional.of(order.at(17))));
        assertThrows(IllegalArgumentException.class, () -> validate(List.of(order), Optional.of(overlap.at(0))));
    }

    @Test
    void boundedQueueAndCancellationProtectEarlierWork() {
        var home = site(Owner.PLAYER);
        for (int i = 0; i < LIMIT; i++) home = enqueue(home, job(i, Plan.BARRICADE_V1));
        assertSame(home, enqueue(home, job(7, Plan.BARRICADE_V1)));
        assertSame(home, cancel(home, LIMIT));
        home = next(home, home.project().orElseThrow(), Material.COBBLESTONE);
        assertEquals(1, completed(cancel(home, 2)));
        assertEquals(0, completed(cancel(home, 0)));
        var legacy = new Settlement(home.id(), home.kind(), home.owner(), 0, 0, home.project());
        assertSame(legacy, enqueue(legacy, job(1, Plan.SHELTER_V1)));
    }
}
