package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;
import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.Construction.Material;
import dev.afterfall.Construction.Plan;
import dev.afterfall.Governor.Mode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GovernorTest {
    private static final Predicate<UUID> HERE = who -> true;
    private SettlementData data;
    private Settlement site;
    private Governor gov;

    @BeforeEach
    void start() {
        data = new SettlementData();
        gov = data.governors;
        assertTrue(data.found(id(1), Owner.PLAYER, id(2), 0, 0, Optional.empty()));
        site = data.settlement(id(1));
        for (int i = 3; i <= 5; i++) {
            assertTrue(data.register(id(i), i == 5 ? Role.MILITARY : Role.CIVILIAN,
                    new Skills(i, 1, 1), new Needs(0, 0, 0), Personality.BOLD));
            assertTrue(data.recruit(id(i), site.id()));
            data.enroll(id(i), 0);
        }
    }

    private void add(int key, Plan plan) {
        assertTrue(data.enqueue(site, new Construction.Order(id(key), plan, key, 64, 0)));
        site = data.settlement(id(1));
    }

    private void supply(Material type, int count) {
        var depot = data.depot(site);
        var empty = new Depot(0, 64, 0, 0, 0, 0, Optional.empty(), false);
        assertTrue(data.update(site, depot, (depot == null ? empty : depot).supply(site, type, count)));
    }

    private void automatic() {
        assertTrue(gov.appoint(site, id(2), id(3), 0));
        assertTrue(gov.setMode(site, id(2), Mode.AUTO));
    }

    private void reload(Path file) throws IOException {
        var tag = data.save(new CompoundTag(), null);
        NbtIo.writeCompressed(tag, file);
        data = SettlementData.load(NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()), null);
        assertEquals(tag, data.save(new CompoundTag(), null));
        gov = data.governors;
        site = data.settlement(id(1));
    }

    private void reserveStone() {
        add(7, Plan.BARRICADE_V1);
        supply(Material.COBBLESTONE, 3);
        automatic();
        assertTrue(gov.setMode(site, id(2), Mode.PAUSED));
        assertTrue(data.warehouse.mark(site, id(2), new net.minecraft.core.BlockPos(0, 64, 8)));
        assertTrue(data.warehouse.reserve(site, id(2), SupplyWarehouse.Good.STONE));
        assertEquals(2, data.depot(site).stone());
    }

    @Test
    void recallVacancySeparatesTripCancellationFromCredit(@TempDir Path dir) throws IOException {
        reserveStone();
        var trip = new SupplyWarehouse.Trip(id(4), SupplyWarehouse.Good.STONE, id(7), true);
        data.warehouse.get(site).trip = trip;
        assertTrue(gov.setMode(site, id(2), Mode.AUTO));
        assertFalse(data.warehouse.recall(site, id(2), 1));
        assertTrue(gov.dismiss(site, id(2)));
        reload(dir.resolve("vacant.dat"));
        assertNull(gov.office(site));
        assertFalse(data.warehouse.recall(site, id(8), 2));
        assertEquals(trip, data.warehouse.get(site).trip);
        assertTrue(data.warehouse.recall(site, id(2), 3));
        reload(dir.resolve("canceled.dat"));
        assertNull(data.warehouse.get(site).trip);
        assertEquals(1, data.warehouse.get(site).count(SupplyWarehouse.Good.STONE));
        assertEquals(2, data.depot(site).stone());
        assertFalse(data.warehouse.reserve(site, id(2), SupplyWarehouse.Good.STONE));
        assertTrue(data.warehouse.recall(site, id(2), 4));
        reload(dir.resolve("returned.dat"));
        assertFalse(data.warehouse.recall(site, id(2), 5));
        assertFalse(data.warehouse.mark(site, id(2), new net.minecraft.core.BlockPos(0, 64, 12)));
        assertTrue(data.warehouse.get(site).empty());
        assertEquals(3, data.depot(site).stone());
        assertTrue(gov.appoint(site, id(2), id(4), 6));
        assertEquals(Mode.ADVISORY, gov.office(site).mode());
    }

    @Test
    void recallVacancyRespectsManualAssignment(@TempDir Path dir) throws IOException {
        reserveStone();
        var depot = data.depot(site);
        assertTrue(data.update(site, depot, depot.assign(Optional.of(id(4)))));
        assertTrue(gov.dismiss(site, id(2)));
        reload(dir.resolve("manual.dat"));
        assertNull(gov.office(site));
        assertFalse(data.warehouse.recall(site, id(2), 1));
        var assigned = data.depot(site);
        assertEquals(Optional.of(id(4)), assigned.worker());
        assertEquals(2, assigned.stone());
        assertEquals(1, data.warehouse.get(site).count(SupplyWarehouse.Good.STONE));
        assertTrue(data.update(site, assigned, assigned.assign(Optional.empty())));
        assertTrue(data.warehouse.recall(site, id(2), 2));
        assertEquals(3, data.depot(site).stone());
        assertTrue(data.warehouse.get(site).empty());
    }

    @Test
    void optInFounderAndReplacement(@TempDir Path dir) throws IOException {
        add(7, Plan.BARRICADE_V1);
        supply(Material.COBBLESTONE, 3);
        reload(dir.resolve("old.dat"));
        assertFalse(data.save(new CompoundTag(), null).contains("Governors"));
        assertFalse(gov.dispatch(site, HERE));
        assertFalse(gov.appoint(site, id(8), id(3), 0));
        assertFalse(gov.appoint(site, id(2), id(5), 0));
        assertFalse(gov.appoint(site, id(2), id(9), 0));
        assertTrue(gov.appoint(site, id(2), id(3), 0));
        assertEquals(Mode.ADVISORY, gov.office(site).mode());
        assertFalse(gov.setMode(site, id(8), Mode.AUTO));
        assertEquals(id(4), gov.review(site, HERE).builder());
        assertFalse(gov.dispatch(site, HERE));
        assertFalse(data.assigned(site));
        assertTrue(gov.setMode(site, id(2), Mode.AUTO));
        assertTrue(gov.dispatch(site, HERE));
        assertTrue(gov.appoint(site, id(2), id(4), 1));
        assertFalse(gov.permitted(site, HERE));
        assertFalse(gov.dismiss(site, id(8)));
        assertTrue(gov.dismiss(site, id(2)));
        assertFalse(data.assigned(site));
        assertEquals(3, data.depot(site).stone());
    }

    @Test
    void cannotBypassFirstOrderOrSpendPartialSupply() {
        add(7, Plan.SHELTER_V1);
        add(14, Plan.BARRICADE_V1);
        automatic();
        supply(Material.COBBLESTONE, 3);
        supply(Material.OAK_LOG, 8);
        supply(Material.OAK_PLANKS, 8);
        assertEquals("supply 1 OAK_PLANKS", gov.review(site, HERE).reason());
        assertFalse(gov.dispatch(site, HERE));
        assertEquals(2, site.queue().size());
        supply(Material.OAK_PLANKS, 1);
        assertTrue(gov.dispatch(site, HERE));
        assertEquals(id(7), gov.office(site).order());
        assertEquals(3, data.depot(site).stone());
        assertEquals(9, data.depot(site).planks());
        assertFalse(Governor.shell(Plan.WORKSHOP_V1));
    }

    @Test
    void unloadedRunningTimeAndTwoOrdersExactlyOnce(@TempDir Path dir) throws IOException {
        add(7, Plan.BARRICADE_V1);
        add(14, Plan.BARRICADE_V1);
        supply(Material.COBBLESTONE, 6);
        automatic();
        for (int i = 0; i < 2; i++) {
            assertTrue(gov.dispatch(site, HERE));
            assertFalse(gov.dispatch(site, HERE));
            for (int j = 1; j <= 3; j++) {
                long now = (3L * i + j) * Ration.INTERVAL;
                for (int person = 3; person <= 4; person++) {
                    if (now == 200) assertTrue(data.supply(id(2), id(person), 0));
                    data.presence(id(person), true);
                    assertTrue(data.simulate(id(person), now, false, false, true));
                    assertFalse(data.simulate(id(person), now, false, false, true));
                }
                reload(dir.resolve("site.dat"));
                assertEquals(j, data.depot(site).prepared());
                assertEquals(6 - 3 * i, data.depot(site).stone());
                assertEquals(3, data.survivors().size());
            }
            for (int j = 1; j <= 3; j++) {
                var trip = data.depot(site);
                assertFalse(data.deliver(site, trip, () -> false));
                assertSame(trip, data.depot(site));
                assertTrue(data.deliver(site, trip, () -> {
                    assertFalse(gov.dismiss(site, id(2)));
                    return true;
                }));
                assertFalse(data.deliver(site, trip, () -> fail("duplicate")));
                reload(dir.resolve("site.dat"));
                int left = 6 - 3 * i - j;
                assertEquals(left, left == 0 ? 0 : data.depot(site).stone());
                assertEquals(j % 3, Construction.completed(site));
            }
            assertFalse(gov.managed(site));
            assertFalse(data.assigned(site));
        }
        assertNull(data.depot(site));
        assertTrue(site.queue().isEmpty());
        assertFalse(gov.dispatch(site, HERE));
    }

    @Test
    void absentOfficerPausedAndDirectTakeover(@TempDir Path dir) throws IOException {
        add(7, Plan.BARRICADE_V1);
        supply(Material.COBBLESTONE, 3);
        automatic();
        assertFalse(gov.dispatch(site, who -> !who.equals(id(3))));
        assertTrue(gov.dispatch(site, HERE));
        assertFalse(gov.permitted(site, who -> !who.equals(id(3))));
        data.presence(id(4), true);
        assertTrue(data.simulate(id(4), 200, false, false, true));
        assertEquals(0, data.depot(site).prepared());
        data.presence(id(3), true);
        assertTrue(data.simulate(id(4), 400, false, false, true));
        assertTrue(gov.setMode(site, id(2), Mode.PAUSED));
        reload(dir.resolve("paused.dat"));
        assertTrue(data.simulate(id(4), 600, false, false, true));
        var trip = data.depot(site);
        assertEquals(1, trip.prepared());
        assertFalse(data.deliver(site, trip, () -> fail("paused")));
        assertTrue(gov.setMode(site, id(2), Mode.AUTO));
        assertTrue(data.update(site, trip, trip.assign(Optional.empty())));
        assertFalse(gov.dispatch(site, HERE));
        var stock = data.depot(site);
        assertTrue(data.update(site, stock, stock.assign(Optional.of(id(3)))));
        assertTrue(gov.setMode(site, id(2), Mode.AUTO));
        assertFalse(gov.dispatch(site, HERE));
        assertFalse(gov.managed(site));
        assertTrue(gov.dismiss(site, id(2)));
        assertEquals(id(3), data.depot(site).worker().orElseThrow());
    }

    @Test
    void modeEvidenceNeedsAnActualReload(@TempDir Path dir) throws IOException {
        automatic();
        String pending = "Mode active. Save unconfirmed. Use Save and Quit before leaving.";
        String restored = "Mode restored from save.";
        assertEquals(pending, gov.modeEvidence(site));
        data.save(new CompoundTag(), null);
        assertEquals(pending, gov.modeEvidence(site));
        reload(dir.resolve("auto.dat"));
        assertEquals(restored, gov.modeEvidence(site));
        assertFalse(gov.setMode(site, id(8), Mode.PAUSED));
        assertEquals(restored, gov.modeEvidence(site));
        assertTrue(gov.setMode(site, id(2), Mode.PAUSED));
        assertEquals(pending, gov.modeEvidence(site));
        reload(dir.resolve("pause.dat"));
        assertEquals(restored, gov.modeEvidence(site));
        assertTrue(gov.setMode(site, id(2), Mode.PAUSED));
        assertEquals(pending, gov.modeEvidence(site));
    }

    @Test
    void modeEvidenceDoesNotTransferToSuccessor(@TempDir Path dir) throws IOException {
        automatic();
        assertTrue(gov.setMode(site, id(2), Mode.PAUSED));
        reload(dir.resolve("before.dat"));
        assertTrue(gov.appoint(site, id(2), id(4), 10));
        assertEquals(Mode.PAUSED, gov.office(site).mode());
        assertTrue(gov.modeEvidence(site).contains("Save unconfirmed"));
        reload(dir.resolve("successor.dat"));
        assertEquals(id(4), gov.office(site).citizen());
        assertEquals("Mode restored from save.", gov.modeEvidence(site));
        assertTrue(gov.dismiss(site, id(2)));
        assertTrue(gov.appoint(site, id(2), id(4), 11));
        assertTrue(gov.setMode(site, id(2), Mode.PAUSED));
        assertTrue(gov.modeEvidence(site).contains("Save unconfirmed"));
    }

    @Test
    void modeEvidenceRejectsFallbackPause() {
        automatic();
        for (String key : new String[]{"future", "", "AUTO"}) {
            var tag = data.save(new CompoundTag(), null);
            var row = tag.getList("Governors", Tag.TAG_COMPOUND).getCompound(0);
            if (key.isEmpty()) row.remove("Mode");
            else row.putString("Mode", key);
            var loaded = SettlementData.load(tag, null);
            var home = loaded.settlement(id(1));
            assertEquals(Mode.PAUSED, loaded.governors.office(home).mode());
            assertTrue(loaded.governors.modeEvidence(home).contains("Save unconfirmed"));
        }
    }

    private void cancelLaterOrder(int index, Path dir) throws IOException {
        add(7, Plan.BARRICADE_V1);
        add(14, Plan.BARRICADE_V1);
        add(21, Plan.BARRICADE_V1);
        supply(Material.COBBLESTONE, 9);
        automatic();
        assertTrue(gov.dispatch(site, HERE));
        for (int i = 3; i <= 4; i++) {
            assertTrue(data.supply(id(2), id(i), 0));
            data.presence(id(i), true);
        }
        for (int t = 1; t <= 5; t++) {
            for (int i = 3; i <= 4; i++) assertTrue(data.simulate(id(i), t * 200L, false, false, true));
        }
        reload(dir.resolve("prepared.dat"));
        assertEquals(2, data.save(new CompoundTag(), null).getList("Governors", Tag.TAG_COMPOUND)
                .getCompound(0).getInt("NextCells"));
        var active = data.depot(site);
        var stale = site;
        assertTrue(data.cancel(site, index));
        assertFalse(data.cancel(stale, index));
        reload(dir.resolve("edited.dat"));
        assertEquals(Mode.PAUSED, gov.office(site).mode());
        assertEquals(id(7), gov.office(site).order());
        assertEquals(active, data.depot(site));
        assertEquals(3, active.prepared());
        assertEquals(9, active.stone());
        assertFalse(data.deliver(site, data.depot(site), () -> fail("paused")));
        assertTrue(gov.setMode(site, id(2), Mode.AUTO));
        for (int i = 1; i <= 3; i++) {
            var trip = data.depot(site);
            assertTrue(data.deliver(site, trip, () -> true));
            site = data.settlement(id(1));
            assertFalse(data.deliver(site, trip, () -> fail("duplicate")));
            assertEquals(9 - i, data.depot(site).stone());
        }
        reload(dir.resolve("advanced.dat"));
        assertEquals(1, site.queue().size());
        assertEquals(id(index == 1 ? 21 : 14), site.queue().getFirst().id());
        assertEquals(index == 1 ? 0 : 2, data.depot(site).prepared());
        assertEquals(index == 2, gov.managed(site));
        assertEquals(6, data.depot(site).stone());
    }

    @Test
    void cancelLaterOrderDoesNotTransferCreditToPromotedThird(@TempDir Path dir) throws IOException {
        cancelLaterOrder(1, dir);
    }

    @Test
    void cancelLaterOrderPreservesUnchangedSecond(@TempDir Path dir) throws IOException {
        cancelLaterOrder(2, dir);
    }

    @Test
    void unknownModeFailsClosedAndCancelStopsNextOrder() {
        add(7, Plan.BARRICADE_V1);
        add(14, Plan.BARRICADE_V1);
        supply(Material.COBBLESTONE, 6);
        automatic();
        assertTrue(gov.dispatch(site, HERE));
        var tag = data.save(new CompoundTag(), null);
        tag.getList("Governors", Tag.TAG_COMPOUND).getCompound(0).putString("Mode", "future");
        var loaded = SettlementData.load(tag, null);
        assertFalse(loaded.governors.permitted(loaded.settlement(id(1)), HERE));
        assertTrue(data.cancel(site, 0));
        site = data.settlement(site.id());
        assertFalse(gov.dispatch(site, HERE));
        assertEquals(Mode.PAUSED, gov.office(site).mode());
        assertEquals(6, data.depot(site).stone());
        assertEquals(id(14), site.queue().getFirst().id());
    }
}
