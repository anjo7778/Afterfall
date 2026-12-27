package dev.afterfall;

import static dev.afterfall.FaultyFile.Fault.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.FaultyFile.Fault;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The caller undoes a transfer if append throws, and keeps it otherwise. So a frame must be in the file exactly when
 * append returns normally. A frame left behind shares its transfer number with the next one.
 */
class FrameLogCloseTest {
    private static final byte[] FIRST = {1, 2, 3}, SECOND = {4, 5, 6, 7}, THIRD = {8};
    @TempDir Path dir;

    private static void check(Path file, String when, byte[]... expected) throws IOException {
        var actual = new FrameLog(file).open();
        assertEquals(expected.length, actual.size(), when);
        for (int i = 0; i < expected.length; i++) assertArrayEquals(expected[i], actual.get(i), when);
    }

    @Test
    void aFailedCloseAfterTheForcedWriteIsNoFailedAppend() throws IOException {
        var file = dir.resolve("close.log");
        var faulty = new FaultyFile(file);
        var log = new FrameLog(faulty.path);
        log.append(FIRST);
        faulty.faults.add(CLOSE);
        assertDoesNotThrow(() -> log.append(SECOND));
        assertTrue(faulty.faults.isEmpty(), "fault not reached");
        log.append(THIRD);
        check(file, "after the failed close", FIRST, SECOND, THIRD);
    }

    @Test
    void aFrameIsStoredExactlyWhenAppendSucceeds() throws IOException {
        int run = 0;
        for (var faults : List.<Set<Fault>>of(Set.of(), Set.of(WRITE), Set.of(FORCE), Set.of(CLOSE),
                Set.of(WRITE, CLOSE), Set.of(FORCE, CLOSE))) {
            var file = dir.resolve(run++ + ".log");
            var faulty = new FaultyFile(file);
            var log = new FrameLog(faulty.path);
            log.append(FIRST);
            faulty.faults.addAll(faults);
            boolean stored = true;
            try {
                log.append(SECOND);
            } catch (IOException failure) {
                stored = false;
            }
            assertTrue(faulty.faults.isEmpty(), faults + ": fault not reached");
            if (stored) check(file, faults + ", accepted", FIRST, SECOND);
            else check(file, faults + ", refused", FIRST);
            // A refused transfer may be tried again and must then be in the log once.
            if (!stored) log.append(SECOND);
            check(file, faults + ", finally", FIRST, SECOND);
        }
    }

    /** The frame cannot be removed here, so nothing may follow it. */
    @Test
    void aFailedUndoClosesTheLog() throws IOException {
        var file = dir.resolve("undo.log");
        var faulty = new FaultyFile(file);
        var log = new FrameLog(faulty.path);
        log.append(FIRST);
        faulty.faults.addAll(Set.of(FORCE, TRUNCATE, CLOSE));
        var failure = assertThrows(IOException.class, () -> log.append(SECOND));
        assertEquals("injected FORCE", failure.getMessage());
        assertEquals(2, failure.getSuppressed().length, "undo and close must both be reported");
        var left = Files.readAllBytes(file);
        assertThrows(IOException.class, () -> log.append(THIRD));
        assertArrayEquals(left, Files.readAllBytes(file));
    }
}
