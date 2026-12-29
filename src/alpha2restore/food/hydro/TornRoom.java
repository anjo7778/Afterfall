package dev.afterfall;

import static dev.afterfall.FridgeGameCheck.A;
import static dev.afterfall.FridgeGameCheck.B;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.DeflaterOutputStream;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkDataEvent;

/** Runner-only fault injection into two copies. Never open the running world's region for writing. */
final class TornRoom {
    static final boolean ENABLED = "true".equals(System.getenv("AF_TORN_ROOM"));
    static final boolean GUARD = ENABLED && "true".equals(System.getenv("AF_ROOM_GUARD"));
    private static final int SECTOR = 4096;
    private final ServerLevel level;
    private final byte[][] payloads = new byte[2][];
    private final ChunkPos[] chunks = {new ChunkPos(A), new ChunkPos(B)};
    private static final boolean RESTART = GUARD && "true".equals(System.getenv("AF_RECOVERY_TRIAL"));
    private final Path[] copies = RESTART
            ? new Path[]{Path.of("torn-A"), Path.of("torn-B"), Path.of("committed"), Path.of("mirror")}
            : GUARD
            ? new Path[]{Path.of("torn-A"), Path.of("torn-B"), Path.of("committed")}
            : new Path[]{Path.of("torn-A"), Path.of("torn-B")};
    private Runnable interrupt;

    TornRoom(ServerLevel level) {
        this.level = level;
        if (!ENABLED || !FridgeEnergy.LIVE || !(level.getServer() instanceof GameTestServer)
                || !"cut".equals(System.getProperty("afterfall.foodBoot"))
                || !"true".equals(System.getenv("GITHUB_ACTIONS"))
                || !Path.of("").toAbsolutePath().equals(Path.of(System.getenv("RUNNER_TEMP"), "food-restart"))
                || !level.getForcedChunks().isEmpty())
            throw new IllegalStateException("Expected hosted flushed cut world");
        var source = Path.of("world");
        try (var paths = Files.walk(source)) {
            for (var path : paths.toList()) {
                if (Files.isSymbolicLink(path)) throw new IOException("Unexpected link");
                if (path.getFileName().toString().equals("session.lock")) continue;
                for (var copy : copies) {
                    var dest = copy.resolve(source.relativize(path));
                    if (Files.isDirectory(path)) Files.createDirectory(dest);
                    else Files.copy(path, dest);
                }
            }
            if (GUARD) seal();
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    // Seal the copied generation before any fault. Recovery never synthesizes energy or readings.
    private void seal() throws IOException {
        var root = copies[2];
        var manifest = new StringBuilder();
        try (var paths = Files.walk(root)) {
            for (var file : paths.filter(Files::isRegularFile).sorted().toList()) {
                try {
                    var hash = java.security.MessageDigest.getInstance("SHA-256");
                    try (var input = new java.security.DigestInputStream(Files.newInputStream(file), hash)) {
                        input.transferTo(java.io.OutputStream.nullOutputStream());
                    }
                    manifest.append(java.util.HexFormat.of().formatHex(hash.digest())).append("  ")
                            .append(root.relativize(file)).append('\n');
                } catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
            }
        }
        var file = Path.of("committed.sha256");
        Files.writeString(file, manifest, java.nio.file.StandardOpenOption.CREATE_NEW);
        if (RESTART) {
            Files.copy(file, Path.of("mirror.sha256"));
            try {
                var hash = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
                Files.writeString(Path.of("generation.sha256"), java.util.HexFormat.of().formatHex(hash),
                        java.nio.file.StandardOpenOption.CREATE_NEW);
            } catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
        }
    }

    void duringSave(Runnable interrupt) {
        this.interrupt = interrupt;
        if (GUARD) GuardedGraph.capture(level, copies[2]);
        for (var chunk : chunks) level.getChunk(chunk.x, chunk.z).setUnsaved(true);
        NeoForge.EVENT_BUS.addListener(this::saving);
        level.getServer().saveEverything(true, true, true);
        throw new IllegalStateException("Missed live save interruption");
    }

    private void saving(ChunkDataEvent.Save event) {
        if (event.getLevel() != level) return;
        var pos = event.getChunk().getPos();
        int lane = pos.equals(chunks[0]) ? 0 : pos.equals(chunks[1]) ? 1 : -1;
        if (lane < 0) return;
        var data = event.getData();
        if (payloads[lane] != null || data.getInt("xPos") != pos.x || data.getInt("zPos") != pos.z)
            throw new IllegalStateException("Wrong save event");
        try {
            var bytes = new ByteArrayOutputStream();
            try (var output = new DataOutputStream(new DeflaterOutputStream(bytes))) {
                NbtIo.write(data, output);
            }
            payloads[lane] = bytes.toByteArray();
            if (payloads[1 - lane] == null) return;
            // Both second writes are still open at halt. Their old location entries stay reachable.
            try (var a = open(0); var b = open(1)) {
                tear(a, 0);
                tear(b, 1);
                System.err.flush();
                interrupt.run();
            }
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    private RandomAccessFile open(int first) throws IOException {
        Path file = copies[first].resolve("region/r.0.0.mca");
        if (!Files.isRegularFile(file)) throw new IOException("Missing copied region");
        return new RandomAccessFile(file.toFile(), "rw");
    }

    private int slot(int lane) {
        var p = chunks[lane];
        if (p.x < 0 || p.x >= 32 || p.z < 0 || p.z >= 32) throw new IllegalStateException("Wrong region");
        return 4 * (p.x + 32 * p.z);
    }

    private void tear(RandomAccessFile file, int first) throws IOException {
        int second = 1 - first;
        file.seek(slot(second));
        int retained = file.readInt();
        file.seek(slot(first));
        int old = file.readInt();
        int start = Math.toIntExact((file.length() + SECTOR - 1) / SECTOR);
        byte[] full = payloads[first], partial = payloads[second];
        int count = Math.ceilDiv(full.length + 5, SECTOR);
        if ((retained >>> 8) < 2 || (old >>> 8) < 2 || start >= 0xffffff || count >= 255 || partial.length < 64)
            throw new IOException("Unexpected copied region layout");
        file.seek((long) start * SECTOR);
        file.writeInt(full.length + 1);
        file.writeByte(2);
        file.write(full);
        long offset = (long) (start + count) * SECTOR;
        file.setLength(offset);
        file.getFD().sync();
        file.seek(slot(first));
        file.writeInt((start << 8) | count);
        file.getFD().sync();
        file.seek(offset);
        file.writeInt(partial.length + 1);
        file.writeByte(2);
        file.write(partial, 0, partial.length / 2);
        file.getFD().sync();
        file.seek(slot(second));
        if (file.readInt() != retained || file.length() != offset + 5 + partial.length / 2)
            throw new IOException("Incorrect partial write");
        System.err.println("AF_TORN first=" + first + " published=" + full.length + " partial="
                + partial.length / 2 + "/" + partial.length + " retained=" + retained);
    }
}
