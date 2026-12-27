package dev.afterfall;

import static dev.afterfall.Construction.Plan.BARRICADE_V1;
import static dev.afterfall.Construction.Plan.SHELTER_V1;
import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.SettlementRoster.Role;
import dev.afterfall.SettlementRoster.Survivor;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

class CampContinuityTest {
    private static final UUID BUILDER = id(501);
    private static final UUID GUARD = id(502);
    private static final UUID CIVILIAN = id(503);
    private static final List<UUID> MEMBERS = List.of(BUILDER, GUARD, CIVILIAN);

    private static SettlementData inTransit(Role role) {
        var data = new SettlementData();
        assertTrue(data.foundIndependent(BUILDER, 0, 0, 0));
        var site = data.memberHome(BUILDER);
        var growth = new CampGrowth(Map.of(SHELTER_V1, 1), 1, 0, Optional.empty());
        // No food source, farms or neighbors. Eight meals must cover all three people.
        data.camps.put(site, new CampStock(8, 3, 0, 1, false, 0, 24000, 0, Map.of(), false, Optional.of(growth)));
        assertTrue(data.joinCamp(site, GUARD, 0, role));
        assertTrue(data.joinCamp(site, CIVILIAN, 0));
        assertTrue(data.expand(site, new Construction.Order(id(504), BARRICADE_V1, 8, 64, 0), 64, 0));
        site = data.memberHome(BUILDER);
        var depot = data.depot(site);
        assertTrue(data.update(site, depot, depot.pickup(SettlementData.required(site))));
        assertTrue(data.depot(site).carrying());
        for (var member : MEMBERS) data.presence(member, true);
        return data;
    }

    private static SettlementData reopen(SettlementData before, int cachedCount) {
        var site = before.memberHome(BUILDER);
        var tag = before.save(new CompoundTag(), null);
        var growth = tag.getCompound("CampStores").getCompound(site.id().toString()).getCompound("Growth");
        assertEquals(3, growth.getInt("Population"));
        growth.putInt("Population", cachedCount);
        var after = SettlementData.load(tag, null);
        assertEquals(MEMBERS, after.survivors().stream().map(Survivor::id).toList());
        assertEquals(before.survivors(), after.survivors());
        assertEquals(before.camps.get(site), after.camps.get(site));
        assertEquals(before.depot(site), after.depot(site));
        for (var member : MEMBERS) {
            assertEquals(site, after.memberHome(member));
            assertEquals(before.ration(member), after.ration(member));
        }
        return after;
    }

    @Test
    void patrolAndCivilianNeverAdvanceTheBuildersTripOrDuplicateResidents() {
        for (var role : new Role[]{Role.POLICE, Role.MILITARY}) {
            var data = reopen(inTransit(role), 1);
            for (int tick = 200; tick <= 1000; tick += 200) {
                var site = data.memberHome(BUILDER);
                var trip = data.depot(site);
                for (var observer : List.of(GUARD, CIVILIAN)) {
                    assertTrue(data.simulate(observer, tick, false, false, true, true, null));
                    assertSame(trip, data.depot(site));
                }
                assertTrue(data.simulate(BUILDER, tick, false, false, true, true, null));
                assertEquals(Math.min(3, tick / 200), data.depot(site).prepared());
                assertEquals(0, Construction.completed(site));
                data = reopen(data, tick == 400 ? 7 : 3);
                for (var member : MEMBERS) assertFalse(data.simulate(member, tick, false, false, true, true, null));
            }
            var stock = data.camps.get(data.memberHome(BUILDER));
            assertEquals(2, stock.food());
            assertEquals(0, stock.stone());
            for (var member : MEMBERS) {
                assertEquals(1, data.ration(member).bread());
                data.presence(member, false);
                assertFalse(data.simulate(member, 1200, false, false, true, true, null));
            }
            assertEquals(SquadOrder.Mode.PATROL, SquadOrder.duty(SquadOrder.Mode.PATROL, data.canWorkAway(GUARD)));
            for (int placed = 0; placed < 3; placed++) {
                var site = data.memberHome(BUILDER);
                var trip = data.depot(site);
                assertEquals(placed, Construction.completed(site));
                assertEquals(3 - placed, trip.stone());
                assertEquals(3 - placed, trip.prepared());
                assertTrue(data.deliver(site, trip, () -> true));
                assertFalse(data.deliver(site, trip, () -> fail("replayed placement")));
                data = reopen(data, 3);
            }
            var finished = data.memberHome(GUARD);
            assertTrue(finished.queue().isEmpty());
            assertTrue(data.deliverySites().isEmpty());
            assertEquals(stock.finish(), data.camps.get(finished));
        }
    }

    @Test
    void recountCannotHideDuplicateGuardOrReassignCargoToGuard() {
        var data = inTransit(Role.POLICE);
        var site = data.memberHome(GUARD);
        var original = data.save(new CompoundTag(), null);
        var duplicate = original.copy();
        var people = duplicate.getList("Survivors", Tag.TAG_COMPOUND);
        people.add(people.getCompound(1).copy());
        var stolen = original.copy();
        stolen.getCompound("Depots").getCompound(site.id().toString()).putString("Worker", GUARD.toString());
        for (var broken : List.of(duplicate, stolen)) {
            var blocked = SettlementData.load(broken, null);
            assertThrows(IllegalStateException.class, () -> blocked.save(new CompoundTag(), null));
        }
        assertTrue(reopen(data, 3).depot(site).carrying());
    }
}
