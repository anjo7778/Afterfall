package dev.afterfall;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;

/** Fault injection limited to the runner's disposable overworld. The grant file is never rewound. */
final class LaundryOlder {
    static final boolean ENABLED = "true".equals(System.getenv("AF_OLDER_FENCE"));
    private static final String STEP = "TrialPickupStep";

    private static boolean persisted(ServerLevel level, BlockPos p, String step) {
        var entry = LaundryReplay.entry(level, p);
        if (!step.equals(entry.getString(STEP))) return false;
        var file = level.getServer().getWorldPath(LevelResource.ROOT).resolve("data/afterfall_trial_pair_grants.dat");
        try {
            var grants = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()).getCompound("data").getCompound("Grants");
            return entry.equals(grants.getCompound(Long.toString(p.asLong())));
        } catch (IOException ex) {
            return false;
        }
    }

    static void advance(GameTestHelper h, BlockPos p, String step) {
        var level = h.getLevel();
        var entry = LaundryReplay.entry(level, p);
        h.assertTrue("spent".equals(entry.getString("Status"))
                && ("prepared".equals(step) ? !entry.contains(STEP)
                : "entered".equals(step) && persisted(level, p, "prepared")), "Invalid stage transition");
        entry.putString(STEP, step);
        LaundryReplay.book(level).setDirty();
        LaundryCut.flush(h);
        h.assertTrue(persisted(level, p, step), "Grant checkpoint failed");
    }

    static void snapshot(GameTestHelper h) {
        var level = h.getLevel();
        var file = level.getServer().getWorldPath(LevelResource.ROOT).resolve("data/afterfall_trial_pickup_fence.dat");
        var copy = Path.of(System.getenv("RUNNER_TEMP"), "depot-restart", "older-fence.dat");
        try {
            Files.copy(file, copy);
            h.assertTrue(Files.mismatch(file, copy) == -1L, "Snapshot mismatch");
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot isolate old journal", ex);
        }
    }

    static boolean eligible(ServerLevel level, BlockPos p) {
        return LaundryFence.beforePickup(level, p) && persisted(level, p, "prepared");
    }

    static void mismatch(GameTestHelper h, BlockPos p) {
        var level = h.getLevel();
        h.assertTrue(LaundryFence.beforePickup(level, p) && persisted(level, p, "entered")
                && !eligible(level, p), "Stale journal did not challenge the old predicate");
    }
}
