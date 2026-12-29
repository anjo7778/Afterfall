package dev.afterfall;

import static dev.afterfall.OfficeCheck.*;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayer;

/** Server target geometry and denial only. No fake login or change to the native founder predicate. */
final class BlockActionCheck {
    private static final BlockPos FREE = A.east();

    private static void faceSouth(FakePlayer player, BlockPos target) {
        player.moveTo(target.getX() + 0.5, target.getY() + 0.5 - player.getEyeHeight(),
                target.getZ() - 2.5, 0, 0);
    }

    private static void unchanged(GameTestHelper h) {
        expect(h, EAST, 375, A);
        for (var pos : new BlockPos[]{A, FREE}) {
            var tag = h.getLevel().getBlockEntity(pos).saveWithFullMetadata(h.getLevel().registryAccess());
            h.assertTrue(tag.getInt("PureMb") == (pos.equals(A) ? 375 : 0)
                    && tag.getInt("Charge") == (pos.equals(A) ? 25 : 0), "stock or FE changed");
        }
    }

    static void run(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "disposable server only");
        AfterfallConfig.ALPHA2_UTILITIES.set(true);
        AfterfallConfig.ALPHA4_SETTLEMENTS.set(true);
        var phase = System.getProperty("afterfall.waterCheck");
        var data = SettlementData.fromStorage(level.getDataStorage()).orElseThrow();
        var player = new FakePlayer(level, new GameProfile(EAST.founder(), "Observer"));
        h.assertTrue(player.getUUID().equals(EAST.founder()) && level.getPlayerByUUID(player.getUUID()) != player,
                "expected an unregistered synthetic player with the founder ID");
        if ("observeWrite".equals(phase)) {
            establish(h, data, EAST, A, 375);
            h.assertTrue(level.setBlockAndUpdate(FREE, ShelterInlet.BLOCK.get().defaultBlockState()), "free inlet");
            faceSouth(player, A);
            h.assertTrue(GovernorInlets.targets(player, A) && player.canInteractWithBlock(FREE, 0)
                    && !GovernorInlets.targets(player, FREE), "requested neighbor was not the hit");
            level.setBlockAndUpdate(A.north(), Blocks.STONE.defaultBlockState());
            h.assertTrue(player.canInteractWithBlock(A, 0) && !GovernorInlets.targets(player, A),
                    "obstructed target accepted");
            level.setBlockAndUpdate(A.north(), Blocks.AIR.defaultBlockState());
            h.assertTrue(GovernorInlets.targets(player, A) && GovernorInlets.report(player).isEmpty()
                    && !GovernorInlets.link(player, A, false), "synthetic identity read or unlinked");
            faceSouth(player, FREE);
            h.assertTrue(GovernorInlets.targets(player, FREE) && !GovernorInlets.link(player, FREE, true),
                    "synthetic identity linked a reachable free inlet");
            unchanged(h);
            LogUtils.getLogger().info("AF_GOV PASS observeWrite hit=verified adjacent=denied occluded=denied synthetic=denied");
        } else {
            h.assertTrue("observeRead".equals(phase), "phase");
            level.getChunkAt(A);
            unchanged(h);
            // Put the eye inside the loaded chunk, looking across its south boundary.
            var target = A.south(8);
            var edge = new ChunkPos(target);
            faceSouth(player, target);
            h.assertTrue(player.canInteractWithBlock(target, 0)
                    && level.getChunkSource().getChunkNow(edge.x, edge.z) == null, "expected unloaded ray");
            h.assertTrue(!GovernorInlets.targets(player, target) && !GovernorInlets.link(player, target, true)
                    && level.getChunkSource().getChunkNow(edge.x, edge.z) == null
                    && !level.getForcedChunks().contains(edge.toLong()), "ray woke neighbor");
            unchanged(h);
            LogUtils.getLogger().info("AF_GOV PASS observeRead unloadedRay=denied assignments=1 stored=375 fe=25");
        }
        h.succeed();
    }
}
