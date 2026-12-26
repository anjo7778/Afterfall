package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.neoforge.WaterFluids;
import com.thirstwastaken2.platform.ThirstComponents;
import com.thirstwastaken2.purity.WaterPurity;
import com.thirstwastaken2.purity.WaterQuality;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class IntakeGameTest {
    private IntakeGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void finiteSurfaceIntake(GameTestHelper h) {
        var world = h.getLevel();
        var pool = h.absolutePos(new BlockPos(1, 2, 1));
        // A single isolated source cannot regenerate from adjacent water.
        for (var face : Direction.values()) {
            if (face != Direction.UP) world.setBlockAndUpdate(pool.relative(face), Blocks.GLASS.defaultBlockState());
        }
        var motor = pool.above().east();
        var drive = WaterRig.state("create:creative_motor").setValue(BlockStateProperties.FACING, Direction.UP);
        world.setBlockAndUpdate(pool.above(3), WaterRig.state("create:fluid_tank"));
        world.setBlockAndUpdate(pool.above(2), WaterRig.state("create:mechanical_pump")
                .setValue(BlockStateProperties.FACING, Direction.UP));
        world.setBlockAndUpdate(pool.above(2).east(), WaterRig.state("create:cogwheel")
                .setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
        world.setBlockAndUpdate(pool.above(), WaterRig.state("create:fluid_pipe")
                .setValue(BlockStateProperties.UP, true).setValue(BlockStateProperties.DOWN, true));
        var tank = world.getCapability(Capabilities.FluidHandler.BLOCK, pool.above(3), Direction.DOWN);
        var source = Blocks.WATER.defaultBlockState();
        world.setBlockAndUpdate(pool, source);
        var quality = WaterPurity.sampleAt(world, pool);
        h.assertTrue(quality instanceof WaterQuality.Fresh, "expected freshwater");
        for (int tick : new int[]{40, 280, 420, 580, 860, 940}) {
            h.runAtTickTime(tick, () -> {
                var fluid = tank.getFluidInTank(0);
                // quality() alone falls back to the configured grade for unmarked water.
                var actual = fluid.has(ThirstComponents.WATER_PURITY) ? WaterFluids.quality(fluid) : null;
                boolean wet = world.getFluidState(pool).isSource();
                LogUtils.getLogger().info("AF_INTAKE tick={} source={} expected={} tank={} quality={}",
                        tick, wet, quality, fluid.getAmount(), actual);
                if (tick == 40 || tick == 580) {
                    h.assertTrue(wet && fluid.isEmpty(), "uphill transfer without power");
                    world.setBlockAndUpdate(motor, drive);
                    return;
                }
                h.assertTrue(world.getFluidState(pool).isEmpty() && fluid.getAmount() == 1000
                        && WaterFluids.isWater(fluid) && quality.equals(actual), "source depletion or grade mismatch");
                if (tick == 420) {
                    world.setBlockAndUpdate(motor, Blocks.AIR.defaultBlockState());
                    h.assertTrue(tank.drain(1000, EXECUTE).getAmount() == 1000, "raw draw");
                    world.setBlockAndUpdate(pool, source);
                    h.assertTrue(quality.equals(WaterPurity.sampleAt(world, pool)), "source quality changed");
                }
                if (tick == 940) {
                    LogUtils.getLogger().info("AF_INTAKE PASS two finite sources, 2000 mB total");
                    h.succeed();
                }
            });
        }
    }
}
