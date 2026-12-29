package dev.afterfall;

import java.nio.file.Path;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.storage.LevelResource;

/** Faults are confined to the release copy of the hosted split checkpoint. */
final class ResidualFault {
    static final boolean ENABLED = "true".equals(System.getenv("AF_RESIDUAL_FAULT"));

    static void inject(GameTestHelper h, BlockPos p, boolean missing) {
        var level = h.getLevel();
        var server = level.getServer();
        var root = Path.of(System.getenv("RUNNER_TEMP"), "depot-restart", "release", "world");
        if (!ENABLED || !ResidualAck.ENABLED || !"release".equals(System.getProperty("afterfall.depotBoot"))
                || !"true".equals(System.getenv("GITHUB_ACTIONS"))
                || !"github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
                || !(server instanceof GameTestServer) || level != server.overworld()
                || !root.isAbsolute() || !server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().equals(root.normalize()))
            throw new IllegalStateException("Expected disposable release world");
        h.assertTrue(ResidualAck.matches(h, p, "pending"), "Missing positive authorization control");
        var book = level.getBlockEntity(p.north(2));
        var record = book.getPersistentData();
        if (missing) {
            for (var key : java.util.Set.copyOf(record.getAllKeys())) record.remove(key);
        } else {
            // Numeric conversion alone would still match this exact small packed position.
            record.putDouble("TrialTo", p.asLong());
        }
        book.setChanged();
    }

    static void check(GameTestHelper h, BlockPos p, boolean missing) {
        var level = h.getLevel();
        var record = level.getBlockEntity(p.north(2)).getPersistentData();
        if (missing) h.assertTrue(record.isEmpty(), "Missing record recreated");
        else {
            var expected = level.getBlockEntity(p).getPersistentData().copy();
            expected.putBoolean(ResidualSplit.DONE, false);
            expected.putString("TrialState", "pending");
            expected.putDouble("TrialTo", p.asLong());
            h.assertTrue(record.equals(expected) && record.contains("TrialTo", Tag.TAG_DOUBLE)
                    && record.getLong("TrialTo") == p.asLong(), "Invalid corruption witness");
        }
        h.assertTrue(!ResidualAck.matches(h, p, "pending"), "Unsafe grant recognized");
    }
}
