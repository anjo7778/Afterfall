package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;
import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class GuardRationTest {
    private static SettlementData reload(SettlementData data) {
        return SettlementData.load(data.save(new CompoundTag(), null), null);
    }

    @Test
    void automaticGuardKeepsIdentityAndConsumesOnlyItsOwnFoodAcrossUnload() {
        for (var role : new Role[]{Role.POLICE, Role.MILITARY}) {
            var data = new SettlementData();
            var guard = id(410);
            assertTrue(data.foundIndependent(id(411), 0, 0, 0));
            assertTrue(data.foundIndependent(id(412), 96, 0, 0));
            var site = data.civilianHome(id(411));
            var neighbor = data.civilianHome(id(412));
            var full = new CampStock(8, 3, 4, 2, false, 7, 24000, 0);
            data.camps.put(site, full);
            data.camps.put(neighbor, full);
            assertTrue(data.joinCamp(site, guard, 0, role));
            assertFalse(data.joinCamp(neighbor, guard, 0, role));
            assertFalse(data.joinCamp(site, id(413), 0, role));
            assertEquals(7, data.camps.get(site).food());
            assertNull(data.civilianHome(guard));
            assertEquals(site, data.memberHome(guard));
            assertFalse(CampGuard.vacancy(site, data.camps.get(site), data.survivors()));
            data.presence(guard, true);
            for (int t = 200; t <= 1000; t += 200) {
                assertTrue(data.simulate(guard, t, false, false, true, true, null));
                data = reload(data);
                assertFalse(data.simulate(guard, t, false, false, true, true, null));
            }
            assertEquals(full.feed().feed().observe(2, null, 0), data.camps.get(site));
            assertEquals(full, data.camps.get(neighbor));
            assertEquals(1, data.ration(guard).bread());
            assertTrue(data.canWorkAway(guard));
            assertEquals(3, data.survivors().size());
            var person = data.survivors().stream().filter(p -> p.id().equals(guard)).findFirst().orElseThrow();
            assertEquals(role, person.role());
            assertEquals(role.initial, person.skills());
            assertFalse(CampGuard.lookout(site, person, null));
            data.residentKilled(guard, 1200);
            assertNull(data.memberHome(guard));
            assertNull(data.ration(guard));
            assertEquals(1, data.camps.get(site).growth().population());
            assertTrue(CampGuard.vacancy(site, data.camps.get(site), data.survivors()));
        }
    }

    @Test
    void lastLoafCannotBeSpentTwiceOrTakenFromAnotherSettlement() {
        var data = new SettlementData();
        var owner = id(421);
        var other = id(422);
        var guard = id(423);
        var civilian = id(424);
        assertTrue(data.found(id(425), Owner.PLAYER, owner, 0, 0, Optional.empty()));
        assertTrue(data.found(id(426), Owner.PLAYER, other, 80, 0, Optional.empty()));
        var site = data.settlement(id(425));
        var neighbor = data.settlement(id(426));
        assertTrue(data.register(guard, Role.POLICE, Role.POLICE.initial, new Needs(0, 0, 0), Personality.BOLD));
        assertTrue(data.register(civilian, Role.CIVILIAN, Role.CIVILIAN.initial, new Needs(0, 0, 0), Personality.CAUTIOUS));
        assertTrue(data.recruit(guard, site.id()));
        assertTrue(data.recruit(civilian, site.id()));
        assertFalse(data.deposit(site, other, 0));
        assertTrue(data.deposit(site, owner, 0));
        assertTrue(data.deposit(neighbor, other, 0));
        assertTrue(data.simulate(civilian, 200, true, true));
        assertEquals(1, data.ration(civilian).bread());
        data = reload(data);
        assertEquals(0, data.camps.bread(site));
        for (int t = 200; t <= 1000; t += 200) assertTrue(data.simulate(guard, t, true, true));
        assertFalse(data.canWorkAway(guard));
        assertEquals(SquadOrder.Mode.DEFEND, SquadOrder.duty(SquadOrder.Mode.PATROL, data.canWorkAway(guard)));
        assertEquals(SquadOrder.Mode.FOLLOW, SquadOrder.duty(SquadOrder.Mode.FOLLOW, false));
        assertEquals(SquadOrder.Mode.HOLD, SquadOrder.duty(SquadOrder.Mode.HOLD, false));
        assertEquals(0, data.ration(guard).bread());
        assertEquals(1, data.camps.bread(neighbor));
        assertTrue(data.deposit(data.memberHome(guard), owner, 1000));
        assertTrue(data.simulate(guard, 1200, true, true));
        assertFalse(data.canWorkAway(guard));
        data = reload(data);
        assertFalse(data.simulate(guard, 1200, true, true));
        assertTrue(data.simulate(guard, 1400, true, true));
        assertTrue(data.canWorkAway(guard));
        assertEquals(SquadOrder.Mode.PATROL, SquadOrder.duty(SquadOrder.Mode.PATROL, data.canWorkAway(guard)));
        assertEquals(0, data.ration(guard).bread());
        assertEquals(0, data.camps.bread(site));
        assertEquals(1, data.camps.bread(neighbor));
    }

    @Test
    void lookoutsExcludeLeaderWorkerAndHungryResidents() {
        var home = new Settlement(id(440), Owner.FACTION, id(441), 0, 0, Optional.empty());
        var leader = new Survivor(id(441), Role.CIVILIAN, Role.CIVILIAN.initial,
                new Needs(0, 0, 0), Personality.BOLD, Optional.of(home.id()));
        var scout = new Survivor(id(442), Role.CIVILIAN, Role.CIVILIAN.initial,
                new Needs(0, 0, 0), Personality.BOLD, Optional.of(home.id()));
        var hungry = new Survivor(id(443), Role.CIVILIAN, Role.CIVILIAN.initial,
                new Needs(Ration.MEAL, 0, 0), Personality.BOLD, Optional.of(home.id()));
        assertFalse(CampGuard.lookout(home, leader, null));
        assertFalse(CampGuard.lookout(home, hungry, null));
        assertFalse(CampGuard.lookout(home, scout, scout.id()));
        assertTrue(CampGuard.lookout(home, scout, null));
    }
}
