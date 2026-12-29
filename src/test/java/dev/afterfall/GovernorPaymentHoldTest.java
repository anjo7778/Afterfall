package dev.afterfall;

import static dev.afterfall.Construction.Material.OAK_LOG;
import static dev.afterfall.SettlementRoster.*;
import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.Governor.Mode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GovernorPaymentHoldTest {
    private static final UUID HOME = id(1), FOUNDER = id(2), OFFICER = id(3), BUILDER = id(4);
    private static final Construction.Order PLOT =
            new Construction.Order(id(5), Construction.Plan.SHELTER_V1, 10, 64, 0);
    private static final Depot FULL = new Depot(7, 64, 0, 0, 8, 9, Optional.empty(), false);

    @TempDir Path dir;
    private Path journal;
    private SettlementData data;
    private Settlement home;
    private byte[] proof;

    @BeforeEach
    void saveUnusedPermit() throws IOException {
        journal = Files.createDirectory(dir.resolve("journal"));
        data = new SettlementData();
        assertTrue(data.found(HOME, Owner.PLAYER, FOUNDER, 0, 0, Optional.empty()));
        home = data.settlement(HOME);
        for (var citizen : List.of(OFFICER, BUILDER)) {
            var skills = new Skills(citizen.equals(BUILDER) ? 6 : 1, 1, 1);
            assertTrue(data.register(citizen, Role.CIVILIAN, skills, new Needs(0, 0, 0), Personality.BOLD));
            assertTrue(data.recruit(citizen, HOME));
            data.enroll(citizen, 0);
        }
        assertTrue(data.update(home, null, FULL));
        assertTrue(data.governors.appoint(home, FOUNDER, OFFICER, 0));
        assertTrue(data.governors.setMode(home, FOUNDER, Mode.PAUSED));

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
        var tag = NbtIo.readCompressed(dir.resolve(name), NbtAccounter.unlimitedHeap());
        data = SettlementData.load(tag, null);
        home = data.settlement(HOME);
        assertNotNull(home, name);
        assertEquals(FOUNDER, home.owner());
        assertEquals(2, data.survivors().size());
        assertSame(home, data.civilianHome(OFFICER));
        assertSame(home, data.civilianHome(BUILDER));
        assertFalse(data.isDirty(), name);
        // A saved hold must already work before the journal can be consulted again.
        if (tag.contains("RainPaymentHolds")) assertTrue(data.disputed(home), name);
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
    void paidReceiptSurvivesDismissalVacancyAndSuccession() throws IOException {
        assertTrue(data.deliver(home, data.depot(home), () -> true));
        assertOnePayment();
        restoreInterrupted("0.paid");
        // Dismiss with the original permit still present.
        verifySuccession("0.paid");
    }

    @Test
    void pendingReceiptSurvivesRevocationVacancyAndSuccession() throws IOException {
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
        try (var entries = Files.walk(journal)) {
            var files = entries.filter(Files::isRegularFile).toList();
            if (file == null) {
                assertTrue(files.isEmpty());
                return;
            }
            var receipt = journal.resolve(HOME.toString()).resolve(PLOT.id().toString()).resolve(file);
            assertEquals(List.of(receipt), files);
            assertArrayEquals(proof, Files.readAllBytes(receipt));
        }
    }
}
