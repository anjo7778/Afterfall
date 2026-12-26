package dev.afterfall;

import static dev.afterfall.WaterRigGameTest.offerBottle;
import static dev.afterfall.WaterRigGameTest.pureBottle;
import static dev.afterfall.WaterRigGameTest.takeOne;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.neoforge.WaterFluids;
import com.thirstwastaken2.purity.WaterQuality;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class FilterGradeGameTest {
    private FilterGradeGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 340)
    public static void mixedLine(GameTestHelper h) {
        var world = h.getLevel();
        var pos = h.absolutePos(new BlockPos(1, 2, 1));
        world.setBlockAndUpdate(pos, WaterRig.state("thirstwastaken2:sand_filter"));
        world.setBlockAndUpdate(pos.east(), WaterRig.state("thirstwastaken2:sand_filter"));
        world.setBlockAndUpdate(pos.west(), WaterRig.state("create:fluid_tank"));
        world.setBlockAndUpdate(pos.south(), ShelterInlet.BLOCK.get().defaultBlockState());
        world.setBlockAndUpdate(pos.north(), WaterRig.state("create:depot"));
        world.setBlockAndUpdate(pos.north().above(2), WaterRig.state("create:spout"));
        var first = world.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.UP);
        var firstOut = world.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN);
        var second = world.getCapability(Capabilities.FluidHandler.BLOCK, pos.east(), Direction.UP);
        var secondOut = world.getCapability(Capabilities.FluidHandler.BLOCK, pos.east(), Direction.DOWN);
        var quarantine = world.getCapability(Capabilities.FluidHandler.BLOCK, pos.west(), Direction.UP);
        var inlet = world.getCapability(Capabilities.FluidHandler.BLOCK, pos.south(), Direction.UP);
        var outlet = world.getCapability(Capabilities.FluidHandler.BLOCK, pos.south(), Direction.DOWN);
        var energy = world.getCapability(Capabilities.EnergyStorage.BLOCK, pos.south(), Direction.EAST);
        var spout = world.getCapability(Capabilities.FluidHandler.BLOCK, pos.north().above(2), Direction.UP);
        var depot = world.getCapability(Capabilities.ItemHandler.BLOCK, pos.north(), Direction.UP);
        var salt = sample(WaterQuality.SALT);
        h.assertTrue(energy.receiveEnergy(500, false) == 500, "power");
        h.assertTrue(first.fill(sample(WaterQuality.fresh(0)), EXECUTE) == 250
                && first.fill(salt, EXECUTE) == 0, "mixed filter input");
        h.runAtTickTime(45, () -> {
            h.assertTrue(FluidUtil.tryFluidTransfer(inlet, firstOut, 250, true).isEmpty()
                    && FluidStack.matches(firstOut.getFluidInTank(0), sample(WaterQuality.fresh(1))),
                    "grade 1 should remain upstream");
            h.assertTrue(first.fill(salt, EXECUTE) == 250, "salt fixture");
        });
        h.runAtTickTime(90, () -> {
            h.assertTrue(FluidStack.matches(first.getFluidInTank(0), salt)
                    && FluidStack.matches(FluidUtil.tryFluidTransfer(second, firstOut, 250, true),
                            sample(WaterQuality.fresh(1))), "blocked output changed either batch");
        });
        h.runAtTickTime(135, () -> {
            h.assertTrue(FluidUtil.tryFluidTransfer(inlet, firstOut, 250, true).isEmpty()
                    && FluidUtil.tryFluidTransfer(inlet, secondOut, 250, true).isEmpty()
                    && energy.getEnergyStored() == 500 && outlet.getFluidInTank(0).isEmpty(),
                    "unsafe transfer or early charge");
            h.assertTrue(FluidStack.matches(FluidUtil.tryFluidTransfer(quarantine, firstOut, 250, true), salt),
                    "sand changed saltwater or diversion lost stock");
            h.assertTrue(FluidStack.matches(FluidUtil.tryFluidTransfer(first, secondOut, 250, true),
                    sample(WaterQuality.fresh(2))), "wrong second grade");
        });
        h.runAtTickTime(180, () -> {
            var pure = sample(WaterQuality.fresh(3));
            h.assertTrue(FluidStack.matches(FluidUtil.tryFluidTransfer(inlet, firstOut, 250, true), pure)
                    && FluidStack.matches(FluidUtil.tryFluidTransfer(spout, outlet, 250, true), pure),
                    "third pass to Spout");
            offerBottle(h, depot);
        });
        h.runAtTickTime(280, () -> {
            h.assertTrue(pureBottle(takeOne(depot)) && FluidStack.matches(quarantine.getFluidInTank(0), salt)
                    && energy.getEnergyStored() == 250, "wrong product, salt reserve or FE");
            for (var port : java.util.List.of(first, firstOut, second, secondOut, outlet, spout)) {
                h.assertTrue(port.getFluidInTank(0).isEmpty(), "unexpected residual fluid");
            }
            LogUtils.getLogger().info("AF_GRADES PASS 0->1->2->3 bottle=250 salt=250 FE=250");
            h.succeed();
        });
    }

    private static FluidStack sample(WaterQuality quality) {
        return WaterFluids.stamp(new FluidStack(Fluids.WATER, 250), quality);
    }
}
