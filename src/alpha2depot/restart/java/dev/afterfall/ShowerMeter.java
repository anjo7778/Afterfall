package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** Exclusive tanks, synthetic 100 mB per active interval with 80 mB collected. */
final class ShowerMeter {
    private static final BlockPos FEED = new BlockPos(260, 72, 8), RETURN = FEED.east(8), STOP = FEED.above();
    private final GameTestHelper h;

    ShowerMeter(GameTestHelper h) { this.h = h; }

    private IFluidHandler tank(BlockPos p) {
        var port = h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, p, Direction.UP);
        h.assertTrue(port != null && port.getTanks() == 1, "Missing shower tank");
        return port;
    }

    private static FluidStack grey(int amount) {
        var water = ShelterInlet.pure(amount);
        var tag = new CompoundTag();
        tag.putString("afterfall_trial_stage", "GREY");
        water.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return water;
    }

    private void stock(BlockPos p, FluidStack expected) {
        var actual = tank(p).getFluidInTank(0);
        h.assertTrue(actual.getAmount() == expected.getAmount()
                && FluidStack.isSameFluidSameComponents(actual, expected), "Unexpected shower stock at " + p);
    }

    private boolean interval(BlockPos source) {
        if (h.getLevel().hasNeighborSignal(FEED)) return false;
        var in = tank(source);
        var out = tank(RETURN);
        if (in.drain(ShelterInlet.pure(100), SIMULATE).getAmount() != 100
                || out.fill(grey(80), SIMULATE) != 80) return false;
        var drawn = in.drain(ShelterInlet.pure(100), EXECUTE);
        h.assertTrue(drawn.getAmount() == 100 && FluidStack.isSameFluidSameComponents(drawn, ShelterInlet.pure(100)),
                "Unexpected intake");
        h.assertTrue(out.fill(grey(80), EXECUTE) == 80, "Short grey return");
        return true;
    }

    private void audit(int count) {
        stock(FEED, ShelterInlet.pure(325 - count * 100));
        stock(RETURN, grey(50 + count * 80));
    }

    void run(String phase) {
        var level = h.getLevel();
        boolean first = phase.equals("block"), resume = phase.equals("release");
        if (first) {
            for (var p : new BlockPos[]{FEED, RETURN})
                level.setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
        }
        h.runAtTickTime(100, () -> {
            if (first) {
                h.assertTrue(tank(FEED).fill(ShelterInlet.pure(325), EXECUTE) == 325
                        && tank(RETURN).fill(grey(50), EXECUTE) == 50, "Seed failed");
                audit(0);
                h.assertTrue(interval(FEED), "First interval");
                level.setBlockAndUpdate(STOP, Blocks.REDSTONE_BLOCK.defaultBlockState());
            }
            audit(first || resume ? 1 : 3);
        });
        for (int i = 1; i <= 5; i++) {
            int n = i;
            h.runAtTickTime(100 + 20 * n, () -> {
                if (resume && n == 3) level.removeBlock(STOP, false);
                boolean stopped = first || (resume && n < 3);
                h.assertTrue(level.hasNeighborSignal(FEED) == stopped, "Cutoff state changed");
                h.assertTrue(!interval(RETURN), "Grey supply accepted");
                h.assertTrue(interval(FEED) == (resume && (n == 3 || n == 4)), "Wrong metered interval");
                audit(stopped ? 1 : resume && n == 3 ? 2 : 3);
            });
        }
        h.runAtTickTime(940, () -> {
            audit(first ? 1 : 3);
            LogUtils.getLogger().info("AF_SHOWER PASS {} clean={} grey={} retained={}", phase,
                    tank(FEED).getFluidInTank(0).getAmount(), tank(RETURN).getFluidInTank(0).getAmount(), first ? 20 : 60);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
