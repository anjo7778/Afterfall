package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

/** Disposable paired lanes. No player inventory, no export and no consumption of unsafe controls. */
final class ReclamationSpouts {
    private static final String[] TYPES = {"PURE", "GREY", "RECLAIMED", "RESIDUAL", "FINAL"};
    private final GameTestHelper h;
    ReclamationSpouts(GameTestHelper helper) { h = helper; }

    private static FluidStack sample(int type, int amount) {
        var fluid = ShelterInlet.pure(amount);
        if (type != 0) {
            var marker = new CompoundTag();
            marker.putString("afterfall_trial_stage", TYPES[type]);
            fluid.set(DataComponents.CUSTOM_DATA, CustomData.of(marker));
        }
        return fluid;
    }

    private BlockPos depot(int i) { return new BlockPos(258 + 3 * (i % 5), 72, i < 5 ? 3 : 10); }

    private IFluidHandler fluid(BlockPos pos) {
        var p = h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.UP);
        h.assertTrue(p != null && p.getTanks() == 1, "Missing tank " + pos);
        return p;
    }

    private IItemHandler items(int i) {
        var p = h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, depot(i), Direction.UP);
        h.assertTrue(p != null && p.getSlots() == 9, "Missing depot");
        return p;
    }

    private void seed(int i) {
        int type = i % 5;
        var tank = fluid(depot(i).south(2));
        var spout = fluid(depot(i).above(2));
        var depot = items(i);
        h.assertTrue(tank.fill(sample(type, 500), IFluidHandler.FluidAction.EXECUTE) == 500
                && depot.insertItem(0, new ItemStack(Items.GLASS_BOTTLE, 2), false).isEmpty(), "Seed failed");
        if (i < 5) {
            h.assertTrue(FluidStack.matches(FluidUtil.tryFluidTransfer(spout, tank, 250, true), sample(type, 250)),
                    "Dose changed on transfer");
        } else {
            boolean sent = BlockedDepotGameTest.sendDose(h, depot, tank, spout);
            h.assertTrue(sent == (type == 0), "Incorrect dose admission " + TYPES[type]);
        }
        boolean dosed = i < 5 || type == 0;
        h.assertTrue(FluidStack.matches(tank.getFluidInTank(0), sample(type, dosed ? 250 : 500))
                && FluidStack.matches(spout.getFluidInTank(0), dosed ? sample(type, 250) : FluidStack.EMPTY),
                "Pre-fill identity changed " + TYPES[type]);
    }

    private void audit(int i, boolean retry) {
        int type = i % 5;
        var tank = fluid(depot(i).south(2));
        var spout = fluid(depot(i).above(2));
        var depot = items(i);
        boolean guarded = i >= 5;
        boolean blocked = guarded && type != 0;
        if (blocked && retry)
            h.assertTrue(!BlockedDepotGameTest.sendDose(h, depot, tank, spout), "Unsafe retry");
        var glass = depot.getStackInSlot(0);
        int bottles = 0;
        for (int slot = 1; slot < 9; slot++) {
            var result = depot.getStackInSlot(slot);
            if (result.isEmpty()) continue;
            boolean pure = WaterRigGameTest.pureBottle(result);
            boolean marked = result.has(DataComponents.CUSTOM_DATA);
            boolean same = ItemStack.matches(result, items(0).getStackInSlot(1));
            LogUtils.getLogger().info("AF_BOTTLE stage={} guarded={} pure={} custom={} matchesClean={}",
                    TYPES[type], guarded, pure, marked, same);
            h.assertTrue(result.getCount() == 1 && pure && !marked && same, "Review changed provider output");
            bottles++;
        }
        h.assertTrue(bottles == (blocked ? 0 : 1) && glass.is(Items.GLASS_BOTTLE)
                && glass.getCount() + bottles == 2 && spout.getFluidInTank(0).isEmpty()
                && FluidStack.matches(tank.getFluidInTank(0), sample(type, 500 - bottles * 250)),
                "Stock or stage mismatch " + i);
    }

    void run(String phase) {
        var level = h.getLevel();
        if (phase.equals("block")) {
            for (int i = 0; i < 10; i++) {
                var p = depot(i);
                level.setBlockAndUpdate(p, WaterRig.state("create:depot"));
                level.setBlockAndUpdate(p.above(2), WaterRig.state("create:spout"));
                level.setBlockAndUpdate(p.south(2), WaterRig.state("create:fluid_tank"));
            }
            h.runAtTickTime(40, () -> {
                for (int i = 0; i < 10; i++) seed(i);
            });
        }
        for (int tick = 1; tick < 300; tick++) h.runAtTickTime(tick, () ->
                h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(new BlockPos(264, 72, 7))
                        .inflate(9)).isEmpty(), "Dropped bottle"));
        h.runAtTickTime(150, () -> {
            for (int i = 0; i < 10; i++) audit(i, true);
        });
        h.runAtTickTime(300, () -> {
            for (int i = 0; i < 10; i++) audit(i, false);
            LogUtils.getLogger().warn("AF_BOTTLE HAZARD {} unrestrictedLostStage=4 guardedRejected=4 guardedClean=1",
                    phase);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}