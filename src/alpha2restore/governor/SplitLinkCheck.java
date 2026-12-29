package dev.afterfall;

import static dev.afterfall.GovernorSupply.Status.*;
import static dev.afterfall.OfficeCheck.*;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Mix intact files only in the second hosted profile before the world opens. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class SplitLinkCheck {
    static final BlockPos OLD = A.east(), NEW = B.east();
    static final String LEDGER = "world/data/afterfall_governor_inlets.dat";
    static final String REGION = "world/region/r.2.0.mca";
    static final String MARK = "afterfall:governor_inlet_link";
    private static volatile boolean mixed;

    static Path profile(String phase) throws IOException {
        if (!"true".equals(System.getenv("GITHUB_ACTIONS")) || !"true".equals(System.getenv("GOV_CHECK"))
                || !"true".equals(System.getenv("AF_NATIVE_OFFICE")))
            throw new IOException("Hosted governor fixture required");
        var path = Path.of(System.getenv("GITHUB_WORKSPACE"), "build/alpha2-water-check/water-check", phase);
        if (!path.equals(path.toRealPath()) || !path.equals(Path.of("").toRealPath()))
            throw new IOException("Wrong disposable profile");
        return path;
    }

    private static void mix(Path source, Path target) throws IOException {
        if (!source.equals(source.toRealPath()) || !target.equals(target.toRealPath())
                || !Files.isRegularFile(source) || !Files.isRegularFile(target)
                || Files.mismatch(source, target) == -1) throw new IOException("Expected different snapshots");
        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
        if (Files.mismatch(source, target) != -1) throw new IOException("Incomplete copy");
    }

    @SubscribeEvent
    public static void beforeOpen(FMLCommonSetupEvent event) throws IOException {
        if (!"observeRead".equals(System.getProperty("afterfall.waterCheck"))) return;
        var copy = profile("observeRead");
        var original = copy.resolveSibling("observeWrite");
        if (BalanceCheck.enabled()) {
            if (Files.exists(copy.resolve("world/session.lock"))) throw new IOException("Expected unopened profile");
            for (var name : List.of(LEDGER, REGION, "world/region/r.4.0.mca"))
                if (Files.mismatch(copy.resolve(name), original.resolve(name)) != -1)
                    throw new IOException("Changed balance input");
            return;
        }
        if (PartialLinkCheck.enabled()) {
            PartialLinkCheck.beforeOpen(copy, original);
            return;
        }
        if (CutLinkCheck.enabled()) {
            CutLinkCheck.beforeOpen(copy, original);
            return;
        }
        if (mixed || Files.exists(copy.resolve("world/session.lock"))
                || Files.mismatch(original.resolve(LEDGER), copy.resolve(LEDGER)) != -1
                || Files.mismatch(original.resolve(REGION), copy.resolve(REGION)) != -1)
            throw new IOException("Expected unopened second profile");
        // First region, middle ledger, final second region. Keep every source file intact.
        mix(original.resolve("first.mca"), copy.resolve(REGION));
        mix(original.resolve("middle.dat"), copy.resolve(LEDGER));
        mixed = true;
    }

    static UUID stamp(Path file, BlockPos pos) throws IOException {
        var tag = NbtIo.readCompressed(file, NbtAccounter.create(1048576L)).getCompound("data");
        if (tag.getInt("Version") != 1 || !(tag.get("Links") instanceof ListTag rows) || rows.size() != 4)
            throw new IOException("Expected four assignments");
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.getCompound(i);
            if (row.getLong("Pos") == pos.asLong()) return row.getUUID("Link");
        }
        throw new IOException("Missing assignment");
    }

    static void seed(GameTestHelper h, BlockPos pos, int water, int energy) {
        var level = h.getLevel();
        h.assertTrue(level.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState()), "placement");
        var inlet = (ShelterInlet) level.getBlockEntity(pos);
        h.assertTrue(inlet.receiveEnergy(water + energy, false) == water + energy
                && inlet.importPure(water) == water, "initial stock");
    }

    // Observe the same first nonempty batch as TestBatchChunks, before its normal-priority padding.
    @EventBusSubscriber(modid = Afterfall.MOD_ID)
    public static final class Runner {
        private static long[] centers;

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void capture(ServerTickEvent.Post event) {
            if (centers != null || !(event.getServer() instanceof GameTestServer server)
                    || !"true".equals(System.getenv("AF_NATIVE_OFFICE"))) return;
            var forced = server.overworld().getForcedChunks();
            if (!forced.isEmpty()) centers = forced.toLongArray();
        }
    }

    static void releaseRunner(GameTestHelper h) {
        var level = h.getLevel();
        var center = new ChunkPos(h.absolutePos(BlockPos.ZERO));
        var centers = Runner.centers;
        h.assertTrue(centers != null && level.getChunkSource().getChunkNow(center.x, center.z) != null,
                "missing current test batch");
        var expected = new HashSet<Long>();
        boolean current = false;
        for (long key : centers) {
            var pos = new ChunkPos(key);
            current |= pos.equals(center);
            h.assertTrue(Math.abs(pos.x - center.x) <= 1 && Math.abs(pos.z - center.z) <= 1,
                    "foreign center in runner batch");
            for (int x = pos.x - 1; x <= pos.x + 1; x++)
                for (int z = pos.z - 1; z <= pos.z + 1; z++) expected.add(ChunkPos.asLong(x, z));
        }
        var forced = level.getForcedChunks();
        h.assertTrue(current && forced.size() == expected.size() && forced.containsAll(expected),
                "unexpected runner footprint");
        for (var pos : List.of(A, B, OLD, NEW))
            h.assertTrue(!expected.contains(new ChunkPos(pos).toLong()), "runner overlaps inlet");
        for (long key : expected)
            h.assertTrue(level.setChunkForced(ChunkPos.getX(key), ChunkPos.getZ(key), false), "runner release failed");
        h.assertTrue(level.getForcedChunks().isEmpty(), "runner tickets remained");
        LogUtils.getLogger().info("AF_GOV runner centers={} cleared={} remaining=0", centers.length, expected.size());
    }

    static void flush(GameTestHelper h, String stage) throws IOException {
        var level = h.getLevel();
        h.assertTrue(level.getForcedChunks().isEmpty(), "unexpected tickets before " + stage);
        h.assertTrue(level.getServer().saveEverything(true, true, true), "save failed at " + stage);
        h.assertTrue(level.getForcedChunks().isEmpty(), "unexpected tickets after " + stage);
        for (var pos : List.of(A, B, OLD, NEW)) {
            var saved = stamp(Path.of(LEDGER), pos);
            var marker = level.getBlockEntity(pos).getPersistentData().getUUID(MARK);
            boolean split = mixed && (pos.equals(OLD) || pos.equals(NEW));
            h.assertTrue(saved.equals(marker) == !split, "saved identity mismatch at " + stage);
        }
        LogUtils.getLogger().info("AF_GOV flush {} saved=4 remaining=0", stage);
    }

    private static void write(GameTestHelper h) throws IOException {
        var root = profile("observeWrite");
        releaseRunner(h);
        var level = h.getLevel();
        var data = SettlementData.fromStorage(level.getDataStorage()).orElseThrow();
        establish(h, data, EAST, A, 375);
        establish(h, data, WEST, B, 625);
        seed(h, OLD, 275, 35);
        h.assertTrue(level.setBlockAndUpdate(NEW, ShelterInlet.BLOCK.get().defaultBlockState())
                && WEST.link(level, OLD, true) && WEST.link(level, NEW, true), "initial assignments");
        expect(h, WEST, 900, B, OLD, NEW);
        flush(h, "first");
        Files.copy(root.resolve(REGION), root.resolve("first.mca"));
        Files.copy(root.resolve(LEDGER), root.resolve("first.dat"));

        h.assertTrue(WEST.link(level, OLD, false) && EAST.link(level, OLD, true), "reassign loaded inlet");
        expect(h, EAST, 650, A, OLD);
        expect(h, WEST, 625, B, NEW);
        flush(h, "middle");
        Files.copy(root.resolve(LEDGER), root.resolve("middle.dat"));

        // Remove only the empty original. The stocked inlet at OLD stays in place.
        h.assertTrue(level.setBlockAndUpdate(NEW, Blocks.AIR.defaultBlockState())
                && WEST.link(level, NEW, false), "release removed original");
        seed(h, NEW, 425, 45);
        h.assertTrue(EAST.link(level, NEW, true), "replacement assignment");
        expect(h, EAST, 1075, A, OLD, NEW);
        expect(h, WEST, 625, B);
        flush(h, "last");
        h.assertTrue(!stamp(root.resolve("first.dat"), OLD).equals(stamp(root.resolve("middle.dat"), OLD))
                && !stamp(root.resolve("middle.dat"), NEW).equals(stamp(root.resolve(LEDGER), NEW)),
                "distinct machine links");
        LogUtils.getLogger().info("AF_GOV PASS observeWrite checkpoints=3 reassigned=275 replacement=425");
    }

    static void physical(GameTestHelper h, BlockPos pos, UUID id, int water, int energy) {
        var level = h.getLevel();
        var inlet = (ShelterInlet) level.getBlockEntity(pos);
        var tag = inlet.saveWithFullMetadata(level.registryAccess());
        h.assertTrue(inlet.getPersistentData().getUUID(MARK).equals(id)
                && tag.getInt("PureMb") == water && tag.getInt("Charge") == energy
                && inlet.getEnergyStored() == energy, "identity or balance changed");
    }

    static void partial(GameTestHelper h, GovernorInlets.Office office, BlockPos live, int mb, BlockPos stale) {
        var result = office.report(h.getLevel()).orElseThrow();
        h.assertTrue(!result.complete() && result.stores().size() == 2 && result.observedMb() == mb
                && new GovernorSupply.Reading(LIVE, mb).equals(result.stores().get(live))
                && new GovernorSupply.Reading(STALE, 0).equals(result.stores().get(stale)), "split stock exposed");
    }

    private static void read(GameTestHelper h) throws IOException {
        var copy = profile("observeRead");
        var original = copy.resolveSibling("observeWrite");
        var first = stamp(original.resolve("first.dat"), OLD);
        var last = stamp(original.resolve(LEDGER), NEW);
        var ledger = copy.resolve(LEDGER);
        h.assertTrue(mixed && !first.equals(stamp(ledger, OLD)) && !last.equals(stamp(ledger, NEW)),
                "split not applied");
        releaseRunner(h);
        var level = h.getLevel();
        // Explicit fixture loads only. Do not synthesize either identity or reseed stock.
        level.getChunkAt(A);
        level.getChunkAt(B);
        physical(h, OLD, first, 275, 35);
        physical(h, NEW, last, 425, 45);
        conserved(h);
        partial(h, EAST, A, 375, OLD);
        partial(h, WEST, B, 625, NEW);
        for (var office : List.of(EAST, WEST))
            for (var pos : List.of(OLD, NEW))
                h.assertTrue(!office.link(level, pos, false) && !office.link(level, pos, true),
                        "unresolved identity edited");
        flush(h, "mixed");
        for (var pos : List.of(OLD, NEW))
            h.assertTrue(stamp(ledger, pos).equals(stamp(original.resolve("middle.dat"), pos)),
                    "claim rewritten");
        partial(h, EAST, A, 375, OLD);
        partial(h, WEST, B, 625, NEW);
        physical(h, OLD, first, 275, 35);
        physical(h, NEW, last, 425, 45);
        conserved(h);
        LogUtils.getLogger().info("AF_GOV PASS observeRead stale=2 denied=8 live=375+625 excluded=275+425 fe=25+25+35+45");
    }

    static void run(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer, "disposable server only");
        AfterfallConfig.ALPHA2_UTILITIES.set(true);
        AfterfallConfig.ALPHA4_SETTLEMENTS.set(true);
        try {
            if (BalanceCheck.enabled()) BalanceCheck.run(h);
            else if (PartialLinkCheck.enabled()) PartialLinkCheck.run(h);
            else if (CutLinkCheck.enabled()) CutLinkCheck.run(h);
            else switch (System.getProperty("afterfall.waterCheck")) {
                case "observeWrite" -> write(h);
                case "observeRead" -> read(h);
                default -> throw new IllegalStateException("Unexpected profile");
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        h.succeed();
    }
}
