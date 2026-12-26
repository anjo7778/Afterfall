package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SettlementRosterTest {
    @Test
    void offerReusesOnlyPlayerSitesAndPreservesSpecialists() {
        var roster = new SettlementRoster();
        assertTrue(roster.found(site(1, Owner.FACTION)));
        assertEquals(Offer.FOUNDED, roster.offer(id(11), id(2), 25, -4));
        var home = roster.settlements().getLast();
        assertEquals(Owner.PLAYER, home.kind());
        assertEquals(id(11), home.owner());
        assertEquals(25, home.x());
        assertEquals(-4, home.z());
        var civilian = roster.survivor(id(2)).orElseThrow();
        assertEquals(Role.CIVILIAN, civilian.role());
        assertEquals(Role.CIVILIAN.initial, civilian.skills());
        assertEquals(Optional.of(home.id()), civilian.settlement());
        for (Role role : new Role[]{Role.POLICE, Role.MILITARY}) {
            var specialist = new Survivor(id(5 + role.ordinal()), role, new Skills(2, 4, 6),
                    new Needs(7, 8, 9), Personality.BOLD, Optional.empty());
            assertTrue(roster.register(specialist));
            assertEquals(Offer.JOINED, roster.offer(id(11), specialist.id(), 30, 5));
            assertEquals(specialist.join(home.id()), roster.survivor(specialist.id()).orElseThrow());
        }
        assertEquals(Offer.MEMBER, roster.offer(id(11), id(2), 0, 0));
        assertEquals(Offer.MEMBER, roster.offer(id(90), id(2), 0, 0));
        assertEquals(2, roster.settlements().size());
        assertEquals(3, roster.survivors().size());
    }

    @Test
    void ambiguousDestinationDoesNotRegisterOrMoveAnyone() {
        var roster = new SettlementRoster();
        roster.found(site(1, Owner.PLAYER));
        roster.found(new Settlement(id(2), Owner.PLAYER, id(11), 5, 6, Optional.empty()));
        assertEquals(Offer.AMBIGUOUS, roster.offer(id(11), id(3), 0, 0));
        assertTrue(roster.survivors().isEmpty());
        assertEquals(2, roster.settlements().size());
    }

    @Test
    void uniformedOffersUseTheirOwnSkillsAndRejectConflictingProfiles() {
        var roster = new SettlementRoster();
        assertEquals(Offer.FOUNDED, roster.offer(id(1), id(2), 7, 9, Role.POLICE));
        assertEquals(Offer.JOINED, roster.offer(id(1), id(3), 5, 8, Role.MILITARY));
        var officer = roster.survivor(id(2)).orElseThrow();
        var soldier = roster.survivor(id(3)).orElseThrow();
        assertEquals(Role.POLICE, officer.role());
        assertEquals(Role.POLICE.initial, officer.skills());
        assertEquals(Role.MILITARY, soldier.role());
        assertEquals(Role.MILITARY.initial, soldier.skills());
        assertEquals(officer.settlement(), soldier.settlement());
        assertEquals(Offer.MEMBER, roster.offer(id(4), id(2), 5, 8, Role.POLICE));
        var trained = new Survivor(id(5), Role.POLICE, new Skills(3, 9, 6),
                new Needs(55, 40, 70), Personality.BOLD, Optional.empty());
        assertTrue(roster.register(trained));
        assertEquals(Offer.UNAVAILABLE, roster.offer(id(4), id(5), 7, 9, Role.MILITARY));
        assertEquals(trained, roster.survivor(id(5)).orElseThrow());
        assertEquals(1, roster.settlements().size());
        assertEquals(Offer.JOINED, roster.offer(id(1), id(5), 7, 9, Role.POLICE));
        assertEquals(trained.join(officer.settlement().orElseThrow()), roster.survivor(id(5)).orElseThrow());
    }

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
