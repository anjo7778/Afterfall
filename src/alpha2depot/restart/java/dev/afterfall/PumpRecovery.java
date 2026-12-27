package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/** The only intervention after the shortage is to power the previously installed pump. */
final class PumpRecovery {
    static final boolean ENABLED = "true".equals(System.getenv("AF_DEPOT_PUMP"));

    static void install(ServerLevel level, BlockPos depot) {
        var pump = depot.above(3);
        level.setBlockAndUpdate(pump, WaterRig.state("create:mechanical_pump")
                .setValue(BlockStateProperties.FACING, Direction.DOWN));
        level.setBlockAndUpdate(pump.east(), WaterRig.state("create:cogwheel")
                .setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
        new WaterRig(level, depot).motor(3, false);
    }

    private boolean returned;
    private boolean active;
    private boolean finished;

    void schedule(GameTestHelper h, DepotRestartGameTest.Ports[] handles) {
        h.runAtTickTime(120, () -> {
            var p = handles[0];
            p.audit(2, 0, 0, 125, 125, 2, 250);
            h.assertTrue(SpoutInterruption.processingTicks(p) == -1, "Spout still processing before drive");
            new WaterRig(h.getLevel(), DepotRestartGameTest.SPOUT.below(2)).motor(3, true);
        });
        for (int tick = 121; tick < 360; tick++) {
            int sample = tick;
            h.runAtTickTime(tick, () -> observe(handles[0], sample));
        }
        h.runAtTickTime(360, () -> {
            var p = handles[0];
            h.assertTrue(returned && active && finished, "Stalled pump or spout: tank="
                    + p.source().getFluidInTank(0).getAmount() + " spout=" + p.spout().getFluidInTank(0).getAmount()
                    + " timer=" + SpoutInterruption.processingTicks(p));
            // Conversion and the long no-retry interval must complete before the one collection.
            p.audit(1, 1, 0, 0, 0, 2, 250);
            if (AutoCollection.ENABLED) {
                AutoCollection.release(p);
                return;
            }
            var result = p.items().extractItem(1, 1, false);
            h.assertTrue(result.getCount() == 1 && WaterRigGameTest.pureBottle(result)
                    && ItemHandlerHelper.insertItem(p.barrel(), result, false).isEmpty(), "Missing Pure output");
            p.audit(1, 0, 1, 0, 0, 2, 250);
        });
        if (AutoCollection.ENABLED) AutoCollection.schedule(h, handles);
        h.runAtTickTime(460, () -> {
            handles[0].audit(1, 0, 1, 0, 0, 2, 250);
            LogUtils.getLogger().info("AF_PUMP_RECOVERY PASS");
            DepotRestartGameTest.finish(h, "resume");
        });
    }

    private void observe(DepotRestartGameTest.Ports p, int tick) {
        int reserve = p.source().getFluidInTank(0).getAmount();
        int dose = p.spout().getFluidInTank(0).getAmount();
        int timer = SpoutInterruption.processingTicks(p);
        if (finished) {
            p.h().assertTrue(reserve == 0 && dose == 0 && timer <= 5, "Repeated conversion");
            return;
        }
        if (!returned && dose == 250) {
            p.audit(2, 0, 0, 0, 250, 2, 250);
            returned = true;
            LogUtils.getLogger().info("AF_PUMP_RECOVERY returned tick={} timer={}", tick, timer);
        }
        if (returned && !active && timer > 5) {
            active = true;
            LogUtils.getLogger().info("AF_PUMP_RECOVERY resumed tick={} timer={}", tick, timer);
        }
        if (active && dose == 0) {
            p.audit(1, 1, 0, 0, 0, 2, 250);
            finished = true;
            LogUtils.getLogger().info("AF_PUMP_RECOVERY delivered tick={}", tick);
        }
    }
}
