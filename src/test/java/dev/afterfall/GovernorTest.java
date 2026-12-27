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
