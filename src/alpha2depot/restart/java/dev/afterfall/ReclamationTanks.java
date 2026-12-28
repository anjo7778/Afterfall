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
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** Closed synthetic tanks only. Deliberately retain a pure grade to challenge exact-component checks. */
final class ReclamationTanks {
    enum Stage { GREY, RECLAIMED, RESIDUAL, FINAL, CONTROL }
    private static final BlockPos INLET = new BlockPos(264, 72, 13);
    private final GameTestHelper h;
    private final BlockPos sharedReturn;
    ReclamationTanks(GameTestHelper helper) { this(helper, null); }
    ReclamationTanks(GameTestHelper helper, BlockPos sharedReturn) {
        h = helper;
        this.sharedReturn = sharedReturn;
    }

    private static FluidStack marked(Stage stage, int amount) {
        var fluid = ShelterInlet.pure(amount);
        var marker = new CompoundTag();
        marker.putString("afterfall_trial_stage", stage.name());
        fluid.set(DataComponents.CUSTOM_DATA, CustomData.of(marker));
        return fluid;
    }

    private IFluidHandler port(BlockPos pos) {
        var p = h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.UP);
        h.assertTrue(p != null && p.getTanks() == 1, "Missing tank " + pos);
        return p;
    }

    BlockPos pos(int row, int i) {
        if (sharedReturn != null && row == 0 && i == 0) return sharedReturn;
        return new BlockPos(258 + 3 * i, 72, 3 + 5 * row);
    }
    private IFluidHandler tank(int row, int i) { return port(pos(row, i)); }

    void fill(int row, int i, Stage stage, int n) {
        h.assertTrue(tank(row, i).fill(marked(stage, n), EXECUTE) == n, "Unexpected refusal " + i);
    }

    private void drain(int row, int i, Stage stage, int n) {
        var requested = marked(stage, n);
        var actual = tank(row, i).drain(requested, EXECUTE);
        h.assertTrue(actual.getAmount() == n && FluidStack.isSameFluidSameComponents(actual, requested), "Drain mismatch");
    }

    boolean process(int row, int source, int n) {
        if (n <= 0 || n > 1000 || (source != 0 && source != 2)) return false;
        var input = source == 0 ? Stage.GREY : Stage.RESIDUAL;
        var reject = source == 0 ? Stage.RESIDUAL : Stage.FINAL;
        int recovered = source == 0 ? n * 9 / 10 : n / 2;
        int waste = n - recovered;
        if (tank(row, source).drain(marked(input, n), SIMULATE).getAmount() != n
                || (recovered > 0 && tank(row, 1).fill(marked(Stage.RECLAIMED, recovered), SIMULATE) != recovered)
                || tank(row, source == 0 ? 2 : 3).fill(marked(reject, waste), SIMULATE) != waste) return false;
        drain(row, source, input, n);
        if (recovered > 0) fill(row, 1, Stage.RECLAIMED, recovered);
        fill(row, source == 0 ? 2 : 3, reject, waste);
        return true;
    }

    void stock(int row, int i, Stage stage, int amount) {
        var p = tank(row, i);
        var actual = p.getFluidInTank(0);
        if (amount == 0) {
            h.assertTrue(actual.isEmpty(), "Unexpected remainder " + i);
            return;
        }
        h.assertTrue(actual.getAmount() == amount && FluidStack.isSameFluidSameComponents(actual, marked(stage, amount)),
                "Changed identity or volume " + row + "/" + i + " got " + actual);
        h.assertTrue(p.fill(ShelterInlet.pure(1), SIMULATE) == 0, "Dilution allowed");
        if (stage == Stage.FINAL) {
            for (var input : new Stage[]{Stage.GREY, Stage.RESIDUAL})
                h.assertTrue(p.drain(marked(input, 1), EXECUTE).isEmpty(), "Reclassified concentrate");
            h.assertTrue(p.getFluidInTank(0).getAmount() == amount, "Concentrate lost");
        }
        for (var other : Stage.values()) if (other != stage)
            h.assertTrue(p.fill(marked(other, 1), SIMULATE) == 0, "Stage mixing allowed");
    }

    private void audit(int row, boolean done) {
        int extra = row == 0 ? 50 : 49;
        stock(row, 0, Stage.GREY, 0);
        stock(row, 1, Stage.RECLAIMED, done ? 900 + extra : 900);
        stock(row, 2, Stage.RESIDUAL, done ? 0 : 100);
        stock(row, 3, done ? Stage.FINAL : Stage.CONTROL, done ? 100 - extra : 7);
        stock(row, 4, Stage.CONTROL, done ? 7 : 0);
        h.assertTrue(!process(row, 3, 1) && !process(row, 0, 1), "Unexpected reprocessing");
        if (done) h.assertTrue(!process(row, 2, 1), "Repeated pass");
    }

    private void potable() {
        stock(2, 0, Stage.GREY, 19);
        var input = port(INLET);
        var power = h.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK, INLET, Direction.WEST);
        h.assertTrue(power.getEnergyStored() == 100 && input.fill(ShelterInlet.pure(50), SIMULATE) == 50,
                "Inactive clean-water control");
        for (var stage : Stage.values()) {
            h.assertTrue(input.fill(marked(stage, 50), SIMULATE) == 0 && input.fill(marked(stage, 50), EXECUTE) == 0,
                    "Accepted " + stage);
        }
        h.assertTrue(input.getFluidInTank(0).isEmpty() && power.getEnergyStored() == 100, "Contaminated inlet or FE debit");
    }

    void run(String phase) {
        var flag = AfterfallConfig.ALPHA2_UTILITIES;
        boolean previous = flag.get();
        flag.set(true);
        var level = h.getLevel();
        if (phase.equals("block")) {
            level.setBlockAndUpdate(INLET, ShelterInlet.BLOCK.get().defaultBlockState());
            level.setBlockAndUpdate(pos(2, 0), WaterRig.state("create:fluid_tank"));
            fill(2, 0, Stage.GREY, 19);
            h.assertTrue(level.getCapability(Capabilities.EnergyStorage.BLOCK, INLET, Direction.WEST)
                    .receiveEnergy(100, false) == 100, "Unpowered control");
            for (int row = 0; row < 2; row++) for (int i = 0; i < 5; i++)
                level.setBlockAndUpdate(pos(row, i), WaterRig.state("create:fluid_tank"));
        }
        h.runAtTickTime(100, () -> {
            potable();
            for (int row = 0; row < 2; row++) {
                switch (phase) {
                    case "block" -> {
                        fill(row, 0, Stage.GREY, 1000);
                        fill(row, 3, Stage.CONTROL, 7);
                        stock(row, 0, Stage.GREY, 1000);
                        h.assertTrue(process(row, 0, 1000), "Primary failed");
                        h.assertTrue(!process(row, 2, 100), "Blocked waste accepted");
                        audit(row, false);
                    }
                    case "release" -> {
                        audit(row, false);
                        h.assertTrue(!process(row, 2, 100), "Blockage forgotten");
                        audit(row, false);
                        drain(row, 3, Stage.CONTROL, 7);
                        fill(row, 4, Stage.CONTROL, 7);
                        if (row == 0) h.assertTrue(process(row, 2, 100), "Secondary failed");
                        else h.assertTrue(process(row, 2, 37) && process(row, 2, 63), "Split failed");
                    }
                    case "verify" -> audit(row, true);
                    default -> throw new IllegalArgumentException(phase);
                }
            }
        });
        h.runAtTickTime(940, () -> {
            potable();
            boolean done = !phase.equals("block");
            for (int row = 0; row < 2; row++) audit(row, done);
            LogUtils.getLogger().info("AF_RECLAIM PASS {} whole={} split={} control=14 greyWitness=19 FE=100 potable=0",
                    phase, done ? "950+50" : "900+100", done ? "949+51" : "900+100");
            flag.set(previous);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}