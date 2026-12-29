package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;
import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.ResidentGuardDuty.Grant;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Synthetic grants for two founders sharing one ledger and one temporary history directory. */
class ResidentGuardPersistenceTest {
    private static final String KEY = "ResidentGuardDutyV1";
    private static final Grant WEST = new Grant(id(101), id(102), id(103), id(104), Role.POLICE);
    private static final Grant EAST = new Grant(id(201), id(202), id(203), id(204), Role.MILITARY);

    @TempDir Path dir;
    private Path journal;
    private CompoundTag initial;
    private CompoundTag baseline;
    private int checkpoint;

    @BeforeEach
    void start() throws IOException {
        journal = Files.createDirectory(dir.resolve("receipts"));
        var ledger = new SettlementData();
        var writer = history();
        var duties = new ListTag();
        for (var grant : new Grant[] {WEST, EAST}) {
            int x = grant.equals(WEST) ? 0 : 96;
            assertTrue(ledger.found(grant.home(), Owner.PLAYER, grant.founder(), x, 0, Optional.empty()));
            var site = ledger.settlement(grant.home());
            assertTrue(ledger.register(grant.member(), grant.role(), grant.role().initial,
                    new Needs(8, 0, 0), Personality.BOLD));
            assertTrue(ledger.recruit(grant.member(), grant.home()));
            assertTrue(ledger.deposit(site, grant.founder(), 0));
            ledger.presence(grant.member(), true);
            assertTrue(ledger.update(site, null, new Depot(x, 64, 0, x == 0 ? 2 : 3,
                    8, 9, Optional.empty(), false)));
            assertTrue(writer.publish(grant, false));
            duties.add(row(grant));
        }
        initial = save(ledger);
        var holds = new CompoundTag();
        holds.putUUID(WEST.home().toString(), id(105));
        initial.put("RainPaymentHolds", holds);
        baseline = initial.copy();
        initial.put(KEY, duties);
    }

    private static CompoundTag row(Grant grant) {
        var tag = new CompoundTag();
        tag.putUUID("Duty", grant.id());
        tag.putUUID("Home", grant.home());
        tag.putUUID("Founder", grant.founder());
        tag.putUUID("Member", grant.member());
        tag.putString("Role", grant.role().name());
        return tag;
    }

    private GuardHistory history() {
        var book = new GuardHistory();
        book.attach(journal);
        return book;
    }

    private static CompoundTag save(SettlementData ledger) {
        return ledger.save(new CompoundTag(), null);
    }

