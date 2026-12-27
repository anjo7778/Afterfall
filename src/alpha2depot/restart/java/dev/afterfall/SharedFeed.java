package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/** One server-thread arbiter per exclusive spout. External pipes cannot participate in this protocol. */
final class SharedFeed {
    static final boolean ENABLED = "true".equals(System.getenv("AF_DEPOT_SHARED"));
    private static final BlockPos INLET = DepotRestartGameTest.SPOUT.below(2).north(3);
    private final GameTestHelper h;
    private DepotRestartGameTest.Ports p;
    private IFluidHandler outlet;
    private boolean committing;

    SharedFeed(GameTestHelper h) { this.h = h; }

    // Recheck immediately before every direct transfer. Never promise the held slot during a fill.
    private boolean offer(IFluidHandler from, boolean execute) {
        if (committing || !h.getLevel().getServer().isSameThread()) return false;
        committing = true;
        try {
            if (!p.items().getStackInSlot(0).is(Items.GLASS_BOTTLE)
                    || !p.spout().getFluidInTank(0).isEmpty()) return false;
            for (int slot = 1; slot < p.items().getSlots(); slot++) {
                if (!p.items().getStackInSlot(slot).isEmpty()) continue;
                if (!execute) return FluidStack.matches(FluidUtil.tryFluidTransfer(p.spout(), from, 250, false),
                        ShelterInlet.pure(250));
                return BlockedDepotGameTest.sendDose(h, p.items(), from, p.spout());
            }
            return false;
        } finally {
            committing = false;
        }
    }

    private void audit(int buffered, int exported, int tank, int inlet, int dose) {
        h.assertTrue(FluidStack.matches(outlet.getFluidInTank(0), ShelterInlet.pure(inlet))
                && h.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK, INLET, Direction.WEST)
                        .getEnergyStored() == 0, "Inlet water or charge drift");
        p.audit(10 - buffered - exported, buffered, exported, tank, dose, 10, 2750 - inlet);
    }

    private void race(boolean inletFirst) {
        var first = inletFirst ? outlet : p.source();
        var second = inletFirst ? p.source() : outlet;
        int exported = inletFirst ? 1 : 0;
        int tank = inletFirst ? 250 : 500;
        h.assertTrue(offer(first, false) && offer(second, false), "Expected two valid previews");
        audit(7, exported, tank, 500, 0);
        h.assertTrue(offer(first, true) && !offer(second, true) && !offer(first, true), "Double admission");
        audit(7, exported, 250, inletFirst ? 250 : 500, 250);
        LogUtils.getLogger().info("AF_SHARED one admitted inletFirst={}", inletFirst);
    }

    private void blocked(boolean afterExport) {
        h.assertTrue(!offer(outlet, false) && !offer(p.source(), false)
                && !offer(outlet, true) && !offer(p.source(), true), "Full depot admitted water");
        audit(8, afterExport ? 1 : 0, 250, afterExport ? 250 : 500, 0);
    }

    private void enabled(Runnable action) {
        var flag = AfterfallConfig.ALPHA2_UTILITIES;
        boolean previous = flag.get();
        try {
            flag.set(true);
            action.run();
        } finally {
            flag.set(previous);
        }
    }

    void schedule(String phase) {
        var level = h.getLevel();
        if (phase.equals("block")) level.setBlockAndUpdate(INLET, ShelterInlet.BLOCK.get().defaultBlockState());
        h.runAtTickTime(20, () -> enabled(() -> {
            p = DepotRestartGameTest.ports(h);
            outlet = level.getCapability(Capabilities.FluidHandler.BLOCK, INLET, Direction.DOWN);
            if (!phase.equals("block")) {
                blocked(phase.equals("verify"));
                return;
            }
            var input = level.getCapability(Capabilities.FluidHandler.BLOCK, INLET, Direction.UP);
            var power = level.getCapability(Capabilities.EnergyStorage.BLOCK, INLET, Direction.WEST);
            h.assertTrue(power.receiveEnergy(500, false) == 500 && input.fill(ShelterInlet.pure(500), EXECUTE) == 500
                    && p.source().fill(ShelterInlet.pure(2250), EXECUTE) == 2250
                    && ItemHandlerHelper.insertItem(p.items(), new ItemStack(Items.GLASS_BOTTLE, 10), false)
                            .isEmpty(), "Initial stock");
            audit(0, 0, 2250, 500, 0);
        }));
        if (phase.equals("block")) {
            for (int i = 0; i < 7; i++) {
                int n = i;
                h.runAtTickTime(40 + i * 80, () -> enabled(() -> {
                    audit(n, 0, 2250 - n * 250, 500, 0);
                    h.assertTrue(offer(p.source(), true), "Priming failed");
                }));
            }
            h.runAtTickTime(600, () -> enabled(() -> race(false)));
        } else if (phase.equals("release")) {
            h.runAtTickTime(120, () -> enabled(() -> {
                blocked(false);
                var bottle = p.items().extractItem(1, 1, false);
                h.assertTrue(WaterRigGameTest.pureBottle(bottle)
                        && ItemHandlerHelper.insertItem(p.barrel(), bottle, false).isEmpty(), "Export failed");
                race(true);
            }));
        }
        h.runAtTickTime(phase.equals("block") ? 800 : 300, () -> {
            enabled(() -> blocked(!phase.equals("block")));
            LogUtils.getLogger().info("AF_SHARED PASS {} volume=2750 containers=10 drops=0", phase);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
