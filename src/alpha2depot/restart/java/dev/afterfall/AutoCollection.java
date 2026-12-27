package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.filtering.FilteringBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;

/** No extraction or insertion by the fixture. Only release the output's redstone lock. */
final class AutoCollection {
    static final boolean ENABLED = "true".equals(System.getenv("AF_DEPOT_COLLECT"));
    private static final BlockPos CHUTE = DepotRestartGameTest.SPOUT.below(3);

    static void install(ServerLevel level) {
        level.setBlockAndUpdate(CHUTE, WaterRig.state("create:smart_chute"));
        var filter = BlockEntityBehaviour.get(level, CHUTE, FilteringBehaviour.TYPE);
        filter.setFilter(ThirstWasTaken2.pureBottle());
        level.setBlockAndUpdate(CHUTE.east(), Blocks.REDSTONE_BLOCK.defaultBlockState());
    }

    private static int contents(DepotRestartGameTest.Ports p) {
        var inventory = p.h().getLevel().getCapability(Capabilities.ItemHandler.BLOCK, CHUTE, Direction.DOWN);
        p.h().assertTrue(inventory != null && inventory.getSlots() == 1, "Missing smart chute");
        return p.count(inventory, 0);
    }

    static void check(DepotRestartGameTest.Ports p, boolean locked) {
        var level = p.h().getLevel();
        p.h().assertTrue(level.getBlockState(CHUTE).getValue(BlockStateProperties.POWERED) == locked
                && contents(p) == 0, "Wrong output lock or residual chute stock");
    }

    static void release(DepotRestartGameTest.Ports p) {
        check(p, true);
        p.h().getLevel().removeBlock(CHUTE.east(), false);
    }

    static void schedule(GameTestHelper h, DepotRestartGameTest.Ports[] handles) {
        boolean[] transit = {false};
        boolean[] arrived = {false};
        for (int tick = 361; tick < 460; tick++) {
            int sample = tick;
            h.runAtTickTime(tick, () -> {
                var p = handles[0];
                int moving = contents(p);
                int stored = p.count(p.barrel(), 0);
                int waiting = p.count(p.items(), 1);
                h.assertTrue(waiting + moving + stored == 1 && (!arrived[0] || stored == 1)
                        && (!transit[0] || waiting == 0), "Lost, duplicated or returned bottle");
                if (moving == 1) transit[0] = true;
                if (stored == 1 && !arrived[0]) {
                    h.assertTrue(transit[0], "Skipped chute");
                    p.audit(1, 0, 1, 0, 0, 2, 250);
                    arrived[0] = true;
                    LogUtils.getLogger().info("AF_COLLECTION arrived tick={}", sample);
                }
                if (sample == 459) {
                    h.assertTrue(arrived[0], "No automatic collection");
                    check(p, false);
                    LogUtils.getLogger().info("AF_COLLECTION PASS");
                }
            });
        }
    }
}