    private SettlementData reopen(CompoundTag snapshot) throws IOException {
        var file = dir.resolve("checkpoint-" + ++checkpoint + ".dat");
        NbtIo.writeCompressed(snapshot, file);
        var ledger = SettlementData.load(NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()), null);
        assertFalse(ledger.isDirty());
        ledger.openReceipts(journal);
        unchangedEconomy(ledger);
        return ledger;
    }

    private void unchangedEconomy(SettlementData ledger) {
        var state = save(ledger);
        state.remove(KEY);
        assertEquals(baseline, state, "Only duty rows may change");
        assertTrue(ledger.disputed(ledger.settlement(WEST.home())));
        assertFalse(ledger.disputed(ledger.settlement(EAST.home())));
        for (var grant : new Grant[] {WEST, EAST}) {
            assertSame(ledger.settlement(grant.home()), ledger.memberHome(grant.member()));
            assertTrue(ledger.ration(grant.member()).unloaded());
        }
    }

    private static void revoke(SettlementData ledger, Grant grant) {
        assertEquals(grant, ledger.guards.current(grant.member()));
        assertTrue(ledger.guards.revoke(grant.founder(), grant.id()));
        assertTrue(ledger.isDirty());
        assertNull(ledger.guards.current(grant.member()));
        assertFalse(ledger.guards.revoke(grant.founder(), grant.id()));
    }

    @Test
    void ledgerRollbackCannotReviveEitherRevokedDuty() throws IOException {
        var first = reopen(initial);
        assertFalse(first.guards.revoke(EAST.founder(), WEST.id()));
        assertFalse(first.guards.revoke(WEST.founder(), EAST.id()));
        assertFalse(first.isDirty());
        assertEquals(initial, save(first));
        revoke(first, WEST);
        unchangedEconomy(first);
        assertTrue(history().superseded(WEST));
        assertTrue(history().confirms(EAST));

        // Keep the newer history but load the ledger from before either revocation.
        var rollback = reopen(initial);
        assertTrue(rollback.isDirty());
        assertNull(rollback.guards.current(WEST.member()));
        assertFalse(rollback.guards.revoke(WEST.founder(), WEST.id()));
        var repaired = reopen(save(rollback));
        assertFalse(repaired.isDirty());
        assertNull(repaired.guards.current(WEST.member()));
        revoke(repaired, EAST);
        assertTrue(history().superseded(EAST));
        var both = reopen(initial);
        assertTrue(both.isDirty());
        assertFalse(save(both).contains(KEY));
        var finalRead = reopen(save(both));
        assertFalse(finalRead.isDirty());
        assertEquals(baseline, save(finalRead));
    }

    enum Defect { UNKNOWN_ROLE, DUPLICATE_MEMBER, DUPLICATE_DUTY }

    @ParameterizedTest
    @EnumSource(Defect.class)
    void quarantinedWestRowsLeaveEastRevocable(Defect defect) throws IOException {
        var rows = initial.getList(KEY, Tag.TAG_COMPOUND);
        var west = rows.getCompound(0);
        switch (defect) {
            case UNKNOWN_ROLE -> west.putString("Role", "UNKNOWN");
            case DUPLICATE_MEMBER -> {
                var second = west.copy();
                second.putUUID("Duty", id(106));
                rows.add(second);
            }
            case DUPLICATE_DUTY -> {
                var second = west.copy();
                second.putUUID("Member", id(107));
                rows.add(second);
            }
        }
        var quarantined = rows.copy();
        quarantined.remove(1); // The valid eastern row is the only row to remove on revocation.
        var first = reopen(initial);
        assertNull(first.guards.current(WEST.member()));
        assertFalse(first.guards.revoke(WEST.founder(), WEST.id()));
        assertFalse(first.isDirty());
        var again = reopen(save(first));
        assertNull(again.guards.current(WEST.member()));
        assertTrue(history().confirms(WEST));
        revoke(again, EAST);
        var after = reopen(save(again));
        assertNull(after.guards.current(WEST.member()));
        assertNull(after.guards.current(EAST.member()));
        assertEquals(quarantined, save(after).get(KEY));
        assertTrue(history().confirms(WEST));
        assertTrue(history().superseded(EAST));
    }

    @Test
    void brokenWestHistoryCannotAcknowledgeRevocationOrBlockEast() throws IOException {
        var state = journal.resolve("guard_history").resolve(WEST.member() + ".state");
        assertTrue(Files.isRegularFile(state));
        Files.writeString(state, "incomplete");
        var loaded = reopen(initial);
        assertTrue(history().held(WEST.member()));
        assertFalse(history().confirms(WEST));
        assertFalse(loaded.guards.revoke(WEST.founder(), WEST.id()));
        assertFalse(loaded.isDirty());
        assertEquals(initial, save(loaded));
        revoke(loaded, EAST);
        var after = reopen(save(loaded));
        assertEquals(WEST, after.guards.current(WEST.member())); // Stored, without verified authority.
        assertNull(after.guards.current(EAST.member()));
        assertEquals("incomplete", Files.readString(state));
        assertTrue(history().held(WEST.member()));
        assertTrue(history().superseded(EAST));
    }

    @Test
    void incompleteIssuanceCannotBeAcknowledgedAsARevocation() throws IOException {
        // Model an interruption after the ID was reserved but before its state became visible.
        var folder = journal.resolve("guard_history");
        var issued = folder.resolve(WEST.id() + ".issued");
        var state = folder.resolve(WEST.member() + ".state");
        assertTrue(Files.isRegularFile(issued));
        Files.move(state, dir.resolve("unpublished.tmp"));
        var loaded = reopen(initial);
        assertFalse(history().confirms(WEST));
        assertFalse(loaded.guards.revoke(WEST.founder(), WEST.id()));
        assertFalse(loaded.isDirty());
        assertEquals(initial, save(loaded));
        assertTrue(Files.isRegularFile(issued));
        assertTrue(Files.notExists(state));
        revoke(loaded, EAST);
        var after = reopen(save(loaded));
        assertEquals(WEST, after.guards.current(WEST.member()));
        assertFalse(history().confirms(WEST));
        assertTrue(history().superseded(EAST));
        assertNull(after.guards.current(EAST.member()));
    }

    @Test
    void historyAloneNeverRecreatesAnAbsentGrant() throws IOException {
        var loaded = reopen(baseline);
        for (var grant : new Grant[] {WEST, EAST}) {
            assertTrue(history().confirms(grant));
            assertNull(loaded.guards.current(grant.member()));
            assertFalse(loaded.guards.revoke(grant.founder(), grant.id()));
        }
        assertFalse(loaded.isDirty());
        assertEquals(baseline, save(reopen(save(loaded))));
    }

    @Test
    void newerGrantRejectsTheOldIdWithoutInventingTheNewAssignment() throws IOException {
        var newer = new Grant(id(108), WEST.home(), WEST.founder(), WEST.member(), WEST.role());
        assertTrue(history().publish(newer, false));
        var oldLedger = reopen(initial);
        assertTrue(oldLedger.isDirty());
        assertNull(oldLedger.guards.current(WEST.member()));
        assertEquals(EAST, oldLedger.guards.current(EAST.member()));
        var latest = initial.copy();
        latest.getList(KEY, Tag.TAG_COMPOUND).set(0, row(newer));
        var restored = reopen(latest);
        assertFalse(restored.guards.revoke(WEST.founder(), WEST.id()));
        assertFalse(restored.isDirty());
        assertTrue(history().confirms(newer));
        revoke(restored, newer);
        var rollback = reopen(latest);
        assertNull(rollback.guards.current(WEST.member()));
        assertEquals(EAST, rollback.guards.current(EAST.member()));
        assertTrue(history().superseded(newer));
    }
}
