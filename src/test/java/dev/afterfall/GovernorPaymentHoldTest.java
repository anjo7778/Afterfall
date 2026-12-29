package dev.afterfall;

import static dev.afterfall.Construction.Material.OAK_LOG;
import static dev.afterfall.Construction.Material.OAK_PLANKS;
import static dev.afterfall.SettlementRoster.*;
import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.Governor.Mode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class GovernorPaymentHoldTest {
    private static final UUID HOME = id(1), FOUNDER = id(2), OFFICER = id(3), BUILDER = id(4);
    private static final Construction.Order PLOT =
            new Construction.Order(id(5), Construction.Plan.SHELTER_V1, 10, 64, 0);
    private static final Depot FULL = new Depot(7, 64, 0, 0, 8, 9, Optional.empty(), false);
    private static final UUID EAST = id(21), EAST_OWNER = id(22), EAST_OFFICER = id(23), EAST_BUILDER = id(24);
    private static final Construction.Order EAST_PLOT =
            new Construction.Order(id(25), Construction.Plan.SHELTER_V1, 90, 64, 0);

    @TempDir Path dir;
    private final Map<Path, byte[]> eastPayments = new HashMap<>();
    private Path journal;
    private SettlementData data;
    private Settlement home;
    private byte[] proof;

    @BeforeEach
    void createSettlement() throws IOException {
        eastPayments.clear();
        journal = Files.createDirectory(dir.resolve("journal"));
        data = new SettlementData();
        assertTrue(data.found(HOME, Owner.PLAYER, FOUNDER, 0, 0, Optional.empty()));
        home = data.settlement(HOME);
        recruit(HOME, OFFICER, 1);
        recruit(HOME, BUILDER, 6);
        assertTrue(data.update(home, null, FULL));
    }

    private void recruit(UUID site, UUID citizen, int construction) {
        assertTrue(data.register(citizen, Role.CIVILIAN, new Skills(construction, 1, 1),
                new Needs(0, 0, 0), Personality.BOLD));
        assertTrue(data.recruit(citizen, site));
        data.enroll(citizen, 0);
    }

    private void appointPausedGovernor() {
        assertTrue(data.governors.appoint(home, FOUNDER, OFFICER, 0));
        assertTrue(data.governors.setMode(home, FOUNDER, Mode.PAUSED));
    }

    private void prepareDelivery() throws IOException {
        appointPausedGovernor();
        // Supply only the world-dependent plot selection. Never seed a hold or a receipt.
        var tag = data.save(new CompoundTag(), null);
        var row = tag.getList("Governors", Tag.TAG_COMPOUND).getCompound(0);
        row.putUUID("RainOwner", FOUNDER);
        row.putUUID("RainOrder", PLOT.id());
        row.putIntArray("RainPlot", new int[]{PLOT.x(), PLOT.y(), PLOT.z()});
        NbtIo.writeCompressed(tag, dir.resolve("seed.dat"));
        reopen("seed.dat");
        assertFalse(data.disputed(home));
        assertEquals(PLOT, data.governors.rainPlot(home));
        save("before.dat"); // Keep the production serializer's checkpoint behind the journal.
        startDelivery();
    }

    private void save(String name) throws IOException {
        NbtIo.writeCompressed(data.save(new CompoundTag(), null), dir.resolve(name));
    }

    private void reopen(String name) throws IOException {
        var residents = data.survivors();
        var tag = NbtIo.readCompressed(dir.resolve(name), NbtAccounter.unlimitedHeap());
        data = SettlementData.load(tag, null);
        home = data.settlement(HOME);
        assertNotNull(home, name);
        assertEquals(FOUNDER, home.owner());
        assertEquals(residents, data.survivors(), name);
        assertSame(home, data.civilianHome(OFFICER));
        assertSame(home, data.civilianHome(BUILDER));
        assertFalse(data.isDirty(), name);
        // A saved hold must already work before the journal can be consulted again.
        if (tag.contains("RainPaymentHolds")) {
            assertTrue(data.disputed(home), name);
            if (data.settlement(EAST) != null) assertFalse(data.disputed(data.settlement(EAST)), name);
        }
        data.openReceipts(journal);
    }

    private void startDelivery() {
        assertEquals(FULL, data.depot(home));
        assertEquals(PLOT, data.governors.rainPlot(home));
        assertTrue(data.governors.setMode(home, FOUNDER, Mode.AUTO));
        assertTrue(data.enqueue(home, PLOT));
        home = data.settlement(HOME);
        assertNull(data.governors.rainPlot(home));
        assertTrue(data.governors.dispatch(home, who -> true));
        var assigned = data.depot(home);
        assertEquals(Optional.of(BUILDER), assigned.worker());
        assertTrue(data.update(home, assigned, assigned.pickup(OAK_LOG)));
        proof = DeliveryReceipts.proof(home, data.depot(home));
    }

    @Test
    void legacyVacancyKeepsStockWithoutGrantingAuthority() throws IOException {
        roundTripLegacy(null);
        assertFalse(data.governors.setMode(home, FOUNDER, Mode.AUTO));
        assertTrue(data.governors.appoint(home, FOUNDER, BUILDER, 1));
        assertEquals(new Governor.Office(BUILDER, Mode.ADVISORY, null), data.governors.office(home));
        assertNull(data.governors.rainPlot(home));
    }

    @Test
    void legacyPausedOfficeKeepsFounderControlWithoutPermit() throws IOException {
        appointPausedGovernor();
        roundTripLegacy(new Governor.Office(OFFICER, Mode.PAUSED, null));
        assertFalse(data.governors.revokeRain(home, FOUNDER));
        assertTrue(data.enqueue(home, PLOT), "A new explicit order must remain possible");
        assertEquals(List.of(PLOT), data.settlement(HOME).queue());
        assertEquals(FULL, data.depot(data.settlement(HOME)));
    }

    private void roundTripLegacy(Governor.Office expected) throws IOException {
        var original = data.save(new CompoundTag(), null);
        assertEquals(1, original.getInt("Version"));
        assertFalse(original.contains("RainPaymentHolds"));
        assertEquals(expected != null, original.contains("Governors"));
        if (expected != null) {
            var row = original.getList("Governors", Tag.TAG_COMPOUND).getCompound(0);
            for (var key : List.of("RainOwner", "RainOrder", "RainPlot")) assertFalse(row.contains(key));
        }
        NbtIo.writeCompressed(original, dir.resolve("legacy.dat"));
        reopen("legacy.dat");
        assertLegacyState(original, expected);
        save("resaved.dat");
        reopen("resaved.dat");
        assertLegacyState(original, expected);
        assertJournal(null);
    }

    private void assertLegacyState(CompoundTag original, Governor.Office expected) {
        assertEquals(expected, data.governors.office(home));
        assertNull(data.governors.rainPlot(home));
        assertFalse(data.disputed(home));
        assertFalse(data.governors.dispatch(home, who -> true));
        assertEquals(FULL, data.depot(home));
        assertFalse(data.isDirty());
        assertEquals(original, data.save(new CompoundTag(), null));
    }

    private enum BadHold {
        WRONG_CONTAINER, INVALID_SITE_KEY, UNKNOWN_SITE, FACTION_SITE,
        STRING_ORDER, SHORT_UUID, DUPLICATE_SITE
    }

    @ParameterizedTest(name = "refuse overwrite for {0}")
    @EnumSource(BadHold.class)
    void malformedHoldProtectsOriginalSave(BadHold defect) throws IOException {
        appointPausedGovernor();
        var other = id(10); // Contains a hex letter, so a case alias is a distinct NBT key.
        var camp = id(12);
        assertTrue(data.found(other, Owner.PLAYER, id(11), 80, 0, Optional.empty()));
        assertTrue(data.found(camp, Owner.FACTION, id(13), 160, 0, Optional.empty()));
        var tag = data.save(new CompoundTag(), null);
        var rows = new CompoundTag();
        rows.putUUID(other.toString(), id(14));
        tag.put("RainPaymentHolds", rows);

        // First prove the uncorrupted file, including an unrelated valid hold, is readable.
        var control = SettlementData.load(tag.copy(), null);
        assertEquals(3, control.settlements().size());
        assertTrue(control.disputed(control.settlement(other)));
        assertFalse(control.disputed(control.settlement(HOME)));
        assertEquals(tag, control.save(new CompoundTag(), null));

        switch (defect) {
            case WRONG_CONTAINER -> tag.putString("RainPaymentHolds", "invalid");
            case INVALID_SITE_KEY -> rows.putUUID("not-a-site", PLOT.id());
            case UNKNOWN_SITE -> rows.putUUID(id(99).toString(), PLOT.id());
            case FACTION_SITE -> rows.putUUID(camp.toString(), PLOT.id());
            case STRING_ORDER -> rows.putString(HOME.toString(), PLOT.id().toString());
            case SHORT_UUID -> rows.putIntArray(HOME.toString(), new int[]{1, 2, 3});
            case DUPLICATE_SITE -> rows.putUUID(other.toString().toUpperCase(Locale.ROOT), PLOT.id());
        }

        var file = dir.resolve("corrupt.dat");
        NbtIo.writeCompressed(tag, file);
        assertUnreadableAndPreserved(file, tag);
        assertJournal(null);
    }

    private void assertUnreadableAndPreserved(Path file, CompoundTag tag) throws IOException {
        var original = Files.readAllBytes(file);
        var input = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
        assertEquals(tag, input, "The malformed record must reach the settlement loader intact");
        var blocked = SettlementData.load(input, null);
        assertTrue(blocked.settlements().isEmpty());
        assertTrue(blocked.survivors().isEmpty());
        assertFalse(blocked.found(id(20), Owner.PLAYER, FOUNDER, 0, 0, Optional.empty()));
        assertFalse(blocked.isDirty());
        assertThrows(IllegalStateException.class, () -> blocked.save(new CompoundTag(), null));

        // Even a forced save must stop before changing the target tag or opening the file.
        var target = new CompoundTag();
        target.putString("Marker", "preserve");
        var untouched = target.copy();
        blocked.setDirty();
        assertTrue(blocked.isDirty());
        assertThrows(IllegalStateException.class,
                () -> NbtIo.writeCompressed(blocked.save(target, null), file));
        assertEquals(untouched, target);
        assertEquals(tag, input);
        assertArrayEquals(original, Files.readAllBytes(file));
    }

    @Test
    void paidReceiptSurvivesDismissalVacancyAndSuccession() throws IOException {
        prepareDelivery();
        assertTrue(data.deliver(home, data.depot(home), () -> true));
        assertOnePayment();
        restoreInterrupted("0.paid");
        // Dismiss with the original permit still present.
        verifySuccession("0.paid");
    }

    @Test
    void pendingReceiptSurvivesRevocationVacancyAndSuccession() throws IOException {
        prepareDelivery();
        assertFalse(data.deliver(home, data.depot(home), () -> {
            throw new DeliveryReceipts.UncertainPlacement();
        }));
        assertEquals(0, Construction.completed(data.settlement(HOME)));
        assertEquals(8, data.depot(home).logs());
        restoreInterrupted("0.pending");
        assertTrue(data.governors.revokeRain(home, FOUNDER));
        assertFalse(data.governors.revokeRain(home, FOUNDER));
        assertHeld("0.pending");
        save("revoked.dat");
        reopen("revoked.dat");
        assertNull(data.governors.rainPlot(home));
        assertEquals(new Governor.Office(OFFICER, Mode.PAUSED, null), data.governors.office(home));
        assertHeld("0.pending");
        verifySuccession("0.pending");
    }

    @Test
    void rejectedPlacementLeavesPermitUsableAndRetryPaysOnce() throws IOException {
        prepareDelivery();
        assertFalse(data.deliver(home, data.depot(home), () -> false));
        assertJournal(null);
        reopen("before.dat");
        assertFalse(data.disputed(home));
        assertFalse(data.save(new CompoundTag(), null).contains("RainPaymentHolds"));
        startDelivery();
        assertTrue(data.deliver(home, data.depot(home), () -> true));
        assertOnePayment();
        save("committed.dat");
        reopen("committed.dat");
        assertFalse(data.disputed(home));
        assertOnePayment();
    }

    @ParameterizedTest(name = "independent shelter while the first settlement holds {0}")
    @ValueSource(strings = {"0.paid", "0.pending"})
    void holdStaysLocalWhileNeighborBuildsThroughSuccession(String file) throws IOException {
        // Both settlements exist in the older save and share one receipt root.
        assertTrue(data.found(EAST, Owner.PLAYER, EAST_OWNER, 80, 0, Optional.empty()));
        recruit(EAST, EAST_OFFICER, 1);
        recruit(EAST, EAST_BUILDER, 5);
        prepareDelivery();
        boolean paid = file.equals("0.paid");
        assertEquals(paid, data.deliver(home, data.depot(home), () -> {
            if (!paid) throw new DeliveryReceipts.UncertainPlacement();
            return true;
        }));
        restoreInterrupted(file);

        var east = data.settlement(EAST);
        assertFalse(data.disputed(east));
        assertTrue(data.governors.appoint(east, EAST_OWNER, EAST_OFFICER, 0));
        assertTrue(data.governors.setMode(east, EAST_OWNER, Mode.AUTO));
        assertTrue(data.enqueue(east, EAST_PLOT));
        east = data.settlement(EAST);
        var empty = new Depot(87, 64, 0, 0, 0, 0, Optional.empty(), false);
        assertTrue(data.update(east, null, empty.supply(east, OAK_LOG, 8)));
        var logs = data.depot(east);
        assertTrue(data.update(east, logs, logs.supply(east, OAK_PLANKS, 9)));
        assertTrue(data.governors.dispatch(east, who -> true));
        assertIsolated(file, 0);
        buildEastCell(file, 0);
        assertEquals(new Governor.Office(OFFICER, Mode.PAUSED, null), data.governors.office(home));
        assertEquals(PLOT, data.governors.rainPlot(home));

        assertFalse(data.governors.dismiss(home, EAST_OWNER));
        assertTrue(data.governors.dismiss(home, FOUNDER));
        assertNull(data.governors.rainPlot(home));
        assertIsolated(file, 1);
        save("home-vacant.dat");
        reopen("home-vacant.dat");
        assertNull(data.governors.office(home));
        assertNull(data.governors.rainPlot(home));
        assertIsolated(file, 1);

        // Lose only the second cell's ledger update. Its paid receipt must replay once.
        buildEastCell(file, 1);
        reopen("home-vacant.dat");
        assertNull(data.governors.office(home));
        assertTrue(data.isDirty(), "Replayed progress must be saved");
        assertIsolated(file, 2);
        for (int i = 2; i < 8; i++) buildEastCell(file, i);

        assertFalse(data.governors.appoint(home, EAST_OWNER, BUILDER, 1));
        assertTrue(data.governors.appoint(home, FOUNDER, BUILDER, 2));
        var successor = new Governor.Office(BUILDER, Mode.ADVISORY, null);
        assertEquals(successor, data.governors.office(home));
        assertIsolated(file, 8);
        save("home-successor.dat");
        reopen("home-successor.dat");
        assertEquals(successor, data.governors.office(home));
        assertNull(data.governors.rainPlot(home));
        assertIsolated(file, 8);
        for (int i = 8; i < 17; i++) buildEastCell(file, i);

        save("east-complete.dat");
        reopen("east-complete.dat");
        assertEquals(successor, data.governors.office(home));
        assertIsolated(file, 17);
        assertFalse(data.isDirty(), "A clean reopen must not charge completed work again");
    }

    private void buildEastCell(String file, int cell) throws IOException {
        var east = data.settlement(EAST);
        var stock = data.depot(east);
        assertTrue(data.update(east, stock, stock.pickup(cell < 8 ? OAK_LOG : OAK_PLANKS)));
        var trip = data.depot(east);
        var path = journal.resolve(EAST.toString()).resolve(EAST_PLOT.id().toString()).resolve(cell + ".paid");
        assertNull(eastPayments.put(path, DeliveryReceipts.proof(east, trip)));
        assertTrue(data.deliver(east, trip, () -> true));
        assertFalse(data.deliver(east, trip, () -> fail("Stale delivery repeated")));
        assertIsolated(file, cell + 1);
    }

    private void assertIsolated(String file, int built) throws IOException {
        assertHeld(file);
        assertEquals(2, data.settlements().size());
        assertEquals(4, data.survivors().size());
        var east = data.settlement(EAST);
        assertEquals(EAST_OWNER, east.owner());
        assertSame(east, data.civilianHome(EAST_OFFICER));
        assertSame(east, data.civilianHome(EAST_BUILDER));
        assertFalse(data.disputed(east));
        assertNull(data.governors.rainPlot(east));
        assertEquals(built, eastPayments.size());
        assertEquals(new Governor.Office(EAST_OFFICER, Mode.AUTO, built == 17 ? null : EAST_PLOT.id()),
                data.governors.office(east));
        if (built == 17) {
            assertTrue(east.queue().isEmpty());
            assertTrue(east.project().isEmpty());
            assertNull(data.depot(east), "The empty, unassigned depot should be retired");
        } else {
            assertEquals(List.of(EAST_PLOT), east.queue());
            assertEquals(built, Construction.completed(east));
            int logs = Math.max(0, 8 - built);
            int planks = Math.min(9, 17 - built);
            assertEquals(new Depot(87, 64, 0, 0, logs, planks, Optional.of(EAST_BUILDER), false),
                    data.depot(east));
        }
    }

    private void assertOnePayment() throws IOException {
        var current = data.settlement(HOME);
        assertEquals(List.of(PLOT), current.queue());
        assertEquals(1, Construction.completed(current));
        assertEquals(7, data.depot(current).logs());
        assertEquals(9, data.depot(current).planks());
        assertJournal("0.paid");
    }

    private void restoreInterrupted(String file) throws IOException {
        assertJournal(file);
        reopen("before.dat");
        assertTrue(data.isDirty(), "Newly detected hold must be scheduled for saving");
        assertEquals(new Governor.Office(OFFICER, Mode.PAUSED, null), data.governors.office(home));
        assertEquals(PLOT, data.governors.rainPlot(home));
        assertHeld(file);
    }

    private void verifySuccession(String file) throws IOException {
        assertTrue(data.governors.dismiss(home, FOUNDER));
        assertNull(data.governors.office(home));
        assertNull(data.governors.rainPlot(home));
        assertHeld(file);
        save("vacant.dat");
        reopen("vacant.dat");
        assertNull(data.governors.office(home));
        assertNull(data.governors.rainPlot(home));
        assertHeld(file);
        assertFalse(data.governors.appoint(home, OFFICER, BUILDER, 1));
        assertNull(data.governors.office(home));
        assertTrue(data.governors.appoint(home, FOUNDER, BUILDER, 2));
        var successor = new Governor.Office(BUILDER, Mode.ADVISORY, null);
        assertEquals(successor, data.governors.office(home));
        assertHeld(file);
        save("successor.dat");
        reopen("successor.dat");
        assertEquals(successor, data.governors.office(home));
        assertNull(data.governors.rainPlot(home));
        assertFalse(data.governors.revokeRain(home, FOUNDER));
        assertHeld(file);
    }

    private void assertHeld(String file) throws IOException {
        assertTrue(data.disputed(home));
        assertSame(home, data.settlement(HOME));
        assertTrue(home.queue().isEmpty());
        assertTrue(home.project().isEmpty());
        var stock = data.depot(home);
        assertEquals(FULL, stock);
        assertFalse(data.update(home, stock, stock.change(OAK_LOG, -1)));
        assertFalse(data.enqueue(home, PLOT));
        assertEquals(FULL, data.depot(home));
        assertSame(home, data.settlement(HOME));
        var holds = data.save(new CompoundTag(), null).getCompound("RainPaymentHolds");
        assertEquals(1, holds.getAllKeys().size());
        assertEquals(PLOT.id(), holds.getUUID(HOME.toString()));
        assertJournal(file);
    }

    private void assertJournal(String file) throws IOException {
        var expected = new HashMap<>(eastPayments);
        if (file != null) {
            var receipt = journal.resolve(HOME.toString()).resolve(PLOT.id().toString()).resolve(file);
            expected.put(receipt, proof);
        }
        try (var entries = Files.walk(journal)) {
            assertEquals(expected.size(), entries.filter(Files::isRegularFile).count());
        }
        for (var entry : expected.entrySet()) {
            assertArrayEquals(entry.getValue(), Files.readAllBytes(entry.getKey()), entry.getKey().toString());
        }
    }
}
