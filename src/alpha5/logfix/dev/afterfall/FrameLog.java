package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

/** Append-only checksummed frames: length, CRC32, payload. Each append is forced before it returns. */
// Copy of src/alpha5/squad with one change in append. Replaces the original once the queued trials have run.
final class FrameLog {
    private static final int HEADER = 8;
    private static final int MAX = 1 << 24;

    private final Path path;
    private boolean broken;

    FrameLog(Path path) {
        this.path = path;
    }

    /**
     * Reads every complete frame. An unfinished last frame was never acknowledged, so it is dropped after
     * keeping a copy of the file. Damage before the end is an error. Nothing is discarded in that case.
     */
    List<byte[]> open() throws IOException {
        var frames = new ArrayList<byte[]>();
        if (!Files.exists(path)) return frames;
        var data = ByteBuffer.wrap(Files.readAllBytes(path));
        while (data.hasRemaining()) {
            int start = data.position();
            if (data.remaining() < HEADER) return dropTail(frames, start);
            int size = data.getInt();
            int crc = data.getInt();
            if (size == 0 && zeros(data, start)) return dropTail(frames, start);
            if (size <= 0 || size > MAX) throw new IOException("Invalid frame at " + start + " in " + path);
            if (size > data.remaining()) return dropTail(frames, start);
            var payload = new byte[size];
            data.get(payload);
            if (checksum(payload) != crc) {
                if (!data.hasRemaining()) return dropTail(frames, start);
                throw new IOException("Damaged frame at " + start + " in " + path);
            }
            frames.add(payload);
        }
        return frames;
    }

    void append(byte[] payload) throws IOException {
        if (broken) throw new IOException("Transfer log is in an unknown state: " + path);
        var frame = encode(payload);
        Files.createDirectories(path.getParent());
        boolean stored = false;
        try (var channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            long start = channel.size();
            try {
                channel.position(start);
                write(channel, frame);
                stored = true;
            } catch (IOException failure) {
                // The caller rolls back, so this frame must not survive to be replayed.
                try {
                    channel.truncate(start);
                    channel.force(true);
                } catch (IOException second) {
                    broken = true;
                    failure.addSuppressed(second);
                }
                throw failure;
            }
        } catch (IOException failure) {
            if (!stored) throw failure;
            // Only closing failed. The frame is already forced to disk, so the caller must not roll back.
            LogUtils.getLogger().warn("Transfer log {} was written but not closed properly", path, failure);
        }
    }

    /** Replaces the whole log. The old file remains in place until the new one is complete. */
    void replace(List<byte[]> payloads) throws IOException {
        Files.createDirectories(path.getParent());
        var next = sibling(".new");
        try (var channel = FileChannel.open(next, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            for (var payload : payloads) write(channel, encode(payload));
            channel.force(true);
        }
        Files.move(next, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    private List<byte[]> dropTail(List<byte[]> frames, long end) throws IOException {
        Files.copy(path, sibling(".torn"), StandardCopyOption.REPLACE_EXISTING);
        try (var channel = FileChannel.open(path, StandardOpenOption.WRITE)) {
            channel.truncate(end);
            channel.force(true);
        }
        return frames;
    }

    private Path sibling(String suffix) {
        return path.resolveSibling(path.getFileName() + suffix);
    }

    private static boolean zeros(ByteBuffer data, int from) {
        for (int i = from; i < data.limit(); i++) if (data.get(i) != 0) return false;
        return true;
    }

    private static void write(FileChannel channel, ByteBuffer frame) throws IOException {
        while (frame.hasRemaining()) channel.write(frame);
        channel.force(true);
    }

    static ByteBuffer encode(byte[] payload) throws IOException {
        if (payload.length == 0 || payload.length > MAX) throw new IOException("Invalid frame size " + payload.length);
        return ByteBuffer.allocate(HEADER + payload.length)
                .putInt(payload.length).putInt(checksum(payload)).put(payload).flip();
    }

    private static int checksum(byte[] payload) {
        var crc = new CRC32();
        crc.update(payload);
        return (int) crc.getValue();
    }
}
