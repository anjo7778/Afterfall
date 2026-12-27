package dev.afterfall;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.HashSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StartingPartyTest {
    private final UUID owner = UUID.randomUUID();

    @Test
    void initialChoiceIsOwnerOnlyAndSingleUse() {
        var party = new StartingParty();
        assertTrue(party.begin(owner, StartingParty.ASK));
        assertTrue(party.choosing());
        party.tick(owner, true, f -> fail("suggestion is not a selection"));
        assertFalse(party.choose(UUID.randomUUID(), 1));
        assertFalse(party.choose(owner, -1));
        assertFalse(party.choose(owner, 5));
        assertTrue(party.choose(owner, 0));
        assertFalse(party.active());
        assertFalse(party.choose(owner, 4));
        assertFalse(party.begin(owner, 4));
        party.tick(owner, true, f -> fail("zero means no friends"));
    }

    @Test
    void rememberedPreferenceUsesDistinctIdentitiesPerNewWorld() {
        var seen = new HashSet<UUID>();
        for (int count = 0; count <= 4; count++) {
            for (int world = 0; world < 2; world++) {
                var party = new StartingParty();
                assertTrue(party.begin(owner, count));
                int before = seen.size();
                party.tick(owner, true, f -> seen.add(f.id()));
                assertEquals(before + count, seen.size());
                assertFalse(party.active());
                assertFalse(party.begin(owner, count));
                party.tick(owner, true, f -> fail("rejoin"));
            }
        }
    }

    @Test
    void partialFailureOnlyRetriesOutstandingIdentityAndNeverReplacesDeadFriend() {
        var party = new StartingParty();
        party.begin(owner, 4);
        var live = new HashMap<Integer, UUID>();
        var attempts = new HashMap<Integer, UUID>();
        party.tick(owner, true, f -> {
            attempts.put(f.slot(), f.id());
            if (f.slot() == 2) return false;
            live.put(f.slot(), f.id());
            return true;
        });
        live.remove(0);
        assertEquals(1, party.missing());
        for (int i = 0; i < 19; i++) party.tick(owner, true, f -> fail("early retry"));
        party.tick(owner, true, f -> {
            assertEquals(2, f.slot());
            assertEquals(attempts.get(2), f.id());
            live.put(f.slot(), f.id());
            party.tick(owner, true, other -> fail("reentrant spawn"));
            return true;
        });
        assertFalse(party.active());
        assertEquals(3, live.size());
        assertFalse(live.containsKey(0));
    }

    @Test
    void blockedSitesExpireAndMovementOrLifecycleCancellationEndsAllRetries() {
        var party = new StartingParty();
        party.begin(owner, 1);
        int[] attempts = {0};
        for (int i = 0; i < 500; i++) party.tick(owner, true, f -> {
            attempts[0]++;
            return false;
        });
        assertEquals(StartingParty.ATTEMPTS, attempts[0]);
        assertFalse(party.active());
        assertFalse(party.choose(owner, 1));
        for (int i = 0; i < 3; i++) {
            var pending = new StartingParty();
            pending.begin(owner, 2);
            if (i == 0) pending.stop();
            if (i == 1) pending.tick(owner, false, f -> fail("left spawn or dead"));
            if (i == 2) pending.tick(UUID.randomUUID(), true, f -> fail("different player"));
            assertFalse(pending.active());
            assertFalse(pending.begin(owner, 2));
            pending.tick(owner, true, f -> fail("late arrival"));
        }
    }

    @Test
    void choiceExpiresWithoutDefaultSpawn() {
        var party = new StartingParty();
        party.begin(owner, StartingParty.ASK);
        for (int i = 0; i < StartingParty.CHOICE_TICKS; i++) party.tick(owner, true, f -> fail());
        assertFalse(party.choose(owner, 1));
        assertFalse(party.active());
    }

    @Test
    void ordinaryRecruitmentThenExplicitAppointmentRetainFriendIdentity() {
        var party = new StartingParty();
        var data = new SettlementData();
        party.begin(owner, 1);
        party.tick(owner, true, f -> {
            assertTrue(data.settlements().isEmpty());
            var home = UUID.randomUUID();
            assertTrue(data.found(home, SettlementRoster.Owner.PLAYER, owner, 0, 0, java.util.Optional.empty()));
            var site = data.settlement(home);
            assertFalse(data.governors.appoint(site, owner, f.id(), 0));
            var role = SettlementRoster.Role.CIVILIAN;
            assertTrue(data.register(f.id(), role, role.initial, new SettlementRoster.Needs(0, 0, 0),
                    SettlementRoster.Personality.BOLD));
            assertTrue(data.recruit(f.id(), home));
            assertNull(data.governors.office(site));
            assertTrue(data.governors.appoint(site, owner, f.id(), 0));
            assertEquals(f.id(), data.governors.office(site).citizen());
            assertTrue(data.governors.dismiss(site, owner));
            assertSame(site, data.civilianHome(f.id()));
            return true;
        });
        assertFalse(party.active());
    }
}
