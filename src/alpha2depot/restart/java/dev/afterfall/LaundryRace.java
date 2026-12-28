package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.fluids.FluidStack;

/** Test-only receipts stored in the same chunks as their tanks. The external ports remain open.
 * Each dedicated lane has one preassigned order. No reliance on the fault type during recovery. */
final class LaundryRace {
    private final LaundryCut rig;
    private final GameTestHelper h;
    private final BlockPos reserve;

    LaundryRace(GameTestHelper h, int n) {
        this.h = h;
        rig = new LaundryCut(h, n);
        reserve = rig.bin.north(4);
    }

    private BarrelBlockEntity journal(BlockPos tank) {
        return (BarrelBlockEntity) h.getLevel().getBlockEntity(tank.below());
    }

    private ItemStack slip(BlockPos tank, boolean applied) {
        var paper = new ItemStack(Items.PAPER);
        paper.set(DataComponents.CUSTOM_NAME, Component.literal("Wash-" + rig.lane
                + (tank.equals(rig.feed) ? "-feed" : "-return") + (applied ? "-applied" : "-locked")));
        return paper;
    }

    private void record(BlockPos pos, boolean applied) {
        journal(pos).setItem(0, slip(pos, applied));
        journal(pos).setChanged();
    }

    private boolean recorded(BlockPos pos, boolean applied) {
        return h.getLevel().hasChunkAt(pos) && journal(pos) != null
                && ItemStack.matches(journal(pos).getItem(0), slip(pos, applied));
    }

    private void open(boolean seed) {
        rig.open(seed);
        if (!seed) return;
        h.getLevel().setBlockAndUpdate(reserve, WaterRig.state("create:fluid_tank"));
        for (var p : new BlockPos[]{rig.feed, rig.outlet})
            h.getLevel().setBlockAndUpdate(p.below(), Blocks.BARREL.defaultBlockState());
    }

    private void seed() {
        rig.reserve();
        if (rig.lane == 1) rig.fill(reserve, rig.marked("GREY", 200));
        if (rig.lane == 2) rig.fill(reserve, ShelterInlet.pure(250));
    }

    // A managed utility must re-read the reservation at execution, even with an earlier quote.
    private boolean available(BlockPos pos) {
        return h.getLevel().hasChunkAt(pos) && journal(pos) != null && journal(pos).getItem(0).isEmpty();
    }

    private boolean compete(BlockPos pos) {
        if (!available(pos)) return false;
        if (pos.equals(rig.feed)) return !rig.tank(pos).drain(250, EXECUTE).isEmpty();
        return rig.tank(pos).fill(rig.marked("GREY", 200), EXECUTE) > 0;
    }

    private void locked() {
        h.assertTrue(!compete(rig.feed) && !compete(rig.outlet), "Managed access while reserved");
    }

    private boolean valid(BlockPos p, FluidStack before, FluidStack after) {
        return (recorded(p, false) && rig.stock(p, before)) || (recorded(p, true) && rig.stock(p, after));
    }

    private boolean complete() {
        if (!valid(rig.feed, ShelterInlet.pure(500), ShelterInlet.pure(250))
                || !valid(rig.outlet, rig.marked("GREY", 300), rig.marked("GREY", 500))) return false;
        if (!rig.reconcile()) return false;
        record(rig.feed, true);
        record(rig.outlet, true);
        return true;
    }

    private void move(BlockPos from, BlockPos to, FluidStack amount) {
        var transfer = rig.tank(from).drain(amount, EXECUTE);
        h.assertTrue(transfer.getAmount() == amount.getAmount()
                && FluidStack.isSameFluidSameComponents(transfer, amount), "Bypass short");
        rig.fill(to, transfer);
    }

    private void interfere() {
        locked();
        switch (rig.lane) {
            case 0 -> move(rig.feed, reserve, ShelterInlet.pure(250));
            case 1 -> move(reserve, rig.outlet, rig.marked("GREY", 200));
            case 2 -> {
                var debit = rig.tank(rig.feed).drain(ShelterInlet.pure(250), EXECUTE);
                h.assertTrue(debit.getAmount() == 250 && rig.stock(rig.feed, ShelterInlet.pure(250)), "Debit");
                rig.fill(reserve.east(4), debit);
                record(rig.feed, true);
                move(reserve, rig.feed, ShelterInlet.pure(250));
            }
            case 3 -> { }
            default -> throw new IllegalArgumentException();
        }
    }

    private void check(boolean released) {
        locked();
        boolean washed = released && rig.lane == 3;
        rig.audit(switch (rig.lane) {
            case 0 -> 1;
            case 1 -> 2;
            default -> washed ? 7 : 0;
        }, washed);
        h.assertTrue(recorded(rig.feed, washed || rig.lane == 2) && recorded(rig.outlet, washed), "Receipt");
        h.assertTrue(rig.lane == 0 ? rig.stock(reserve, ShelterInlet.pure(250))
                : rig.tank(reserve).getFluidInTank(0).isEmpty(), "Competing balance");
        if (rig.lane == 2) h.assertTrue(rig.stock(reserve.east(4), ShelterInlet.pure(250)), "Escrow");
    }

    static void run(GameTestHelper h, String phase) {
        boolean seed = phase.equals("block");
        var tests = new LaundryRace[4];
        for (int i = 0; i < tests.length; i++) {
            tests[i] = new LaundryRace(h, i);
            tests[i].open(seed);
        }
        if (seed) h.getLevel().setBlockAndUpdate(tests[2].reserve.east(4), WaterRig.state("create:fluid_tank"));
        h.runAtTickTime(100, () -> {
            if (seed) {
                for (var t : tests) {
                    t.seed();
                    h.assertTrue(t.available(t.rig.feed) && t.available(t.rig.outlet), "Initial quote");
                    t.record(t.rig.feed, false);
                    t.record(t.rig.outlet, false);
                }
                LaundryCut.flush(h);
                for (var t : tests) t.interfere();
            }
            for (var t : tests) {
                t.check(phase.equals("verify"));
                boolean admitted = phase.equals("release") && t.rig.lane == 3;
                if (!seed || t.rig.lane != 3) {
                    h.assertTrue(t.complete() == admitted, "Unexpected wash " + t.rig.lane);
                    h.assertTrue(!t.complete(), "Replay");
                }
            }
            if (phase.equals("release")) {
                LaundryCut.flush(h);
                var control = tests[3].rig;
                control.barrel().setItem(1, control.order(true));
                control.barrel().setChanged();
            }
        });
        h.runAtTickTime(940, () -> {
            for (var t : tests) t.check(!seed);
            LogUtils.getLogger().info("AF_WASH_RACE PASS {} held=3 washes={} escrow=250", phase, seed ? 0 : 1);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
