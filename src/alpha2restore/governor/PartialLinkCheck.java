package dev.afterfall;

import static dev.afterfall.OfficeCheck.*;
import static dev.afterfall.SplitLinkCheck.*;

import com.mojang.logging.LogUtils;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.common.IOUtilities;

/** Each fault affects only a fresh, unopened hosted copy of the same control world. */
final class PartialLinkCheck {
    private static final String CASE = System.getenv("AF_PARTIAL_LINK");
    private static final BlockPos SPARE = A.west();
    private static volatile boolean injected;

    static boolean enabled() {
        return CASE != null && "github-hosted".equals(System.getenv("AF_PARTIAL_RUNNER"));
    }

    private static void shorten(CompoundTag tag, String key) throws IOException {
        if (!tag.hasUUID(key)) throw new IOException("Expected complete link");
        tag.putIntArray(key, Arrays.copyOf(tag.getIntArray(key), 2));
    }

    static void beforeOpen(Path copy, Path original) throws IOException {
        if (injected || Files.exists(copy.resolve("world/session.lock"))) throw new IOException("Unexpected profile");
        for (var file : List.of(LEDGER, REGION, "world/region/r.4.0.mca")) {
            var path = copy.resolve(file);
            var source = original.resolve(file);
            if (!path.equals(path.toRealPath()) || !source.equals(source.toRealPath())
                    || Files.isSameFile(path, source) || Files.mismatch(path, source) != -1)
                throw new IOException("Expected independent world copy");
        }
        var file = copy.resolve(LEDGER);
        switch (CASE) {
            case "half", "trailer" -> {
                try (var out = new RandomAccessFile(file.toFile(), "rw")) {
                    if (out.length() < 64) throw new IOException("Missing ledger");
                    out.setLength(CASE.equals("half") ? out.length() / 2 : out.length() - 4);
                }
            }
            case "row" -> {
                var root = NbtIo.readCompressed(file, NbtAccounter.create(1048576L));
                var rows = root.getCompound("data").getList("Links", Tag.TAG_COMPOUND);
                if (rows.size() != 4) throw new IOException("Missing rows");
                shorten(rows.getCompound(3), "Link");
                NbtIo.writeCompressed(root, file);
            }
            case "marker", "pending" -> machine(copy.resolve(REGION), CASE.equals("marker"));
            default -> throw new IOException("Unexpected fault");
        }
        var changed = machineCase() ? REGION : LEDGER;
        if (Files.mismatch(copy.resolve(changed), original.resolve(changed)) == -1)
            throw new IOException("Fault missing");
        Files.copy(file, copy.resolve("observed.dat"));
        injected = true;
    }

    private static boolean machineCase() {
        return "marker".equals(CASE) || "pending".equals(CASE);
    }

