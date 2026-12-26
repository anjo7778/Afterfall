package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class HydroGameTest {
    private HydroGameTest() {}

    static void waterWheels(GameTestHelper h, BlockPos generator) {
        var level = h.getLevel();
        var wheel = WaterRig.state("create:water_wheel").setValue(BlockStateProperties.FACING, Direction.SOUTH);
        var wall = Blocks.GLASS.defaultBlockState();
        // A covered-bottom trough above three coaxial wheels. Flow goes west to east.
        for (int z = 1; z <= 5; z++) {
            for (int x = -2; x <= 2; x++) {
                var p = generator.offset(x, 1, z);
                if (z == 1 || z == 5 || Math.abs(x) == 2) {
                    level.setBlockAndUpdate(p, wall);
                } else {
                    level.setBlockAndUpdate(p.below(), x == 0 ? wheel : wall);
                }
            }
        }
        for (int z = 2; z <= 4; z++) {
            level.setBlockAndUpdate(generator.offset(-1, 1, z), Blocks.WATER.defaultBlockState());
        }
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 3800)
    public static void hydroelectricService(GameTestHelper h) {
        var level = h.getLevel();
        for (var recipe : new String[]{"create:crafting/kinetics/water_wheel", "create:crafting/kinetics/shaft",
                "createaddition:mechanical_crafting/alternator"}) {
            h.assertTrue(level.getRecipeManager().byKey(ResourceLocation.parse(recipe)).isPresent(), recipe);
        }
        var assembly = new PhysicalCrafting(h, h.absolutePos(new BlockPos(1, 26, 1)));
        assembly.start();
        var generator = h.absolutePos(new BlockPos(1, 16, 1));
        var base = generator.west();
        var shaft = WaterRig.state("create:shaft").setValue(BlockStateProperties.AXIS, Direction.Axis.Z);
        waterWheels(h, generator);
        h.runAtTickTime(3300, () -> assembly.install(generator));
        var meter = new MunicipalWater();
        var home = District.at(base.getX(), base.getZ());
        for (int tick : new int[]{100, 120, 140, 160, 240, 260, 280, 300, 400}) {
            h.runAtTickTime(3300 + tick, () -> {
                var inlet = (ShelterInlet) level.getBlockEntity(base);
                var power = level.getCapability(Capabilities.EnergyStorage.BLOCK, base, Direction.EAST);
                var source = level.getCapability(Capabilities.EnergyStorage.BLOCK, generator, Direction.WEST);
                var water = level.getCapability(Capabilities.FluidHandler.BLOCK, base, Direction.DOWN);
                int fe = power.getEnergyStored();
                int buffer = source.getEnergyStored();
                int stored = water.getFluidInTank(0).getAmount();
                int spent = MunicipalWater.RESERVE - meter.remaining(home);
                LogUtils.getLogger().info("AF_HYDRO tick={} buffer={} FE={} stored={} spent={}",
                        tick, buffer, fe, stored, spent);
                h.assertTrue(stored == spent && buffer == 0, "unexpected ledger or buffer");
                // One tick of shaft startup, then 11 FE/t at the pinned defaults.
                int prior = tick >= 240 ? 429 : 0;
                if (tick == 100 || tick == 240) {
                    h.assertTrue(spent == prior, "reserve changed while disconnected");
                    h.assertTrue(fe == 0 && meter.transfer(home, District.Stage.OPEN, inlet) == 0,
                            "shaft disconnected but service charged");
                    level.setBlockAndUpdate(generator.south(), shaft);
                }
                if (tick == 120 || tick == 260) {
                    h.assertTrue(spent == prior && fe == 209 && meter.transfer(home, District.Stage.OPEN, inlet) == fe
                            && power.getEnergyStored() == 0, "powered draw mismatch");
                }
                if (tick == 140 || tick == 280) {
                    h.assertTrue(spent == prior + 209 && fe == 220, "wrong loaded generation rate");
                    level.setBlockAndUpdate(generator.south(), Blocks.AIR.defaultBlockState());
                }
                if (tick == 160 || tick == 300) {
                    h.assertTrue(spent == prior + 209 && fe == 220 && meter.transfer(home, District.Stage.OPEN, inlet) == fe
                            && power.getEnergyStored() == 0 && meter.transfer(home, District.Stage.OPEN, inlet) == 0,
                            "outage debit mismatch");
                }
                if (tick == 400) {
                    h.assertTrue(fe == 0 && spent == 858 && FluidStack.matches(water.drain(1000, EXECUTE),
                            ShelterInlet.pure(spent)) && water.drain(1, EXECUTE).isEmpty(), "reserve mismatch");
                    LogUtils.getLogger().info("AF_HYDRO PASS {} FE consumed, {} mB delivered", spent, stored);
                    h.succeed();
                }
            });
        }
    }
}
