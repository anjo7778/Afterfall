package dev.afterfall;

import static dev.afterfall.GovernorSupply.Status.*;
import static dev.afterfall.OfficeCheck.*;
import static dev.afterfall.SplitLinkCheck.*;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.IOUtilities;

/** Feed synthetic disputed fields through the native loader, then reopen the native save unchanged. */
final class BalanceCheck {
    private static final BlockPos EMPTY = A.west(), FULL = A.north();
    private static final String BASELINE = "valid-links.dat";

    static boolean enabled() {
        return "github-hosted".equals(System.getenv("AF_BALANCE_RUNNER"));
    }

    private static BlockPos position(int index) {
        return A.offset(1 + index % 4, 0, index / 4);
    }

    private static void damage(CompoundTag tag, int index) {
        String field = index < 4 ? "PureMb" : "Charge";
        switch (index % 4) {
            case 0 -> tag.remove(field);
            case 1 -> tag.putInt(field, -1);
            case 2 -> tag.putInt(field, 1001);
            case 3 -> tag.putLong(field, 42L);
        }
    }

    static void save(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getForcedChunks().isEmpty(), "unexpected forced chunks");
        h.assertTrue(level.getServer().saveEverything(true, true, true), "save failed");
        IOUtilities.waitUntilIOWorkerComplete();
    }

    private static void prepare(GameTestHelper h, Path root) throws IOException {
        var level = h.getLevel();
        var data = SettlementData.fromStorage(level.getDataStorage()).orElseThrow();
        establish(h, data, EAST, A, 375);
        establish(h, data, WEST, B, 625);
        h.assertTrue(level.setBlockAndUpdate(EMPTY, ShelterInlet.BLOCK.get().defaultBlockState())
                && EAST.link(level, EMPTY, true), "link zero");
        seed(h, FULL, 1000, 0);
        h.assertTrue(((ShelterInlet) level.getBlockEntity(FULL)).receiveEnergy(1000, false) == 1000
                && EAST.link(level, FULL, true), "link capacity");
        for (int i = 0; i < 8; i++) {
            seed(h, position(i), 275, 35);
            h.assertTrue(EAST.link(level, position(i), true), "initial link " + i);
        }
        var sample = EAST.report(level).orElseThrow();
        h.assertTrue(sample.complete() && sample.stores().size() == 11 && sample.observedMb() == 3575,
                "intact control total");
        expect(h, WEST, 625, B);
        save(h);
        Files.copy(root.resolve(LEDGER), root.resolve(BASELINE));
        for (int i = 0; i < 8; i++) {
            var inlet = (ShelterInlet) level.getBlockEntity(position(i));
            var tag = inlet.saveWithFullMetadata(level.registryAccess());
            damage(tag, i);
            inlet.loadWithComponents(tag, level.registryAccess());
            inlet.setChanged();
        }
    }

    private static Map<BlockPos, UUID> identities(Path file) throws IOException {
        var data = NbtIo.readCompressed(file, NbtAccounter.create(1048576L)).getCompound("data");
        var ids = new HashMap<BlockPos, UUID>();
        for (var entry : data.getList("Links", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) entry;
            if (ids.put(BlockPos.of(row.getLong("Pos")), row.getUUID("Link")) != null)
                throw new IOException("Duplicate control position");
        }
        if (ids.size() != 12) throw new IOException("Incomplete baseline");
        return ids;
    }

    private static void check(GameTestHelper h, Map<BlockPos, UUID> ids) {
        var level = h.getLevel();
        var sample = EAST.report(level).orElseThrow();
        h.assertTrue(!sample.complete() && sample.stores().size() == 11 && sample.observedMb() == 1375
                && new GovernorSupply.Reading(LIVE, 0).equals(sample.stores().get(EMPTY))
                && new GovernorSupply.Reading(LIVE, 1000).equals(sample.stores().get(FULL))
                && new GovernorSupply.Reading(LIVE, 375).equals(sample.stores().get(A)), "control readings");
        expect(h, WEST, 625, B);
        conserved(h);
        for (var pos : List.of(EMPTY, FULL, A, B)) {
            int amount = pos.equals(EMPTY) ? 0 : pos.equals(FULL) ? 1000 : pos.equals(A) ? 375 : 625;
            physical(h, pos, ids.get(pos), amount, pos.equals(EMPTY) || pos.equals(FULL) ? amount : 25);
        }
        for (int i = 0; i < 8; i++) {
            var pos = position(i);
            var inlet = (ShelterInlet) level.getBlockEntity(pos);
            h.assertTrue(new GovernorSupply.Reading(UNKNOWN, 0).equals(sample.stores().get(pos))
                    && ids.get(pos).equals(inlet.getPersistentData().getUUID(MARK)), "disputed reading " + i);
            var port = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN);
            h.assertTrue(port != null && port.getFluidInTank(0).isEmpty() && !inlet.canReceive()
                    && !inlet.canExtract() && !WEST.link(level, pos, true), "available disputed inlet " + i);
            var expected = new CompoundTag();
            expected.putInt("PureMb", 275);
            expected.putInt("Charge", 35);
            damage(expected, i);
            var saved = inlet.saveWithFullMetadata(level.registryAccess());
            for (var field : List.of("PureMb", "Charge"))
                h.assertTrue(Objects.equals(saved.get(field), expected.get(field)), "rewritten " + field + " " + i);
            if (i < 4) h.assertTrue(inlet.getEnergyStored() == 35, "intact FE lost");
        }
        h.assertTrue(level.getForcedChunks().isEmpty(), "forced chunk");
    }

    static boolean detached(GameTestHelper h) {
        for (var pos : List.of(A, B))
            if (h.getLevel().getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null) return false;
        return h.getLevel().getForcedChunks().isEmpty();
    }

    static void run(GameTestHelper h) throws IOException {
        if ("true".equals(System.getenv("AF_PORT_ATTEMPTS"))) {
            BalanceTransferCheck.run(h);
            return;
        }
        var phase = System.getProperty("afterfall.waterCheck");
        boolean write = "observeWrite".equals(phase);
        h.assertTrue(write || "observeRead".equals(phase), "unexpected phase");
        var root = profile(phase);
        releaseRunner(h);
        if (write) prepare(h, root);
        else {
            var level = h.getLevel();
            h.assertTrue(detached(h), "initial chunk loaded");
            for (var office : List.of(EAST, WEST)) {
                var sample = office.report(level).orElseThrow();
                h.assertTrue(!sample.complete() && sample.observedMb() == 0
                        && sample.stores().size() == (office == EAST ? 11 : 1)
                        && sample.stores().values().stream().allMatch(row -> row.status() == UNLOADED)
                        && detached(h), "detached report loaded stock");
            }
            level.getChunkAt(A);
            level.getChunkAt(B);
        }
        var baseline = root.resolveSibling("observeWrite").resolve(BASELINE);
        var ids = identities(baseline);
        check(h, ids);
        save(h);
        check(h, ids);
        h.assertTrue(Files.mismatch(baseline, root.resolve(LEDGER)) == -1, "assignments changed");
        LogUtils.getLogger().info("AF_GOV PASS {} unknown=8 controls=4 live=1375+625 raw=preserved tickets=0", phase);
    }
}
