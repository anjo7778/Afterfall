package dev.afterfall;

import java.util.List;
import java.util.UUID;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;

/** One controlled swap. The separate standby and evacuated stocks are never used to settle the order. */
final class LaundrySwap {
    static final boolean ENABLED = "true".equals(System.getenv("AF_WASH_SWAP"));
    static final String ID = "TrialLaundryTank";
    static final BlockPos STANDBY = (LaundryCross.ENABLED ? LaundryPort.FEED.east(16) : LaundryPort.FEED).north(4);
    static final BlockPos EVACUATED = LaundryPort.FEED.south(4);

    private static void bind(LaundryPort port) {
        var id = UUID.randomUUID();
        port.entity.getPersistentData().putUUID(ID, id);
        port.entity.setChanged();
        var ledger = port.world.getBlockEntity(port.entity.getBlockPos().below());
        ledger.getPersistentData().putUUID(ID, id);
        ledger.setChanged();
    }

    static boolean bound(LaundryPort port) {
        if (!port.present()) return false;
        var tank = port.entity.getPersistentData();
        var ledger = port.world.getBlockEntity(port.entity.getBlockPos().below());
        if (ledger == null || !ledger.getPersistentData().hasUUID(ID) || !tank.hasUUID(ID)) return false;
        return tank.getUUID(ID).equals(ledger.getPersistentData().getUUID(ID));
    }

    private static void stale(GameTestHelper h, List<LaundryPort> ports) {
        int count = 0;
        for (var p : ports) {
            if (!p.entity.getBlockPos().equals(LaundryPort.FEED)) continue;
            count++;
            h.assertTrue(!p.present() && p.getFluidInTank(0).isEmpty() && p.getTankCapacity(0) == 0,
                    "Retired feed exposed");
            for (var mode : FluidAction.values())
                h.assertTrue(p.fill(ShelterInlet.pure(1), mode) == 0 && p.drain(1, mode).isEmpty()
                        && p.drain(ShelterInlet.pure(1), mode).isEmpty(), "Retired transfer");
        }
        h.assertTrue(count == 7, "Missing cached side");
    }

    static void audit(GameTestHelper h, LaundryCut rig, boolean swapped) {
        var feed = (LaundryPort) rig.tank(rig.feed);
        var outlet = (LaundryPort) rig.tank(rig.outlet);
        h.assertTrue(bound(feed) == !swapped && bound(outlet), "Identity mismatch");
        h.assertTrue(feed.token(rig.order(false)) && outlet.token(rig.order(false)), "Missing reservations");
        if (swapped) {
            h.assertTrue(feed.entity.getPersistentData().hasUUID(ID), "Replacement identity missing");
            h.assertTrue(!LaundryPort.owner(rig) && !LaundryPort.owner(rig), "Inherited old order");
        }
        LaundryPort.probe(h, LaundryPort.ports(h), true);
        rig.audit(0, false);
        h.assertTrue(rig.stock(swapped ? EVACUATED : STANDBY, ShelterInlet.pure(500))
                && rig.tank(swapped ? STANDBY : EVACUATED).getFluidInTank(0).isEmpty(), "Reserve mismatch");
    }

    static void install(GameTestHelper h, LaundryCut rig, LaundryPort old) {
        var level = h.getLevel();
        level.setBlockAndUpdate(rig.feed, WaterRig.state("create:fluid_tank"));
        var fresh = (LaundryPort) rig.tank(rig.feed);
        h.assertTrue((old == null || fresh.entity != old.entity) && !bound(fresh) && !LaundryPort.owner(rig), "Unknown feed");
        fresh.entity.getPersistentData().putUUID(ID, LaundryCross.ENABLED ? LaundryCross.target(h, rig) : UUID.randomUUID());
        fresh.entity.setChanged();
        var supply = LaundryCross.ENABLED ? LaundryCross.debit(h, rig) : rig.tank(STANDBY).drain(ShelterInlet.pure(500), FluidAction.EXECUTE);
        h.assertTrue(fresh.original.fill(supply, FluidAction.EXECUTE) == 500, "Replacement fill");
        if (LaundryCross.ENABLED) LaundryCross.claim(h, rig);
    }

    static void run(GameTestHelper h, String phase) {
        var level = h.getLevel();
        var rig = new LaundryCut(h, 0);
        boolean seed = phase.equals("block");
        rig.open(seed);
        if (seed) {
            for (var p : new BlockPos[]{rig.feed, rig.outlet})
                level.setBlockAndUpdate(p.below(), Blocks.BARREL.defaultBlockState());
            for (var p : new BlockPos[]{STANDBY, EVACUATED})
                level.setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
        }
        h.runAtTickTime(100, () -> {
            if (seed) {
                for (var p : new BlockPos[]{rig.feed, rig.outlet}) {
                    LaundryPort.mark(level, p, new ItemStack(Items.LIME_DYE));
                    bind((LaundryPort) rig.tank(p));
                }
                rig.reserve();
                LaundryCross.seed(rig, STANDBY, ShelterInlet.pure(500));
                for (var p : new BlockPos[]{rig.feed, rig.outlet}) LaundryPort.mark(level, p, rig.order(false));
            }
            if (LaundryCross.ENABLED && !seed) {
                if (LaundryAck.ENABLED) LaundryAck.run(h, rig, phase);
                else LaundryCross.check(h, rig, phase.equals("release"));
                return;
            }
            if (LaundrySwapCut.ENABLED && phase.equals("release")) {
                LaundrySwapCut.restore(h, rig);
                return;
            }
            audit(h, rig, phase.equals("verify"));
            if (!(LaundrySwapCut.ENABLED ? seed : phase.equals("release"))) return;
            var cached = LaundryPort.ports(h);
            var old = (LaundryPort) rig.tank(rig.feed);
            var saved = old.original.drain(ShelterInlet.pure(500), FluidAction.EXECUTE);
            h.assertTrue(saved.getAmount() == 500 && old.original.getFluidInTank(0).isEmpty(), "Short evacuation");
            LaundryCross.seed(rig, EVACUATED, saved);
            level.setBlockAndUpdate(rig.feed, Blocks.AIR.defaultBlockState());
            if (LaundrySwapCut.ENABLED) LaundrySwapCut.checkpoint(h, rig);
            install(h, rig, old);
            stale(h, cached);
            audit(h, rig, true);
            if (LaundrySwapCut.ENABLED) LaundrySwapCut.halt(h, rig);
        });
        h.runAtTickTime(940, () -> {
            audit(h, rig, !seed);
            LogUtils.getLogger().info("AF_WASH_SWAP PASS {} clean=1000 grey=300 washes=0 held=1", phase);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
