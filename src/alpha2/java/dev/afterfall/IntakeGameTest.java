package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.neoforge.WaterFluids;
import com.thirstwastaken2.platform.ThirstComponents;
import com.thirstwastaken2.purity.WaterPurity;
import com.thirstwastaken2.purity.WaterQuality;
import java.util.function.Consumer;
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
        // Preserve the original three-block lift and 16 RPM. A pump directly above the
        // source keeps the dry suction pipe and its stored volume out of the delivery path.
        boolean dry = Boolean.getBoolean("afterfall.dryIntake");
        var motor = pool.above(dry ? 1 : 3).east();
        var drive = WaterRig.state("create:creative_motor")
                .setValue(BlockStateProperties.FACING, dry ? Direction.UP : Direction.DOWN);
        world.setBlockAndUpdate(pool.above(3), WaterRig.state("create:fluid_tank"));
        var pump = WaterRig.state("create:mechanical_pump").setValue(BlockStateProperties.FACING, Direction.UP);
        var cog = WaterRig.state("create:cogwheel").setValue(BlockStateProperties.AXIS, Direction.Axis.Y);
        world.setBlockAndUpdate(pool.above(2), pump);
        world.setBlockAndUpdate(pool.above(2).east(), cog);
        world.setBlockAndUpdate(pool.above(), dry ? WaterRig.verticalPipe() : pump);
        if (!dry) world.setBlockAndUpdate(pool.above().east(), cog);
        LogUtils.getLogger().info("AF_INTAKE layout={}", dry ? "dry" : "tandem");
        verifyDraws(h, pool, "AF_INTAKE", on ->
                world.setBlockAndUpdate(motor, on ? drive : Blocks.AIR.defaultBlockState()));
    }

    static void verifyDraws(GameTestHelper h, BlockPos pool, String marker, Consumer<Boolean> drive) {
        var world = h.getLevel();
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
                LogUtils.getLogger().info("{} tick={} source={} expected={} tank={} quality={}", marker,
                        tick, wet, quality, fluid.getAmount(), actual);
                if (tick == 40 || tick == 580) {
                    h.assertTrue(wet && fluid.isEmpty(), "uphill transfer without power");
                    drive.accept(true);
                    return;
                }
                h.assertTrue(world.getFluidState(pool).isEmpty() && fluid.getAmount() == 1000
                        && WaterFluids.isWater(fluid) && quality.equals(actual), "source depletion or grade mismatch");
                if (tick == 420 || tick == 940) {
                    drive.accept(false);
                    var drawn = tank.drain(1000, EXECUTE);
                    h.assertTrue(drawn.getAmount() == 1000 && WaterFluids.isWater(drawn)
                            && drawn.has(ThirstComponents.WATER_PURITY) && quality.equals(WaterFluids.quality(drawn))
                            && tank.drain(1, EXECUTE).isEmpty(), "raw draw mismatch");
                }
                if (tick == 420) {
                    world.setBlockAndUpdate(pool, source);
                    h.assertTrue(quality.equals(WaterPurity.sampleAt(world, pool)), "source quality changed");
                }
                if (tick == 940) {
                    LogUtils.getLogger().info("{} PASS two finite sources, 2000 mB total", marker);
                    h.succeed();
                }
            });
        }
    }
}