    // Like the hosted torn-room fixture, append separate sectors. Never alter the original payload.
    private static void machine(Path region, boolean publish) throws IOException {
        var pos = new ChunkPos(OLD);
        int slot = 4 * ((pos.x & 31) + 32 * (pos.z & 31));
        try (var raf = new RandomAccessFile(region.toFile(), "rw")) {
            raf.seek(slot);
            int header = raf.readInt();
            if ((header >>> 8) < 2 || raf.length() % 4096 != 0) throw new IOException("Unexpected region");
            raf.seek((long) (header >>> 8) * 4096);
            int size = raf.readInt() - 1;
            if (raf.readUnsignedByte() != 2 || size < 64 || size + 5 > (header & 255) * 4096)
                throw new IOException("Expected internal zlib chunk");
            byte[] raw = new byte[size];
            raf.readFully(raw);
            CompoundTag chunk;
            try (var in = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(raw)))) {
                chunk = NbtIo.read(in);
            }
            if (chunk == null || chunk.getInt("xPos") != pos.x || chunk.getInt("zPos") != pos.z)
                throw new IOException("Wrong inlet chunk");
            var machines = chunk.getList("block_entities", Tag.TAG_COMPOUND);
            int found = 0;
            for (int i = 0; i < machines.size(); i++) {
                var tag = machines.getCompound(i);
                if (tag.getInt("x") != OLD.getX() || tag.getInt("y") != OLD.getY()
                        || tag.getInt("z") != OLD.getZ()) continue;
                if (tag.getInt("PureMb") != 275 || tag.getInt("Charge") != 35)
                    throw new IOException("Unexpected inlet balance");
                shorten(tag.getCompound("NeoForgeData"), MARK);
                found++;
            }
            if (found != 1) throw new IOException("Expected one target");
            var bytes = new ByteArrayOutputStream();
            try (var out = new DataOutputStream(new DeflaterOutputStream(bytes))) {
                NbtIo.write(chunk, out);
            }
            byte[] body = bytes.toByteArray();
            int sector = Math.toIntExact(raf.length() / 4096);
            int count = Math.ceilDiv(body.length + 5, 4096);
            if (sector >= 0xffffff || count >= 255) throw new IOException("Oversized fixture");
            raf.seek(raf.length());
            raf.writeInt(body.length + 1);
            raf.writeByte(2);
            raf.write(body, 0, publish ? body.length : body.length / 2);
            if (publish) raf.setLength((long) (sector + count) * 4096);
            raf.getFD().sync();
            raf.seek(slot);
            if (publish) {
                raf.writeInt((sector << 8) | count);
                raf.getFD().sync();
            } else if (raf.readInt() != header || raf.length() != (long) sector * 4096 + 5 + body.length / 2) {
                throw new IOException("Partial write published");
            }
        }
    }

    private static void write(GameTestHelper h) throws IOException {
        profile("observeWrite");
        releaseRunner(h);
        var level = h.getLevel();
        var data = SettlementData.fromStorage(level.getDataStorage()).orElseThrow();
        establish(h, data, EAST, A, 375);
        establish(h, data, WEST, B, 625);
        seed(h, OLD, 275, 35);
        seed(h, NEW, 425, 45);
        seed(h, SPARE, 125, 15);
        h.assertTrue(EAST.link(level, OLD, true) && WEST.link(level, NEW, true), "control assignments");
        expect(h, EAST, 650, A, OLD);
        expect(h, WEST, 1050, B, NEW);
        flush(h, "baseline");
        LogUtils.getLogger().info("AF_GOV PASS observeWrite intact=4 spare=1 tickets=0");
    }

    private static boolean detached(GameTestHelper h) {
        var chunks = h.getLevel().getChunkSource();
        for (var p : List.of(A, B))
            if (chunks.getChunkNow(p.getX() >> 4, p.getZ() >> 4) != null) return false;
        return h.getLevel().getForcedChunks().isEmpty();
    }

    private static void balances(GameTestHelper h, Path original) throws IOException {
        var level = h.getLevel();
        conserved(h);
        for (var pos : List.of(A, B, NEW, OLD)) {
            var machine = (ShelterInlet) level.getBlockEntity(pos);
            var marker = machine.getPersistentData();
            var expected = stamp(original, pos);
            if (CASE.equals("marker") && pos.equals(OLD)) {
                var full = new CompoundTag();
                full.putUUID(MARK, expected);
                h.assertTrue(Arrays.equals(marker.getIntArray(MARK), Arrays.copyOf(full.getIntArray(MARK), 2)),
                        "partial identity changed");
            } else h.assertTrue(expected.equals(marker.getUUID(MARK)), "control identity changed");
        }
        for (var pos : List.of(OLD, NEW, SPARE)) {
            var inlet = (ShelterInlet) level.getBlockEntity(pos);
            var tag = inlet.saveWithFullMetadata(level.registryAccess());
            int water = pos.equals(OLD) ? 275 : pos.equals(NEW) ? 425 : 125;
            int fe = pos.equals(OLD) ? 35 : pos.equals(NEW) ? 45 : 15;
            h.assertTrue(tag.getInt("PureMb") == water && tag.getInt("Charge") == fe
                    && inlet.getEnergyStored() == fe, "physical stock changed");
        }
        h.assertTrue(!level.getBlockEntity(SPARE).getPersistentData().contains(MARK)
                && level.getForcedChunks().isEmpty(), "spare adopted or forced ticket");
    }

    private static void read(GameTestHelper h) throws IOException {
        var copy = profile("observeRead");
        var original = copy.resolveSibling("observeWrite").resolve(LEDGER);
        var level = h.getLevel();
        h.assertTrue(injected, "missing fault");
        releaseRunner(h);
        h.assertTrue(detached(h), "unexpected initial chunk");
        for (var office : List.of(EAST, WEST)) {
            var report = office.report(level);
            if (machineCase()) {
                var sample = report.orElseThrow();
                h.assertTrue(!sample.complete() && sample.stores().size() == 2 && sample.observedMb() == 0
                        && sample.stores().values().stream().allMatch(r -> r.status() == GovernorSupply.Status.UNLOADED),
                        "detached stock");
            } else h.assertTrue(report.isEmpty(), "broken ledger treated as unassigned");
            h.assertTrue(!office.link(level, OLD, true) && !office.link(level, OLD, false)
                    && detached(h), "observer woke a chunk");
        }
        // Only the fixture requests the machines after detached checks.
        level.getChunkAt(A);
        level.getChunkAt(B);
        for (int pass = 0; pass < 2; pass++) {
            if (machineCase()) {
                if (CASE.equals("marker")) partial(h, EAST, A, 375, OLD);
                else expect(h, EAST, 650, A, OLD);
                expect(h, WEST, 1050, B, NEW);
                if (CASE.equals("marker"))
                    for (var office : List.of(EAST, WEST))
                        h.assertTrue(!office.link(level, OLD, true) && !office.link(level, OLD, false),
                                "damaged marker accepted");
            } else {
                for (var office : List.of(EAST, WEST))
                    h.assertTrue(office.report(level).isEmpty() && !office.link(level, SPARE, true)
                            && !office.link(level, OLD, false), "damaged ledger writable");
            }
            balances(h, original);
            if (pass == 0) {
                h.assertTrue(level.getServer().saveEverything(true, true, true), "post-observation save");
                IOUtilities.waitUntilIOWorkerComplete();
                h.assertTrue(Files.mismatch(copy.resolve(LEDGER), copy.resolve("observed.dat")) == -1,
                        "ledger rewritten");
            }
        }
        LogUtils.getLogger().info("AF_GOV PASS observeRead fault={} detached=2 intact=1825 fe=145 tickets=0", CASE);
    }

    static void run(GameTestHelper h) throws IOException {
        if ("observeWrite".equals(System.getProperty("afterfall.waterCheck")) && "control".equals(CASE)) write(h);
        else if ("observeRead".equals(System.getProperty("afterfall.waterCheck"))) read(h);
        else throw new IOException("Unexpected profile");
    }
}
