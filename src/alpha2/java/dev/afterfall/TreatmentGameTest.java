package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.neoforge.WaterFluids;
import com.thirstwastaken2.platform.ThirstComponents;
import com.thirstwastaken2.purity.WaterPurity;
import com.thirstwastaken2.purity.WaterQuality;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Open intake -> raw storage -> two filters -> metered inlet. No direct filling or fluid transfers. */
@GameTestHolder(Afterfall.MOD_ID)
public final class TreatmentGameTest {
    private TreatmentGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 1400)
    public static void sourceToBottle(GameTestHelper h) {
        var level = h.getLevel();
        var base = h.absolutePos(new BlockPos(1, 2, 1));
        var rig = new WaterRig(level, base);
        var pool = base.above(9);
        level.setBlockAndUpdate(base, ShelterInlet.BLOCK.get().defaultBlockState());
        level.setBlockAndUpdate(base.above(6), WaterRig.state("create:fluid_tank"));
        for (int y : new int[]{2, 4}) {
            level.setBlockAndUpdate(base.above(y), WaterRig.state("thirstwastaken2:sand_filter"));
        }
        for (int y : new int[]{1, 3, 5, 7}) {
            level.setBlockAndUpdate(base.above(y), WaterRig.state("create:mechanical_pump")
                    .setValue(BlockStateProperties.FACING, Direction.DOWN));
            level.setBlockAndUpdate(base.above(y).east(), WaterRig.state("create:cogwheel")
                    .setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
            rig.motor(y, true);
        }
        level.setBlockAndUpdate(base.above(8), WaterRig.state("create:fluid_pipe")
                .setValue(BlockStateProperties.UP, true).setValue(BlockStateProperties.DOWN, true));
        for (var side : Direction.Plane.HORIZONTAL) {
            level.setBlockAndUpdate(pool.relative(side), Blocks.GLASS.defaultBlockState());
        }
        var power = level.getCapability(Capabilities.EnergyStorage.BLOCK, base, Direction.WEST);
        h.assertTrue(power.receiveEnergy(1000, false) == 1000, "initial power");
        level.setBlockAndUpdate(base.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        replenish(h, pool);
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        var seen = new Grades();
        for (int i = 1; i <= 1340; i++) {
            int tick = i;
            h.runAtTickTime(tick, () -> {
                int raw = measure(h, base.above(6), Direction.DOWN, 1);
                int first = measure(h, base.above(4), Direction.UP, 1);
                int middle = measure(h, base.above(4), Direction.DOWN, 2)
                        + measure(h, base.above(2), Direction.UP, 2);
                int pure = measure(h, base.above(2), Direction.DOWN, 3);
                int stored = measure(h, base, Direction.DOWN, 3);
                int fe = power.getEnergyStored();
                seen.raw |= raw + first > 0;
                seen.intermediate |= middle > 0;
                int upstream = raw + first + middle + pure;
                int supplied = tick <= 600 ? 1000 : 2000;
                int drawn = tick <= 1040 ? 0 : 1000;
                int visible = upstream + stored + drawn;
                boolean dry = level.getFluidState(pool).isEmpty();
                if (tick % 100 == 0 || tick == 360 || tick == 1040 || tick == 1340) {
                    LogUtils.getLogger().info("AF_CHAIN tick={} dry={} raw={} input={} grade2={} pure={} inlet={} FE={} drawn={}",
                            tick, dry, raw, first, middle, pure, stored, fe, drawn);
                }
                // The open end can hold a partial bucket while pumping. Require exact totals at rest.
                h.assertTrue(visible <= supplied && stored + fe == (tick > 1040 && tick <= 1100 ? 0 : 1000), "volume gain or power mismatch at " + tick);
                if (tick == 360 || tick == 600 || tick == 1000 || tick == 1040 || tick == 1100 || tick == 1340) {
                    h.assertTrue(dry && visible == supplied, "missing water at " + tick);
                    h.assertTrue(seen.raw && seen.intermediate, "missing grade 1 or 2 observation");
                    int expectedPure = tick == 600 || tick == 1340 ? 0 : 1000;
                    int expectedStored = tick == 360 || tick == 1100 ? 0 : 1000;
                    h.assertTrue(pure == expectedPure && stored == expectedStored,
                            "delivery or backpressure at " + tick);
                }
                if (tick == 360) level.setBlockAndUpdate(base.west(), Blocks.AIR.defaultBlockState());
                if (tick == 600) {
                    seen.raw = seen.intermediate = false;
                    replenish(h, pool);
                }
                if (tick == 1100) h.assertTrue(power.receiveEnergy(1000, false) == 1000, "restored power");
                if (tick == 1040 || tick == 1340) {
                    for (int n = 1; n <= 5; n++) {
                        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.GLASS_BOTTLE));
                        TapGameTest.use(h, player, base);
                        var result = player.getMainHandItem();
                        h.assertTrue(n <= 4 ? WaterRigGameTest.pureBottle(result) : result.is(Items.GLASS_BOTTLE),
                                "invalid bottle " + n);
                        h.assertTrue(measure(h, base, Direction.DOWN, 3) == Math.max(0, 1000 - 250 * n), "wrong debit");
                    }
                    if (tick == 1340) {
                        LogUtils.getLogger().info("AF_CHAIN PASS 2000 mB, 2000 FE, eight Pure bottles");
                        h.succeed();
                    }
                }
            });
        }
    }

    private static final class Grades {
        boolean raw;
        boolean intermediate;
    }

    private static void replenish(GameTestHelper h, BlockPos pool) {
        var level = h.getLevel();
        h.assertTrue(level.getFluidState(pool).isEmpty(), "source still wet");
        level.setBlockAndUpdate(pool, Blocks.WATER.defaultBlockState());
        h.assertTrue(WaterQuality.fresh(1).equals(WaterPurity.sampleAt(level, pool)), "expected grade 1 source");
    }

    private static int measure(GameTestHelper h, BlockPos pos, Direction face, int grade) {
        var port = h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, pos, face);
        var fluid = port.getFluidInTank(0);
        if (fluid.isEmpty()) return 0;
        h.assertTrue(WaterFluids.isWater(fluid) && fluid.has(ThirstComponents.WATER_PURITY)
                && WaterQuality.fresh(grade).equals(WaterFluids.quality(fluid)), "unexpected grade at " + pos);
        return fluid.getAmount();
    }
}
