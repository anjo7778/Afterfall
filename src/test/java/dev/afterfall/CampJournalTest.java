package dev.afterfall;

import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.CampHistory.Site;
import dev.afterfall.CampLayout.Square;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CampJournalTest {
    private static final long SEED = 42;
    private static final Site SITE = new Site(0, 0);

    private static CampJournal town() {
        var past = CampHistory.at(SEED, SITE, 100, 0);
        int x = SITE.x(SEED);
        int z = SITE.z(SEED);
        int cx = x >> 4;
        int cz = z >> 4;
        var terrain = List.of(new Square(cx, cz), new Square(cx + 1, cz), new Square(cx - 1, cz),
                new Square(cx, cz + 1), new Square(cx, cz - 1));
        var lots = CampLayout.arrange(past.buildings(), terrain, (px, pz) -> 64).orElseThrow();
        var center = new BlockPos(x, 64, z);
        return new CampJournal(SEED, SITE, past,
                List.of(center, center.north(2), center.east(2), center.west(2)), lots);
    }

    @Test
    void immutableReceiptPinsAllLotsAndResidentsBeforeWorldChanges(@TempDir Path dir) throws IOException {
        var journal = town();
        var file = dir.resolve("arrivals/site.nbt");
        journal.begin(file);
        assertThrows(IOException.class, () -> journal.begin(file));
        assertThrows(IOException.class, () -> CampJournal.read(file, SEED, SITE.neighbor()));
        assertThrows(IOException.class, () -> CampJournal.read(file, SEED + 1, SITE));
        var saved = CampJournal.read(file, SEED, SITE);
        assertEquals(journal, saved);
        assertEquals(389, saved.lots().stream().mapToInt(lot -> lot.plan().cells.size()).sum());
        assertThrows(IllegalArgumentException.class, () -> new CampJournal(SEED, SITE, saved.past(),
                saved.streets(), saved.lots().subList(1, saved.lots().size())));
        var bytes = Files.readAllBytes(file);
        Files.write(file, java.util.Arrays.copyOf(bytes, bytes.length / 2));
        assertThrows(IOException.class, () -> CampJournal.read(file, SEED, SITE));
        assertThrows(IOException.class, () -> journal.begin(file));
    }

    @Test
    void repeatedRestartUsesSavedBalancesAndDoesNotReplaceLaterWork(@TempDir Path dir) throws IOException {
        var file = dir.resolve("town.nbt");
        town().begin(file);
        var data = new SettlementData();
        var receipt = CampJournal.read(file, SEED, SITE);
        assertTrue(receipt.reconcile(data, 2400000));
        var founder = SITE.identity(SEED, 1);
        var site = data.memberHome(founder);
        assertEquals(receipt.past().stock().observe(4, null, 2400000), data.camps.get(site));
        var spent = data.camps.get(site).feed();
        data.camps.put(site, spent);
        for (long now : new long[]{2400000, 0, 4800000}) {
            data = SettlementData.load(data.save(new CompoundTag(), null).copy(), null);
            var again = CampJournal.read(file, SEED, SITE);
            assertTrue(again.reconcile(data, now));
            assertEquals(100, data.origins.firstDay(SEED, SITE));
            assertEquals(1, data.settlements().size());
            assertEquals(4, data.survivors().size());
            for (int i = 1; i <= 4; i++) assertEquals(site, data.memberHome(SITE.identity(SEED, i)));
            assertEquals(spent, data.camps.get(site));
            assertTrue(data.camps.workshop.kits(site).isEmpty());
            assertTrue(data.deliverySites().isEmpty());
        }
    }

    @Test
    void unloadedWorkRemainsPaidAndAdvancesOncePerElapsedInterval(@TempDir Path dir) throws IOException {
        var stock = new CampStock(8, 3, 0, 0, false, 0, Long.MAX_VALUE, 0);
        var past = new CampHistory.Past(1, 0, 1, CampHistory.Condition.NEW, stock, List.of());
        var center = new BlockPos(SITE.x(SEED), 64, SITE.z(SEED));
        var journal = new CampJournal(SEED, SITE, past, List.of(center), List.of());
        var file = dir.resolve("unloaded.nbt");
        journal.begin(file);
        var data = new SettlementData();
        assertTrue(journal.reconcile(data, 0));
        var founder = SITE.identity(SEED, 1);
        data.presence(founder, true);
        assertTrue(data.simulate(founder, 200, false, false, true, true, null));
        var home = data.memberHome(founder);
        var first = data.camps.workshop.first(home);
        assertEquals(Construction.Plan.BARRICADE_V1, first.plan());
        assertEquals(1, first.prepared());
        assertEquals(0, data.camps.get(home).stone());
        var spent = data.camps.get(home);
        var ration = data.ration(founder);
        for (long now : new long[]{200, 0, 399}) {
            data = SettlementData.load(data.save(new CompoundTag(), null).copy(), null);
            assertTrue(CampJournal.read(file, SEED, SITE).reconcile(data, now));
            assertFalse(data.simulate(founder, now, false, false, true, true, null));
            assertEquals(List.of(first), data.camps.workshop.kits(home));
            assertEquals(spent, data.camps.get(home));
            assertEquals(ration, data.ration(founder));
        }
        assertTrue(data.simulate(founder, 400, false, false, true, true, null));
        assertFalse(data.simulate(founder, 400, false, false, true, true, null));
        var second = data.camps.workshop.first(home);
        assertEquals(first.id(), second.id());
        assertEquals(2, second.prepared());
        assertEquals(0, data.camps.get(home).stone());
        assertEquals(1, data.survivors().size());
    }

    @Test
    void matchingBlocksAreReusedAndForeignEditsStopTheLot() {
        assertEquals(CampJournal.Step.REUSE, CampJournal.step(true, false));
        assertEquals(CampJournal.Step.PLACE, CampJournal.step(false, true));
        assertEquals(CampJournal.Step.WAIT, CampJournal.step(false, false));
    }

    @Test
    void abandonedSiteRestartsWithoutResidentsOrSupplies(@TempDir Path dir) throws IOException {
        var site = new Site(2, 0);
        var past = CampHistory.at(SEED, site, 100, 0);
        var pos = new BlockPos(site.x(SEED), 64, site.z(SEED));
        var ruins = new CampJournal(SEED, site, past, List.of(pos), List.of());
        var file = dir.resolve("ruins.nbt");
        ruins.begin(file);
        var data = new SettlementData();
        assertTrue(CampJournal.read(file, SEED, site).reconcile(data, 0));
        assertTrue(ruins.reconcile(data, 200));
        assertTrue(data.survivors().isEmpty());
        assertTrue(data.settlements().isEmpty());
        assertEquals(100, data.origins.firstDay(SEED, site));
    }
}
