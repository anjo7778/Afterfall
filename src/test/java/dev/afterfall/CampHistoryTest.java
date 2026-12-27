package dev.afterfall;

import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.CampHistory.Condition;
import dev.afterfall.CampHistory.Site;
import dev.afterfall.CampStock.Good;
import dev.afterfall.SettlementRoster.Survivor;
import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CampHistoryTest {
    private static final long SEED = 42;
    private static final long NOW = 99 * 24000L;
    private static final Site TOWN = new Site(0, 0);

    @Test
    void calendarAndNeighborTimelineDoNotDependOnExplorationOrder() {
        assertEquals(100, OutbreakCalendar.day(NOW));
        var fresh = CampHistory.at(SEED, TOWN, 1, 0);
        assertEquals(Condition.NEW, fresh.condition());
        assertTrue(fresh.buildings().isEmpty());
        var town = CampHistory.at(SEED, TOWN, 100, 0);
        assertEquals(Condition.THRIVING, town.condition());
        assertTrue(town.residents() > 1);
        assertTrue(town.buildings().size() > 4);
        assertEquals(Condition.STRUGGLING, CampHistory.at(SEED, new Site(14, 0), 100, 0).condition());
        var neighbor = CampHistory.at(SEED, TOWN.neighbor(), 100, 0);
        assertEquals(neighbor, CampHistory.at(SEED, TOWN.neighbor(), 100, 100));
        assertEquals(town, CampHistory.at(SEED, TOWN, 100, 100));
        assertTrue(town.stock().trades() > 0);
        assertEquals(town.stock().trades(), neighbor.stock().trades());
        var earlier = CampHistory.at(SEED, TOWN, 25, 0);
        var later = CampHistory.at(SEED, TOWN.neighbor(), 100, 25);
        assertEquals(earlier.stock().trades(), later.stock().trades());
        assertEquals(new Site(-2, -1), new Site(-1, -1).neighbor());
    }

    private static SettlementData reopen(SettlementData data, Path path) throws IOException {
        NbtIo.writeCompressed(data.save(new CompoundTag(), null), path);
        var loaded = SettlementData.load(NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap()), null);
        assertEquals(data.settlements(), loaded.settlements());
        assertEquals(data.survivors(), loaded.survivors());
        for (var person : data.survivors()) assertEquals(data.ration(person.id()), loaded.ration(person.id()));
        for (var site : data.settlements()) {
            assertEquals(data.camps.get(site), loaded.camps.get(site));
            assertEquals(data.camps.workshop.kits(site), loaded.camps.workshop.kits(site));
            assertEquals(data.depot(site), loaded.depot(site));
        }
        return loaded;
    }

    @Test
    void completedHistorySurvivesFirstReloadWithoutNewBills(@TempDir Path dir) throws IOException {
        var past = CampHistory.at(SEED, TOWN, 100, 0);
        var data = new SettlementData();
        var founder = TOWN.identity(SEED, 1);
        int x = TOWN.x(SEED);
        int z = TOWN.z(SEED);
        assertTrue(data.establish(SEED, TOWN, past, x, z, NOW));
        var home = data.memberHome(founder);
        assertEquals(past.residents(), data.survivors().size());
        assertEquals(past.residents(), data.survivors().stream().map(Survivor::id).distinct().count());
        assertTrue(home.queue().isEmpty());
        assertTrue(data.camps.workshop.kits(home).isEmpty());
        assertEquals(past.buildings().size(), data.camps.get(home).built());
        assertEquals(past.stock().growth().counts(), data.camps.get(home).growth().counts());
        for (var good : Good.values()) assertEquals(past.stock().count(good), data.camps.get(home).count(good));
        data = reopen(data, dir.resolve("initial.dat"));
        assertFalse(data.establish(SEED, TOWN, past, x, z, NOW));
        assertEquals(100, data.origins.firstDay(SEED, TOWN));
        assertTrue(data.deliverySites().isEmpty());
        assertTrue(data.camps.workshop.kits(home).isEmpty());
        assertEquals(past.residents(), data.survivors().size());
    }

    @Test
    void rejectMissingHistoricalBuildingBeforeCreatingAnyResidents() {
        var past = CampHistory.at(SEED, TOWN, 100, 0);
        var incomplete = new CampHistory.Past(100, 0, past.residents(), past.condition(), past.stock(),
                past.buildings().subList(1, past.buildings().size()));
        var data = new SettlementData();
        assertFalse(data.establish(SEED, TOWN, incomplete, 80, 80, NOW));
        assertEquals(0, data.origins.firstDay(SEED, TOWN));
        assertTrue(data.survivors().isEmpty());
        assertTrue(data.settlements().isEmpty());
    }

    @Test
    void onlyNewExpansionHasDeliveriesAcrossUnloadAndReload(@TempDir Path dir) throws IOException {
        var stock = new CampStock(8, 3, 11, 0, false, 0, Long.MAX_VALUE, 0).commit().finish();
        var past = new CampHistory.Past(100, 0, 2, Condition.SURVIVING, stock,
                java.util.List.of(Construction.Plan.BARRICADE_V1));
        int x = TOWN.x(SEED);
        int z = TOWN.z(SEED);
        var founder = TOWN.identity(SEED, 1);
        var data = new SettlementData();
        assertTrue(data.establish(SEED, TOWN, past, x, z, NOW));
        var site = data.memberHome(founder);
        var plan = Construction.Plan.SHELTER_V1;
        var balance = data.camps.get(site).pay(plan);
        for (int i = 0; i < plan.cells.size(); i++) {
            data.camps.put(site, data.camps.workshop.prepare(site, data.camps.get(site), NOW));
        }
        assertEquals(balance, data.camps.get(site));
        data = reopen(data, dir.resolve("new-kit.dat"));
        site = data.memberHome(founder);
        var kit = data.camps.workshop.first(site);
        assertEquals(plan, kit.plan());
        assertTrue(kit.complete());
        var before = data.camps.get(site);
        assertTrue(data.expand(site, new Construction.Order(kit.id(), plan, x + 8, 64, z), 64, NOW + 200));
        assertEquals(before.activate(plan), data.camps.get(site));
        for (int i = 0; i < plan.cells.size(); i++) {
            var current = data.memberHome(founder);
            var cargo = data.depot(current);
            if (i == 1) {
                var resident = TOWN.identity(SEED, 2);
                for (var member : data.survivors()) data.presence(member.id(), true);
                assertTrue(data.simulate(resident, NOW + 200, false, false, true, true, null));
                assertSame(cargo, data.depot(current));
                data = reopen(data, dir.resolve("away.dat"));
                assertFalse(data.simulate(resident, NOW + 200, false, false, true, true, null));
                assertFalse(data.establish(SEED, TOWN, past, x, z, NOW + 200));
                current = data.memberHome(founder);
                assertFalse(data.deliver(current, cargo, () -> fail("stale trip")));
                for (var member : data.survivors()) data.presence(member.id(), false);
                cargo = data.depot(current);
            }
            assertEquals(plan.cells.size() - i, cargo.prepared());
            assertFalse(data.deliver(current, cargo, () -> false));
            assertTrue(data.deliver(current, cargo, () -> true));
            assertFalse(data.deliver(current, cargo, () -> fail("duplicate placement")));
        }
        data = reopen(data, dir.resolve("finished.dat"));
        assertEquals(100, data.origins.firstDay(SEED, TOWN));
        assertTrue(data.deliverySites().isEmpty());
        var home = data.memberHome(founder);
        assertTrue(data.camps.workshop.kits(home).isEmpty());
        assertEquals(2, data.camps.get(home).built());
        assertEquals(1, data.camps.get(home).growth().count(Construction.Plan.BARRICADE_V1));
        assertEquals(1, data.camps.get(home).growth().count(plan));
        for (var good : Good.values()) {
            int used = good == Good.FOOD ? data.ration(TOWN.identity(SEED, 2)).bread() : 0;
            assertEquals(balance.count(good), data.camps.get(home).count(good) + used);
        }
    }

    @Test
    void abandonedCampStaysEmptyEvenAfterAClockRewind(@TempDir Path dir) throws IOException {
        var site = new Site(2, 0);
        var past = CampHistory.at(SEED, site, 100, 0);
        assertEquals(Condition.ABANDONED, past.condition());
        assertTrue(past.abandoned() > 1 && past.abandoned() < 100);
        var data = new SettlementData();
        assertTrue(data.establish(SEED, site, past, 400, 0, NOW));
        var loaded = reopen(data, dir.resolve("abandoned.dat"));
        assertFalse(loaded.establish(SEED, site, CampHistory.at(SEED, site, 1, 0), 400, 0, NOW));
        assertEquals(past.abandoned(), loaded.origins.nearby(400, 0, 1).lost());
        assertTrue(loaded.survivors().isEmpty());
        assertTrue(loaded.settlements().isEmpty());
        assertTrue(loaded.deliverySites().isEmpty());
    }
}
