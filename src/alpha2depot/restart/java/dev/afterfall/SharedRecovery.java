package dev.afterfall;

import static dev.afterfall.ReclamationTanks.Stage.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/** Closed, single-threaded fixture. The shared return is the recovery unit's input tank. */
final class SharedRecovery {
    private static final BlockPos BIN = new BlockPos(264, 72, 8), FEED = BIN.west(4),
            RETURN = BIN.east(4), SPARE = BIN.south(3);
    private final GameTestHelper h;
    private final LaundryReturn laundry;
    private final ShowerMeter shower;
    private final SharedWater shared;
    private final ReclamationTanks unit;

    SharedRecovery(GameTestHelper h) {
        this.h = h;
        laundry = new LaundryReturn(h);
        shower = new ShowerMeter(h);
        shared = new SharedWater(h);
        unit = new ReclamationTanks(h, RETURN);
    }

    private BarrelBlockEntity spare() {
        return (BarrelBlockEntity) h.getLevel().getBlockEntity(SPARE);
    }

    private void audit(int batches, boolean washed) {
        shared.audit(1000 - 350 * batches, 8000, washed);
        unit.stock(0, 0, GREY, 8000);
        if (ResidualLimit.ENABLED) ResidualLimit.audit(unit, batches, 0);
        else {
            unit.stock(0, 1, RECLAIMED, 8000);
            unit.stock(0, 2, RESIDUAL, 28 * batches);
            unit.stock(0, 3, RECLAIMED, 252 * batches);
        }
        for (int i = 0; i < spare().getContainerSize(); i++) {
            var expected = i == 0 ? LaundryReturn.tunic(batches == 0 || (batches == 1 && washed)) : ItemStack.EMPTY;
            h.assertTrue(ItemStack.matches(spare().getItem(i), expected), "Spare inventory mismatch");
        }
        h.assertTrue(!unit.process(0, 0, 280), "Recovery repeated against full output");
    }

    private void blocked(boolean washFirst, int batches) {
        if (washFirst) h.assertTrue(!laundry.wash(FEED), "Wash bypassed blockage");
        h.assertTrue(!shower.interval(FEED), "Shower bypassed blockage");
        if (!washFirst) h.assertTrue(!laundry.wash(FEED), "Wash bypassed blockage");
        audit(batches, false);
    }

    private void export(int amount) {
        var from = laundry.tank(unit.pos(0, ResidualLimit.ENABLED ? 2 : 1));
        var to = laundry.tank(unit.pos(0, 3));
        var sample = from.drain(amount, SIMULATE);
        h.assertTrue(sample.getAmount() == amount && to.fill(sample, SIMULATE) == amount, "Export blocked");
        boolean cut = ResidualCut.ENABLED && amount == 1 && "settle".equals(System.getProperty("afterfall.depotBoot"));
        if (cut) ResidualCut.checkpoint(h);
        var moved = from.drain(sample, EXECUTE);
        if (cut) ResidualCut.interrupt(h, unit, moved);
        h.assertTrue(moved.getAmount() == amount && to.fill(moved, EXECUTE) == amount, "Export mismatch");
    }

    private void release(boolean washFirst, int batches) {
        blocked(washFirst, batches);
        export(ResidualLimit.ENABLED ? 27 : 251);
        h.assertTrue(!unit.process(0, 0, 280), "Partial output accepted");
        if (ResidualLimit.ENABLED) {
            ResidualLimit.audit(unit, batches, 27);
            h.assertTrue(!laundry.wash(FEED) && !shower.interval(FEED), "Partial release charged consumer");
        } else {
            unit.stock(0, 1, RECLAIMED, 7749);
            unit.stock(0, 2, RESIDUAL, 28 * batches);
            unit.stock(0, 3, RECLAIMED, 252 * batches + 251);
        }
        shared.audit(1000 - 350 * batches, 8000, false);
        complete(washFirst, batches);
    }

    private void complete(boolean washFirst, int batches) {
        export(1);
        h.assertTrue(unit.process(0, 0, 280), "Recovery refused exact capacity");
        shared.audit(1000 - 350 * batches, 7720, false);
        if (washFirst) h.assertTrue(laundry.wash(FEED), "Laundry first failed");
        h.assertTrue(shower.interval(FEED), "Shower failed");
        if (!washFirst) h.assertTrue(laundry.wash(FEED), "Laundry second failed");
        audit(batches + 1, true);
    }

    void run(String phase) {
        var level = h.getLevel();
        if (phase.equals("block")) {
            for (var p : new BlockPos[]{BIN, SPARE}) level.setBlockAndUpdate(p, Blocks.BARREL.defaultBlockState());
            for (var p : new BlockPos[]{FEED, RETURN, unit.pos(0, 1), unit.pos(0, 2), unit.pos(0, 3)})
                level.setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
            laundry.barrel().setItem(0, LaundryReturn.tunic(true));
            laundry.barrel().setItem(1, new ItemStack(Items.STRING, 13));
            laundry.barrel().setChanged();
            spare().setItem(0, LaundryReturn.tunic(true));
            spare().setChanged();
        }
        h.runAtTickTime(100, () -> {
            switch (phase) {
                case "block" -> {
                    laundry.put(FEED, ShelterInlet.pure(1000));
                    laundry.put(RETURN, LaundryReturn.grey(8000));
                    if (ResidualLimit.ENABLED) unit.fill(0, 2, RESIDUAL, 8000);
                    else unit.fill(0, 1, RECLAIMED, 8000);
                    audit(0, false);
                    blocked(true, 0);
                }
                case "settle" -> {
                    audit(0, false);
                    release(false, 0);
                }
                case "release" -> {
                    if (ResidualCut.ENABLED) {
                        ResidualCut.partial(h, unit, shared);
                        h.assertTrue(!laundry.wash(FEED) && !shower.interval(FEED), "Charge after interrupted export");
                        complete(false, 0);
                        break;
                    }
                    audit(1, true);
                    var finished = laundry.barrel().removeItemNoUpdate(0);
                    laundry.barrel().setItem(0, spare().removeItemNoUpdate(0));
                    spare().setItem(0, finished);
                    spare().setChanged();
                    laundry.barrel().setChanged();
                    release(true, 1);
                }
                case "verify" -> audit(ResidualCut.ENABLED ? 1 : 2, true);
                default -> throw new IllegalArgumentException(phase);
            }
        });
        h.runAtTickTime(940, () -> {
            int n = phase.equals("block") ? 0 : (ResidualCut.ENABLED || phase.equals("settle")) ? 1 : 2;
            h.assertTrue(!shower.interval(FEED) && !laundry.wash(FEED), "Extra draw");
            audit(n, n > 0);
            if (ResidualLimit.ENABLED) {
                LogUtils.getLogger().info("AF_RESIDUAL_LIMIT PASS {} clean={} exported={} reclaimed={}", phase,
                        laundry.tank(FEED).getFluidInTank(0).getAmount(), laundry.tank(unit.pos(0, 3)).getFluidInTank(0).getAmount(),
                        laundry.tank(unit.pos(0, 1)).getFluidInTank(0).getAmount());
            } else {
                LogUtils.getLogger().info("AF_SHARED_RECOVERY PASS {} clean={} exported={} residual={}", phase,
                        laundry.tank(FEED).getFluidInTank(0).getAmount(), laundry.tank(unit.pos(0, 3)).getFluidInTank(0).getAmount(),
                        laundry.tank(unit.pos(0, 2)).getFluidInTank(0).getAmount());
            }
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
