package dev.afterfall;

import java.util.concurrent.locks.LockSupport;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The suspected cause of the failure in crash pass 12, without any Afterfall code. The trials mark a chunk as clean so
 * that the next save skips it. Minecraft works off light changes later and then marks the chunk as changed again.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class LateLightGameTest {
    private LateLightGameTest() {}

    /** The fault: a barrel was placed, its chunk marked clean, and the light update comes afterwards. */
    @GameTest(template = "dispatch", skyAccess = true)
    @PrefixGameTestTemplate(false)
    public static void lateLightMarksACleanChunkAsChanged(GameTestHelper helper) {
        var pos = place(helper, Blocks.BARREL);
        var chunk = helper.getLevel().getChunkAt(pos);
        chunk.setUnsaved(false);
        settle(helper, pos);
        helper.assertTrue(sky(helper, pos) == 0, "light was not updated");
        helper.assertTrue(chunk.isUnsaved(), "the light update left the chunk clean");
        helper.succeed();
    }

    /** The remedy for the fixture: work off the light first, then mark the chunk as clean. */
    @GameTest(template = "dispatch", skyAccess = true)
    @PrefixGameTestTemplate(false)
    public static void settledLightLeavesACleanChunkAlone(GameTestHelper helper) {
        var pos = place(helper, Blocks.BARREL);
        settle(helper, pos);
        staysClean(helper, pos);
        helper.succeed();
    }

    /** Why only the barrel's chunk was written: a chest does not change the light. */
    @GameTest(template = "dispatch", skyAccess = true)
    @PrefixGameTestTemplate(false)
    public static void aChestCausesNoLateLight(GameTestHelper helper) {
        staysClean(helper, place(helper, Blocks.CHEST));
        helper.succeed();
    }

    private static void staysClean(GameTestHelper helper, BlockPos pos) {
        var chunk = helper.getLevel().getChunkAt(pos);
        helper.assertTrue(chunk.isUnsaved(), "placing the block did not change the chunk");
        chunk.setUnsaved(false);
        settle(helper, pos);
        helper.assertTrue(!chunk.isUnsaved(), "the chunk was marked as changed again");
    }

    /** Places the block under open sky, with nothing left over from other tests in the same chunk. */
    private static BlockPos place(GameTestHelper helper, Block block) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        // Well inside the template: Minecraft surrounds every test area with barriers.
        var pos = helper.absolutePos(new BlockPos(4, 2, 4));
        settle(helper, pos);
        helper.assertTrue(helper.getLevel().isEmptyBlock(pos) && sky(helper, pos) == 15, "needs air under open sky");
        helper.getLevel().setBlockAndUpdate(pos, block.defaultBlockState());
        return pos;
    }

    private static int sky(GameTestHelper helper, BlockPos pos) {
        return helper.getLevel().getBrightness(LightLayer.SKY, pos);
    }

    private static void settle(GameTestHelper helper, BlockPos pos) {
        helper.assertTrue(settle(helper.getLevel(), pos), "light did not settle");
    }

    /** Runs the light changes queued for this chunk and their follow-up on the server thread, without a tick. */
    private static boolean settle(ServerLevel level, BlockPos pos) {
        var chunks = level.getChunkSource();
        var done = chunks.getLightEngine().waitForPendingTasks(pos.getX() >> 4, pos.getZ() >> 4);
        for (int i = 0; i < 5000 && !done.isDone(); i++) {
            // Polling is what starts the light thread. It reports back through the same queue.
            while (chunks.pollTask()) {}
            LockSupport.parkNanos(1_000_000);
        }
        while (chunks.pollTask()) {}
        return done.isDone();
    }
}
