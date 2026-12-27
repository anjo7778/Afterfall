package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;
import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SettlementDataTest {
    private static SettlementData populated() {
        var data = new SettlementData();
        for (int n = 1; n <= 2; n++) {
            var site = SettlementRosterTest.site(n, n == 1 ? Owner.PLAYER : Owner.FACTION);
            assertTrue(data.found(site.id(), site.kind(), site.owner(), site.x(), site.z(), site.project()));
            assertTrue(data.advance(site.id(), id(n + 20), n * 4));
            assertTrue(data.register(id(n + 30), n == 1 ? Role.CIVILIAN : Role.MILITARY,
                    new Skills(3, n, 5), new Needs(0, 100, n), Personality.PRACTICAL));
            assertTrue(data.recruit(id(n + 30), site.id()));
        }
        assertTrue(data.register(id(33), Role.POLICE, Role.POLICE.initial, new Needs(1, 2, 3), Personality.BOLD));
        assertTrue(data.isDirty());
        return data;
    }

    @Test
    void reopenAndResumeBothProjects(@TempDir Path dir) throws IOException {
        var path = dir.resolve(SettlementData.FILE_NAME + ".dat");
        var data = populated();
        var expectedPeople = data.survivors();
        var expectedSites = data.settlements();
        NbtIo.writeCompressed(data.save(new CompoundTag(), null), path);
        var reopened = SettlementData.load(NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap()), null);
        assertEquals(expectedPeople, reopened.survivors());
        assertEquals(expectedSites, reopened.settlements());
        assertFalse(reopened.recruit(id(31), id(2)));
        assertFalse(reopened.register(id(32), Role.POLICE, Role.POLICE.initial, new Needs(1, 2, 3), Personality.BOLD));
        assertFalse(reopened.advance(id(2), id(22), 8));
        assertFalse(reopened.isDirty());
        assertTrue(reopened.advance(id(1), id(21), 5));
        assertTrue(reopened.advance(id(2), id(22), 9));
        assertTrue(reopened.recruit(id(33), id(1)));
        var again = SettlementData.load(reopened.save(new CompoundTag(), null), null);
        assertEquals(5, again.settlements().getFirst().project().orElseThrow().completed());
        assertEquals(9, again.settlements().getLast().project().orElseThrow().completed());
        assertEquals(Optional.of(id(1)), again.survivors().getLast().settlement());
    }

    @Test
    void refuseConflictingOrUnsupportedFiles() {
        var tag = populated().save(new CompoundTag(), null);
        var people = tag.getList("Survivors", Tag.TAG_COMPOUND);
        var duplicate = people.getCompound(0).copy();
        duplicate.putString("Settlement", id(2).toString());
        people.add(duplicate);
        assertBlocked(tag);
        people.removeLast();
        people.getCompound(0).putString("Settlement", id(999).toString());
        assertBlocked(tag);
        var future = populated().save(new CompoundTag(), null);
        future.putInt("Version", SaveVersion.CURRENT + 1);
        assertBlocked(future);
    }

    @Test
    void restartDuringEveryTripAndCancelDuringDelivery() {
        var data = new SettlementData();
        assertTrue(data.found(id(1), Owner.PLAYER, id(2), 0, 0, Optional.empty()));
        assertTrue(data.register(id(3), Role.CIVILIAN, new Skills(5, 0, 0), new Needs(0, 0, 0), Personality.BOLD));
        assertTrue(data.recruit(id(3), id(1)));
        var wall = new Construction.Order(id(4), Construction.Plan.BARRICADE_V1, 0, 0, 0);
        var roof = new Construction.Order(id(5), Construction.Plan.SHELTER_V1, 5, 0, 0);
        assertTrue(data.enqueue(data.settlement(id(1)), wall));
        assertTrue(data.enqueue(data.settlement(id(1)), roof));
        var stock = new Depot(0, 0, 0, 3, 8, 9, Optional.of(id(3)), false);
        assertFalse(data.update(data.settlement(id(1)), null, stock.assign(Optional.of(id(99)))));
        assertTrue(data.update(data.settlement(id(1)), null, stock));
        for (int i = 0; i < 20; i++) {
            var before = data.settlement(id(1));
            var material = SettlementData.required(before);
            var depot = data.depot(before);
            assertEquals(20 - i, depot.stone() + depot.logs() + depot.planks());
            assertTrue(data.update(before, depot, depot.pickup(material)));
            var restored = SettlementData.load(data.save(new CompoundTag(), null), null);
            var site = restored.settlement(id(1));
            var trip = restored.depot(site);
            assertEquals(depot.pickup(material), trip);
            assertFalse(restored.work(site, material, () -> fail("manual override")));
            assertFalse(restored.deliver(site, trip, () -> false));
            assertSame(trip, restored.depot(site));
            assertTrue(restored.deliver(site, trip, () -> {
                assertFalse(restored.cancel(site, 0));
                assertFalse(restored.update(site, trip, trip.assign(Optional.empty())));
                assertFalse(restored.deliver(site, trip, () -> fail("re-entry")));
                return true;
            }));
            assertFalse(restored.deliver(site, trip, () -> fail("stale trip")));
            assertTrue(data.cancel(before, 0));
            assertEquals(depot.assign(Optional.empty()), data.depot(before));
            data = restored;
        }
        assertTrue(data.settlement(id(1)).queue().isEmpty());
        assertTrue(data.deliverySites().isEmpty());
    }

    @Test
    void twoOwnersShareDepotCoordinatesButNeverCargoOrWorkers() {
        var data = new SettlementData();
        var stone = Construction.Material.COBBLESTONE;
        for (int n = 1; n <= 2; n++) {
            assertTrue(data.found(id(n), Owner.PLAYER, id(n + 10), 0, 0, Optional.empty()));
            assertTrue(data.register(id(n + 20), Role.CIVILIAN, new Skills(3, 0, 0),
                    new Needs(1, 2, 3), Personality.BOLD));
            assertTrue(data.recruit(id(n + 20), id(n)));
            var site = data.settlement(id(n));
            var job = new Construction.Order(id(n + 30), Construction.Plan.BARRICADE_V1, n * 3, 0, 0);
            if (n == 2) {
                assertFalse(data.enqueue(site, new Construction.Order(job.id(), job.plan(), 5, 0, 0)));
                assertSame(site, data.settlement(id(n)));
            }
            assertTrue(data.enqueue(site, job));
            site = data.settlement(id(n));
            var trip = new Depot(0, 0, 0, 3, 0, 0, Optional.of(id(n + 20)), true);
            if (n == 2) assertFalse(data.update(site, null, data.depot(data.settlement(id(1)))));
            assertTrue(data.update(site, null, trip));
        }
        var reopened = SettlementData.load(data.save(new CompoundTag(), null), null);
        var first = reopened.settlement(id(1));
        var second = reopened.settlement(id(2));
        var cargo = reopened.depot(first);
        var other = reopened.depot(second);
        assertFalse(reopened.deliver(first, other, () -> fail("wrong cargo")));
        assertFalse(reopened.update(second, other, cargo));
        assertTrue(reopened.deliver(first, cargo, () -> true));
        assertSame(other, reopened.depot(second));
        assertTrue(reopened.cancel(second, 0));
        assertEquals(other.assign(Optional.empty()), reopened.depot(second));
        assertEquals(cargo.delivered(stone), reopened.depot(first));
        assertEquals(1, Construction.completed(reopened.settlement(id(1))));
    }

    @Test
    void independentCampKeepsItsLeaderAndAccountsOnlyForKnownAbsences() {
        var data = new SettlementData();
        assertTrue(data.sponsor(id(71), 0, 0, 10));
        assertFalse(data.sponsor(id(71), 64, 64, 10));
        assertFalse(data.sponsor(id(72), 31, 0, 10));
        var site = data.settlements().getFirst();
        assertEquals(Owner.FACTION, site.kind());
        assertEquals(id(71), site.owner());
        assertTrue(data.found(id(73), Owner.PLAYER, id(74), 64, 64, Optional.empty()));
        assertFalse(data.recruit(id(71), id(73)));
        assertTrue(data.register(id(72), Role.CIVILIAN, Role.CIVILIAN.initial, new Needs(16, 25, 37), Personality.BOLD));
        assertTrue(data.recruit(id(72), id(73)));
        assertFalse(data.supply(id(75), id(72), 10));
        assertTrue(data.supply(id(74), id(72), 10));
        assertFalse(data.simulate(id(71), 210, false, false));
        data.presence(id(71), true);
        assertTrue(data.simulate(id(71), 210, false, false));
        assertTrue(data.simulate(id(72), 210, true, true));
        var tag = data.save(new CompoundTag(), null);
        var reopened = SettlementData.load(tag, null);
        assertEquals(data.survivors(), reopened.survivors());
        assertEquals(new Needs(0, 25, 37), reopened.survivors().getLast().needs());
        assertEquals(0, reopened.ration(id(72)).bread());
        assertFalse(reopened.simulate(id(71), 210, true, true));
        for (int i = 2; i <= 5; i++) assertTrue(reopened.simulate(id(71), i * 200 + 10, false, false));
        assertEquals(0, reopened.ration(id(71)).bread());
        assertEquals(0, reopened.survivors().getFirst().needs().hunger());
        reopened.presence(id(71), false);
        assertFalse(reopened.simulate(id(71), 1210, false, false));
        assertTrue(reopened.simulate(id(71), 1210, true, true));
        assertEquals(4, reopened.survivors().getFirst().needs().hunger());
        var stock = tag.getCompound("Rations");
        stock.put(id(99).toString(), stock.getCompound(id(71).toString()).copy());
        assertBlocked(tag);
    }

    @Test
    void stagedWallSurvivesRestartBlockageAndReclaimWithoutDuplicateWork() {
        var data = new SettlementData();
        assertTrue(data.sponsor(id(81), 0, 0, 0));
        var site = data.settlements().getFirst();
        var order = new Construction.Order(id(82), Construction.Plan.BARRICADE_V1, 0, 0, 3);
        var stock = new Depot(0, 0, 0, 3, 0, 0, Optional.of(id(81)), false, 0, Optional.of(id(83)));
        assertTrue(data.fundWall(site, order, stock));
        assertFalse(data.fundWall(site, order, stock));
        data.presence(id(81), true);
        var active = data.settlement(site.id());
        assertTrue(data.simulate(id(81), 200, false, false, false));
        assertSame(stock, data.depot(active));
        for (int i = 2; i <= 4; i++) {
            assertTrue(data.simulate(id(81), i * 200, false, false, true));
            assertEquals(i - 1, data.depot(active).prepared());
            assertEquals(3, data.depot(active).stone());
        }
        var tag = data.save(new CompoundTag(), null);
        var loaded = SettlementData.load(tag, null);
        var current = loaded.settlement(site.id());
        var cargo = loaded.depot(current);
        assertEquals(data.depot(active), cargo);
        assertFalse(loaded.simulate(id(81), 800, false, false, true));
        assertFalse(loaded.deliver(current, cargo, () -> false));
        assertSame(cargo, loaded.depot(current));
        assertFalse(loaded.reclaim(current, id(84), cargo));
        assertTrue(loaded.deliver(current, cargo, () -> {
            assertFalse(loaded.reclaim(current, id(83), cargo));
            return true;
        }));
        assertFalse(loaded.deliver(current, cargo, () -> fail("duplicate")));
        var changed = loaded.settlement(site.id());
        var left = loaded.depot(changed);
        assertEquals(2, left.prepared());
        assertEquals(2, left.stone());
        assertFalse(loaded.reclaim(changed, id(83), cargo));
        assertTrue(loaded.reclaim(changed, id(83), left));
        assertFalse(loaded.reclaim(changed, id(83), left));
        assertTrue(loaded.deliverySites().isEmpty());
        assertTrue(loaded.settlement(site.id()).queue().isEmpty());
        tag.getCompound("Depots").getCompound(site.id().toString()).putInt("Prepared", 4);
        assertBlocked(tag);
    }

    @Test
    void sponsoredWallFinishesOnceAcrossMidTripSaves(@TempDir Path dir) throws IOException {
        var founder = id(101);
        var payer = id(102);
        var rival = id(103);
        var order = new Construction.Order(id(104), Construction.Plan.BARRICADE_V1, 0, -60, -1);
        var data = new SettlementData();
        assertTrue(data.sponsor(founder, 0, 0, 0));
        var home = data.civilianHome(founder);
        var citizens = data.survivors();
        var stock = new Depot(1, -60, 2, 3, 0, 0, Optional.of(founder), false, 0, Optional.of(payer));
        assertTrue(data.fundWall(home, order, stock));

        for (int placed = 0; placed < 3; placed++) {
            var oldSite = data.settlement(home.id());
            var before = data.depot(oldSite);
            assertEquals(order.at(placed), oldSite.project().orElseThrow());
            assertFalse(before.ready());
            var trip = before.pickup(Construction.Material.COBBLESTONE);
            assertTrue(data.update(oldSite, before, trip));
            assertEquals(3 - placed, trip.stone());
            assertTrue(trip.carrying());
            assertEquals(Optional.of(payer), trip.sponsor());
            assertEquals(Optional.of(founder), trip.worker());

            var path = dir.resolve("trip-" + placed + ".dat");
            NbtIo.writeCompressed(data.save(new CompoundTag(), null), path);
            var loaded = SettlementData.load(NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap()), null);
            var current = loaded.civilianHome(founder);
            assertEquals(citizens, loaded.survivors());
            assertEquals(oldSite, current);
            var cargo = loaded.depot(current);
            assertEquals(trip, cargo);

            // Equal values from the previous server must not authorize a second placement or refund.
            assertFalse(loaded.reclaim(current, rival, cargo));
            assertFalse(loaded.reclaim(oldSite, payer, cargo));
            assertFalse(loaded.reclaim(current, payer, trip));
            assertFalse(loaded.deliver(oldSite, cargo, () -> fail("stale order")));
            assertFalse(loaded.deliver(current, trip, () -> fail("stale cargo")));
            assertFalse(loaded.deliver(current, cargo, () -> false));
            assertSame(cargo, loaded.depot(current));
            assertFalse(loaded.isDirty());

            assertTrue(loaded.deliver(current, cargo, () -> {
                assertFalse(loaded.reclaim(current, payer, cargo));
                return true;
            }));
            assertFalse(loaded.deliver(current, cargo, () -> fail("replayed placement")));
            assertFalse(loaded.reclaim(current, payer, cargo));
            data = loaded;
        }

        var finalSave = data.save(new CompoundTag(), null);
        assertFalse(finalSave.contains("Depots"));
        var finished = SettlementData.load(finalSave, null);
        assertEquals(citizens, finished.survivors());
        assertEquals(home, finished.civilianHome(founder));
        assertTrue(finished.deliverySites().isEmpty());
        assertFalse(finished.reclaim(finished.civilianHome(founder), payer, null));
    }

    @Test
    void distantCampRetainsOneFounderAndItsPartlyBuiltWallOnReturn() {
        var data = new SettlementData();
        var founder = id(111);
        var payer = id(112);
        assertTrue(data.sponsor(founder, 0, 0, 0));
        var home = data.civilianHome(founder);
        var wall = new Construction.Order(id(113), Construction.Plan.BARRICADE_V1, 0, 0, 3);
        var stock = new Depot(0, 0, 0, 3, 0, 0, Optional.of(founder), false, 0, Optional.of(payer));
        assertTrue(data.fundWall(home, wall, stock));
        var start = data.civilianHome(founder);
        var stone = Construction.Material.COBBLESTONE;
        assertTrue(data.update(start, stock, stock.pickup(stone)));
        assertTrue(data.deliver(start, data.depot(start), () -> true));

        // Unload with the second block in transit. The distant tick reserves that same block.
        var partial = data.civilianHome(founder);
        var remaining = data.depot(partial);
        assertTrue(data.update(partial, remaining, remaining.pickup(stone)));
        data.presence(founder, true);
        assertTrue(data.simulate(founder, 200, false, false, true));
        var saved = data.save(new CompoundTag(), null);

        var duplicate = saved.copy();
        var citizens = duplicate.getList("Survivors", Tag.TAG_COMPOUND);
        citizens.add(citizens.getCompound(0).copy());
        assertBlocked(duplicate);
        var rollback = saved.copy();
        rollback.getList("Settlements", Tag.TAG_COMPOUND).getCompound(0).getCompound("Project").putInt("Completed", 0);
        assertBlocked(rollback);

        var loaded = SettlementData.load(saved, null);
        loaded.presence(founder, false);
        assertFalse(loaded.simulate(founder, 400, false, false, true));
        assertEquals(data.survivors(), loaded.survivors());
        var current = loaded.civilianHome(founder);
        assertEquals(partial, current);
        assertEquals(wall.at(1), current.project().orElseThrow());
        var prepared = loaded.depot(current);
        assertEquals(new Depot(0, 0, 0, 2, 0, 0, Optional.of(founder), false, 1, Optional.of(payer)), prepared);
        assertTrue(loaded.deliver(current, prepared, () -> true));
        assertFalse(loaded.deliver(current, prepared, () -> fail("replayed reservation")));
        var resumed = loaded.civilianHome(founder);
        assertEquals(wall.at(2), resumed.project().orElseThrow());
        assertEquals(1, loaded.depot(resumed).stone());
        assertFalse(loaded.depot(resumed).ready());
    }

    @Test
    void partiallyLoadedCampPreparesOncePerSafeIntervalAndKeepsWorkAcrossSaves() {
        var data = new SettlementData();
        var founder = id(121);
        var payer = id(122);
        assertTrue(data.sponsor(founder, 0, 0, 0));
        var site = data.civilianHome(founder);
        var order = new Construction.Order(id(123), Construction.Plan.BARRICADE_V1, 0, 0, 3);
        var stock = new Depot(0, 0, 0, 3, 0, 0, Optional.of(founder), false, 0, Optional.of(payer));
        assertTrue(data.fundWall(site, order, stock));

        // The founder remains loaded at the simulation edge. Danger pauses work.
        assertTrue(data.simulate(founder, 200, true, false, true));
        assertEquals(stock, data.depot(site));
        assertTrue(data.simulate(founder, 400, true, true, true));
        assertEquals(1, data.depot(site).prepared());
        assertFalse(data.ration(founder).unloaded());

        var restored = SettlementData.load(data.save(new CompoundTag(), null), null);
        var active = restored.civilianHome(founder);
        assertFalse(restored.simulate(founder, 400, true, true, true));
        assertFalse(restored.simulate(founder, 599, true, true, true));
        assertEquals(1, restored.depot(active).prepared());
        assertTrue(restored.simulate(founder, 600, true, true, false));
        assertEquals(1, restored.depot(active).prepared());

        restored.presence(founder, true);
        assertTrue(restored.simulate(founder, 800, false, false, true));
        assertEquals(2, restored.depot(active).prepared());
        var returned = SettlementData.load(restored.save(new CompoundTag(), null), null);
        returned.presence(founder, false);
        var home = returned.civilianHome(founder);
        var ready = returned.depot(home);
        assertEquals(2, ready.prepared());
        assertEquals(3, ready.stone());
        assertFalse(returned.deliver(home, ready, () -> false));
        assertSame(ready, returned.depot(home));
        assertTrue(returned.deliver(home, ready, () -> true));
        var next = returned.civilianHome(founder);
        assertEquals(order.at(1), next.project().orElseThrow());
        assertEquals(new Depot(0, 0, 0, 2, 0, 0, Optional.of(founder), false, 1, Optional.of(payer)),
                returned.depot(next));
        assertEquals(returned.survivors(), restored.survivors());
    }

    @Test
    void distantWorkWaitsForMealAndNeverRestagesAPlacedCell() {
        var data = new SettlementData();
        assertTrue(data.found(id(91), Owner.PLAYER, id(92), 0, 0, Optional.empty()));
        assertTrue(data.register(id(93), Role.CIVILIAN, Role.CIVILIAN.initial, new Needs(32, 2, 3), Personality.BOLD));
        assertTrue(data.recruit(id(93), id(91)));
        assertTrue(data.supply(id(92), id(93), 0));
        var plan = new Construction.Order(id(94), Construction.Plan.BARRICADE_V1, 3, 0, 0);
        assertTrue(data.enqueue(data.settlement(id(91)), plan));
        var site = data.settlement(id(91));
        var stock = new Depot(0, 0, 0, 3, 0, 0, Optional.of(id(93)), true);
        assertTrue(data.update(site, null, stock));
        data.presence(id(93), true);
        assertTrue(data.simulate(id(93), 200, false, false, true));
        var trip = data.depot(site);
        assertEquals(1, trip.prepared());
        assertFalse(trip.carrying());
        assertTrue(data.deliver(site, trip, () -> true));
        site = data.settlement(id(91));
        assertTrue(data.simulate(id(93), 400, false, false, true));
        assertEquals(0, data.depot(site).prepared());
        assertTrue(data.supply(id(92), id(93), 400));
        data.presence(id(93), true);
        for (int t = 600; t <= 1000; t += 200) assertTrue(data.simulate(id(93), t, false, false, true));
        assertEquals(2, data.depot(site).prepared());
        assertEquals(2, data.depot(site).stone());
        assertEquals(1, Construction.completed(site));
        assertTrue(data.cancel(site, 0));
        assertEquals(new Depot(0, 0, 0, 2, 0, 0, Optional.empty(), false), data.depot(site));
    }

    private static void assertBlocked(CompoundTag tag) {
        var blocked = SettlementData.load(tag, null);
        assertTrue(blocked.survivors().isEmpty());
        assertFalse(blocked.found(id(1), Owner.PLAYER, id(11), 0, 0, Optional.empty()));
        assertFalse(blocked.isDirty());
        assertThrows(IllegalStateException.class, () -> blocked.save(new CompoundTag(), null));
    }
}
