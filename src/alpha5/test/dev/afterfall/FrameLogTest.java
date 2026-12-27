package dev.afterfall;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FrameLogTest {
    private static final byte[] FIRST = {1, 2, 3}, SECOND = {4, 5, 6, 7};
    @TempDir Path dir;
    private Path file;

    @BeforeEach
    void path() {
        file = dir.resolve("nested").resolve("transfers.log");
    }

    private void check(byte[]... expected) throws IOException {
        var actual = new FrameLog(file).open();
        assertEquals(expected.length, actual.size());
        for (int i = 0; i < expected.length; i++) assertArrayEquals(expected[i], actual.get(i));
    }

    private byte[] two() throws IOException {
        var log = new FrameLog(file);
        log.append(FIRST);
        log.append(SECOND);
        return Files.readAllBytes(file);
    }

    @Test
    void missingLogIsEmptyAndAppendsKeepOrder() throws IOException {
        check();
        two();
        check(FIRST, SECOND);
    }

    @Test
    void everyUnfinishedLastWriteKeepsEarlierFrames() throws IOException {
        var whole = two();
        int boundary = 8 + FIRST.length;
        for (int length = boundary + 1; length < whole.length; length++) {
            Files.write(file, Arrays.copyOf(whole, length));
            check(FIRST);
            assertEquals(boundary, Files.size(file), "tail not removed at " + length);
            assertEquals(length, Files.size(file.resolveSibling("transfers.log.torn")));
            new FrameLog(file).append(SECOND);
            check(FIRST, SECOND);
        }
    }

    @Test
    void unwrittenLastBytesAreDropped() throws IOException {
        var whole = two();
        var garbled = whole.clone();
        garbled[whole.length - 1] ^= 1;
        Files.write(file, garbled);
        check(FIRST);

        Files.write(file, Arrays.copyOf(whole, whole.length + 40));
        check(FIRST, SECOND);
    }

    @Test
    void earlierDamageIsRefusedWithoutChangingTheFile() throws IOException {
        var damaged = two();
        damaged[8] ^= 1;
        Files.write(file, damaged);
        assertThrows(IOException.class, () -> new FrameLog(file).open());
        assertArrayEquals(damaged, Files.readAllBytes(file));

        damaged = two(); // Appends after the damage, which must still be refused.
        Files.write(file, damaged);
        assertThrows(IOException.class, () -> new FrameLog(file).open());

        Files.write(file, new byte[] {-1, 0, 0, 0, 0, 0, 0, 0, 9});
        assertThrows(IOException.class, () -> new FrameLog(file).open());
    }

    @Test
    void replaceSwapsTheWholeLogAndIgnoresAnAbandonedCopy() throws IOException {
        two();
        Files.write(file.resolveSibling("transfers.log.new"), new byte[100]);
        check(FIRST, SECOND);
        var log = new FrameLog(file);
        log.replace(List.of(SECOND));
        check(SECOND);
        log.append(FIRST);
        check(SECOND, FIRST);
    }

    @Test
    void emptyFramesAreRejected() {
        assertThrows(IOException.class, () -> new FrameLog(file).append(new byte[0]));
        assertFalse(Files.exists(file));
    }
}
