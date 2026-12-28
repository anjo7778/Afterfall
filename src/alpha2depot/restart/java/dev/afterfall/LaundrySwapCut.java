package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;

/** One hosted crash. Feed, its reservation, standby and evacuated stock share a chunk.
 * The last flushed checkpoint has no feed. A new filled feed exists only in RAM at the halt. */
final class LaundrySwapCut {
    static final boolean ENABLED = "true".equals(System.getenv("AF_SWAP_CUT"));

    private static void gap(GameTestHelper h, LaundryCut rig) {
        var level = h.getLevel();
        h.assertTrue(level.isEmptyBlock(rig.feed), "Expected evacuated gap");
        for (var side : new Direction[]{null, Direction.UP, Direction.DOWN, Direction.NORTH,
                Direction.SOUTH, Direction.WEST, Direction.EAST})
            h.assertTrue(level.getCapability(Capabilities.FluidHandler.BLOCK, rig.feed, side) == null,
                    "Missing tank supplied port");
        var ledger = (BarrelBlockEntity) level.getBlockEntity(rig.feed.below());
        h.assertTrue(ledger.getPersistentData().hasUUID(LaundrySwap.ID)
                && ItemStack.matches(ledger.getItem(0), rig.order(false))
                && ItemStack.matches(rig.barrel().getItem(1), rig.order(false)), "Reservation lost");
        h.assertTrue(rig.stock(LaundrySwap.EVACUATED, ShelterInlet.pure(500))
                && rig.stock(LaundrySwap.STANDBY, ShelterInlet.pure(500))
                && rig.stock(rig.outlet, rig.marked("GREY", 300)), "Gap balance");
    }

    static void checkpoint(GameTestHelper h, LaundryCut rig) {
        h.assertTrue("github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
                && "true".equals(System.getenv("GITHUB_ACTIONS")), "Hosted only");
        gap(h, rig);
        if (LaundryCross.ENABLED) LaundryCross.plan(h, rig);
        // halt skips ServerStoppingEvent. Do not seed the next batch with old fixture tickets.
        var level = h.getLevel();
        for (long ticket : level.getForcedChunks().toLongArray()) {
            var pos = new net.minecraft.world.level.ChunkPos(ticket);
            level.setChunkForced(pos.x, pos.z, false);
        }
        h.assertTrue(level.getForcedChunks().isEmpty(), "Temporary fixture tickets");
        LaundryCut.flush(h);
    }

    static void halt(GameTestHelper h, LaundryCut rig) {
        h.assertTrue("github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
                && "true".equals(System.getenv("GITHUB_ACTIONS")), "Hosted only");
        h.assertTrue(h.getLevel().getChunkAt(rig.feed).isUnsaved(), "Replacement already flushed");
        if (LaundryCross.ENABLED) LaundryCross.interrupt(h, rig);
        System.err.println("AF_SWAP_CUT stale=7 replacement=500 evacuated=500 exit=86");
        System.err.flush();
        Runtime.getRuntime().halt(86);
    }

    static void restore(GameTestHelper h, LaundryCut rig) {
        gap(h, rig);
        LogUtils.getLogger().info("AF_SWAP_CUT gap feed=absent evacuated=500 standby=500 grey=300 held=1");
        LaundrySwap.install(h, rig, null);
        LaundrySwap.audit(h, rig, true);
        h.assertTrue(!h.getLevel().getBlockState(rig.feed).is(Blocks.AIR), "Lost replacement");
    }
}
