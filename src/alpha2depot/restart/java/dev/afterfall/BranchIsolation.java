package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** One physical tank with two downward pumps. Local isolation must never stop the other branch. */
final class BranchIsolation {
    private static final BlockPos A = new BlockPos(264, 72, 8);
    private static final BlockPos B = A.east().south();
    private final GameTestHelper h;

    BranchIsolation(GameTestHelper helper) { h = helper; }

    void run(String phase) {
        var flag = AfterfallConfig.ALPHA2_UTILITIES;
        boolean previous = flag.get();
        flag.set(true);
        switch (phase) {
            case "block" -> {
                install();
                h.runAtTickTime(40, () -> {
                    charge(A, 600);
                    charge(B, 600);
                    h.assertTrue(tank(A).fill(ShelterInlet.pure(1500), EXECUTE) == 1500, "Source fill");
                    audit(1500, 0, 0, 600, 600, 0);
                    drive(A, Direction.WEST);
                    drive(B, Direction.EAST);
                });
                h.runAtTickTime(340, () -> audit(900, 0, 600, 600, 0, 0));
                h.runAtTickTime(420, () -> {
                    audit(900, 0, 600, 600, 0, 0);
                    flag.set(previous);
                    DepotRestartGameTest.finish(h, phase);
                });
            }
            case "release" -> {
                h.runAtTickTime(60, () -> {
                    audit(900, 0, 600, 600, 0, 0);
                    var level = h.getLevel();
                    level.setBlockAndUpdate(B.south(), Blocks.REDSTONE_BLOCK.defaultBlockState());
                    charge(B, 300);
                    var outlet = fluid(B);
                    h.assertTrue(FluidStack.matches(outlet.drain(250, EXECUTE), ShelterInlet.pure(250)),
                            "Isolated reserve not drawable");
                    level.removeBlock(A.north(), false);
                });
                h.runAtTickTime(380, () -> audit(300, 600, 350, 0, 300, 250));
                h.runAtTickTime(440, () -> {
                    audit(300, 600, 350, 0, 300, 250);
                    flag.set(previous);
                    DepotRestartGameTest.finish(h, phase);
                });
            }
            case "verify" -> {
                h.runAtTickTime(60, () -> {
                    audit(300, 600, 350, 0, 300, 250);
                    h.getLevel().removeBlock(B.south(), false);
                });
                h.runAtTickTime(320, () -> audit(0, 600, 650, 0, 0, 250));
                h.runAtTickTime(420, () -> {
                    audit(0, 600, 650, 0, 0, 250);
                    flag.set(previous);
                    DepotRestartGameTest.finish(h, phase);
                });
            }
            default -> throw new IllegalArgumentException(phase);
        }
    }

    private void install() {
        var level = h.getLevel();
        for (int y = 2; y <= 3; y++)
            for (int x = 0; x <= 1; x++)
                for (int z = 0; z <= 1; z++)
                    level.setBlockAndUpdate(A.offset(x, y, z), WaterRig.state("create:fluid_tank"));
        for (var pos : new BlockPos[]{A, B}) {
            level.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState());
            level.setBlockAndUpdate(pos.above(), WaterRig.state("create:mechanical_pump")
                    .setValue(BlockStateProperties.FACING, Direction.DOWN));
            level.setBlockAndUpdate(pos.above().relative(pos.equals(A) ? Direction.WEST : Direction.EAST),
                    WaterRig.state("create:cogwheel").setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
        }
        level.setBlockAndUpdate(A.north(), Blocks.REDSTONE_BLOCK.defaultBlockState());
    }

    private void drive(BlockPos pos, Direction side) {
        h.getLevel().setBlockAndUpdate(pos.relative(side), WaterRig.state("create:creative_motor")
                .setValue(BlockStateProperties.FACING, Direction.UP));
    }

    private IFluidHandler fluid(BlockPos pos) {
        return h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN);
    }

    private IFluidHandler tank(BlockPos pos) { return fluid(pos.above(2)); }

    private ShelterInlet inlet(BlockPos pos) { return (ShelterInlet) h.getLevel().getBlockEntity(pos); }

    private void charge(BlockPos pos, int amount) {
        h.assertTrue(inlet(pos).receiveEnergy(amount, false) == amount, "FE rejected");
    }

    private void audit(int reserve, int a, int b, int feA, int feB, int drawn) {
        var left = tank(A).getFluidInTank(0);
        var right = tank(B).getFluidInTank(0);
        var waterA = fluid(A).getFluidInTank(0);
        var waterB = fluid(B).getFluidInTank(0);
        int chargeA = inlet(A).getEnergyStored();
        int chargeB = inlet(B).getEnergyStored();
        boolean closedA = h.getLevel().hasNeighborSignal(A);
        boolean closedB = h.getLevel().hasNeighborSignal(B);
        LogUtils.getLogger().info("AF_BRANCH tank={}/{} water={}/{} fe={}/{} closed={}/{} drawn={}",
                left.getAmount(), right.getAmount(), waterA.getAmount(), waterB.getAmount(),
                chargeA, chargeB, closedA, closedB, drawn);
        h.assertTrue(FluidStack.matches(left, ShelterInlet.pure(reserve)) && FluidStack.matches(left, right)
                && FluidStack.matches(waterA, ShelterInlet.pure(a)) && FluidStack.matches(waterB, ShelterInlet.pure(b))
                && chargeA == feA && chargeB == feB && reserve + a + b + drawn == 1500
                && chargeA + chargeB + a + b + drawn == (drawn == 0 ? 1200 : 1500)
                && closedA == (drawn == 0) && closedB == (drawn > 0 && reserve > 0), "Branch isolation failed");
    }
}
