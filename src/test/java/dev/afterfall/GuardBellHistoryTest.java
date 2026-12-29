package dev.afterfall;

import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.ResidentGuardDuty.Bell;
import dev.afterfall.ResidentGuardDuty.Grant;
import dev.afterfall.SettlementRoster.Role;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** For the optional bell patch only. No world, render, entity or player interaction. */
class GuardBellHistoryTest {
    private static final Grant LEGACY = new Grant(id(301), id(302), id(303), id(304), Role.POLICE);
    private static final Grant OTHER = new Grant(id(311), id(312), id(313), id(314), Role.MILITARY);
    private static final BlockPos POST = new BlockPos(-935, 64, -459);
    private static final Bell LINK = new Bell(POST, id(305));

    @TempDir Path receipts;

    private GuardHistory read() {
        var history = new GuardHistory();
        history.attach(receipts);
        return history;
    }

    private static Grant bound(Bell link) {
        return new Grant(id(306), LEGACY.home(), LEGACY.founder(), LEGACY.member(), LEGACY.role(), link);
    }

    @Test
    void legacyHistoryRotatesToAnExactPositionAndIdentity() throws IOException {
        // Write the original six-field format independently of the new writer.
        var folder = Files.createDirectory(receipts.resolve("guard_history"));
        Files.createFile(folder.resolve(LEGACY.id() + ".issued"));
        Files.writeString(folder.resolve(LEGACY.member() + ".state"),
                LEGACY.id() + " " + LEGACY.member() + " " + LEGACY.home() + " " + LEGACY.founder() + " POLICE open");
        var old = read();
        assertTrue(old.confirms(LEGACY));
        var selected = bound(LINK);
        assertTrue(old.publish(selected, false));
        var loaded = read();
        assertTrue(loaded.superseded(LEGACY));
        assertTrue(loaded.confirms(selected));
        assertEquals(selected.id(), loaded.revision(LEGACY.member()));
        for (var wrong : new Grant[] {bound(null), bound(new Bell(POST.east(), LINK.identity())),
                bound(new Bell(POST, id(307)))}) {
            assertFalse(loaded.confirms(wrong));
            assertFalse(loaded.publish(wrong, true));
            assertTrue(read().confirms(selected));
        }
        assertTrue(loaded.publish(selected, true));
        var closed = read();
        assertTrue(closed.superseded(selected));
        assertTrue(closed.superseded(LEGACY));
        assertFalse(closed.confirms(selected));
        assertFalse(closed.publish(selected, true));
        assertEquals(selected.id(), closed.revision(LEGACY.member()));
    }

    @Test
    void truncatedBindingCannotBecomeAnUnboundGrantOrBlockItsNeighbor() throws IOException {
        var original = read();
        var selected = bound(LINK);
        assertTrue(original.publish(selected, false));
        assertTrue(original.publish(OTHER, false));
        var state = receipts.resolve("guard_history").resolve(selected.member() + ".state");
        var full = Files.readString(state);
        assertTrue(full.endsWith(" " + POST.asLong() + " " + LINK.identity()));
        var truncated = full.substring(0, full.lastIndexOf(' '));
        Files.writeString(state, truncated);
        var loaded = read();
        assertTrue(loaded.held(selected.member()));
        assertFalse(loaded.confirms(selected));
        assertFalse(loaded.confirms(bound(null)));
        assertFalse(loaded.publish(selected, true));
        assertTrue(loaded.confirms(OTHER));
        assertTrue(loaded.publish(OTHER, true));
        var after = read();
        assertTrue(after.held(selected.member()));
        assertTrue(after.superseded(OTHER));
        assertEquals(truncated, Files.readString(state));
    }
}
