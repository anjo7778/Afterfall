package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SettlementRosterTest {
    static UUID id(int n) {
        return new UUID(0, n);
    }

    static Settlement site(int n, Owner kind) {
        return new Settlement(id(n), kind, id(n + 10), n * 5000, -10,
                Optional.of(new Project(id(n + 20), "afterfall:shelter", 0, 12)));
    }

    @Test
    void membershipIsExclusiveAcrossOwners() {
        var roster = new SettlementRoster();
        assertTrue(roster.found(site(1, Owner.PLAYER)));
        assertTrue(roster.found(site(2, Owner.FACTION)));
        assertFalse(roster.found(site(1, Owner.FACTION)));
        var person = new Survivor(id(3), Role.POLICE, Role.POLICE.initial, new Needs(50, 10, 3),
                Personality.BOLD, Optional.empty());
        assertFalse(roster.register(person.join(id(8))));
        assertTrue(roster.register(person));
        assertFalse(roster.recruit(id(3), id(8)));
        assertTrue(roster.recruit(id(3), id(2)));
        assertFalse(roster.recruit(id(3), id(2)));
        assertFalse(roster.recruit(id(3), id(1)));
        assertFalse(roster.register(person));
        assertEquals(java.util.List.of(person.join(id(2))), roster.survivors());
    }

    @Test
    void checkpointsAreMonotonicAndBoundToProject() {
        var roster = new SettlementRoster();
        roster.found(site(1, Owner.PLAYER));
        assertFalse(roster.advance(id(1), id(22), 3));
        assertTrue(roster.advance(id(1), id(21), 6));
        for (int stale : new int[]{-1, 3, 6, 13}) assertFalse(roster.advance(id(1), id(21), stale));
        assertEquals(6, roster.settlements().getFirst().project().orElseThrow().completed());
        assertTrue(roster.advance(id(1), id(21), 12));
    }

    @Test
    void profilesHaveBoundedValues() {
        assertThrows(IllegalArgumentException.class, () -> new Needs(-1, 50, 50));
        assertThrows(IllegalArgumentException.class, () -> new Skills(1, 11, 2));
        assertThrows(IllegalArgumentException.class, () -> new Project(id(1), "hut", 1, 0));
        assertTrue(Role.CIVILIAN.initial.construction() > Role.MILITARY.initial.construction());
        assertTrue(Role.MILITARY.initial.combat() > Role.POLICE.initial.combat());
        assertTrue(Role.POLICE.initial.policing() > Role.CIVILIAN.initial.policing());
    }
}
