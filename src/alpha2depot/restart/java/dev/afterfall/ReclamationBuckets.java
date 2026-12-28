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
final class ReclamationBuckets {
    private static final String[] TYPES = {"PURE", "GREY", "RECLAIMED", "RESIDUAL", "FINAL"};
    private final GameTestHelper h;
    ReclamationBuckets(GameTestHelper helper) { h = helper; }

    private static FluidStack sample(int type, int amount) {
        var fluid = ShelterInlet.pure(amount);
        if (type != 0) {
            var marker = new CompoundTag();
            marker.putString("afterfall_trial_stage", TYPES[type]);
            fluid.set(DataComponents.CUSTOM_DATA, CustomData.of(marker));
        }
        return fluid;
    }

    private BlockPos at(int type, int z) { return new BlockPos(258 + 3 * type, 72, z); }
    private IFluidHandler fluid(int type, int z) {
        var port = h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, at(type, z), Direction.DOWN);
        h.assertTrue(port != null && port.getTanks() == 1, "Missing fluid port");
        return port;
    }

    private IItemHandler items(int type, int z) {
        var port = h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, at(type, z), Direction.WEST);
        h.assertTrue(port != null, "Missing item port");
        return port;
    }

    private ItemStack bucket(int type, boolean explicit) {
        var item = new ItemStack(Items.WATER_BUCKET);
        if (explicit && type != 0)
            item.set(DataComponents.CUSTOM_DATA, sample(type, 1000).get(DataComponents.CUSTOM_DATA));
        return item;
    }

    private void install(int type) {
        var level = h.getLevel();
        for (int z : new int[]{1, 4}) level.setBlockAndUpdate(at(type, z), WaterRig.state("create:fluid_tank"));
        level.setBlockAndUpdate(at(type, 7), net.minecraft.world.level.block.Blocks.BARREL.defaultBlockState());
        for (int z : new int[]{10, 13}) {
            level.setBlockAndUpdate(at(type, z), WaterRig.state("create:item_drain"));
            level.setBlockAndUpdate(at(type, z).east(), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
        }
    }

    private void seed(int type) {
        for (int z : new int[]{1, 4})
            h.assertTrue(fluid(type, z).fill(sample(type, 1000), IFluidHandler.FluidAction.EXECUTE) == 1000, "Tank seed");
        var target = new ItemStack(Items.BUCKET).getCapability(Capabilities.FluidHandler.ITEM);
        var source = fluid(type, 1);
        h.assertTrue(target != null && FluidStack.matches(FluidUtil.tryFluidTransfer(target, source, 1000, false),
                sample(type, 1000)) && FluidStack.matches(source.getFluidInTank(0), sample(type, 1000)), "Preview");
        var moved = FluidUtil.tryFluidTransfer(target, source, 1000, true);
        var filled = target.getContainer();
        var content = filled.getCapability(Capabilities.FluidHandler.ITEM).getFluidInTank(0);
        LogUtils.getLogger().info("AF_BUCKET stage={} moved={} custom={} grade3={} plain={} vanillaItem={}",
                TYPES[type], moved.getAmount(), content.has(DataComponents.CUSTOM_DATA),
                FluidStack.matches(content, ShelterInlet.pure(1000)), plain(content), ItemStack.matches(filled, bucket(0, false)));
        h.assertTrue(FluidStack.matches(moved, sample(type, 1000)) && plain(content), "Review bucket conversion");
        var store = items(type, 7);
        h.assertTrue(store.insertItem(0, filled, false).isEmpty()
                && store.insertItem(1, bucket(type, true), false).isEmpty()
                && store.insertItem(2, new ItemStack(Items.BUCKET), false).isEmpty()
                && store.insertItem(3, bucket(type, true), false).isEmpty(), "Bucket staging");
    }

    private boolean plain(FluidStack fluid) {
        return FluidStack.matches(fluid, new FluidStack(net.minecraft.world.level.material.Fluids.WATER, 1000));
    }

    private void guard(int type) {
        var store = items(type, 7);
        var source = fluid(type, 4);
        var requested = source.drain(1000, IFluidHandler.FluidAction.SIMULATE);
        var empty = store.extractItem(2, 1, true);
        h.assertTrue(ItemStack.matches(empty, new ItemStack(Items.BUCKET))
                && FluidStack.matches(requested, sample(type, 1000)), "Changed reserve");
        // Test conversion only on a disposable copy. A positive fill count cannot prove round-trip identity.
        var scratch = empty.copy().getCapability(Capabilities.FluidHandler.ITEM);
        h.assertTrue(scratch != null && scratch.fill(requested.copy(), IFluidHandler.FluidAction.EXECUTE) == 1000,
                "Conversion probe unavailable");
        var recovered = scratch.getContainer().getCapability(Capabilities.FluidHandler.ITEM)
                .drain(1000, IFluidHandler.FluidAction.SIMULATE);
        boolean potable = FluidStack.matches(requested, ShelterInlet.pure(1000));
        boolean admit = potable && FluidStack.matches(recovered, requested);
        h.assertTrue(!admit && plain(recovered) && FluidStack.matches(source.getFluidInTank(0), requested)
                && ItemStack.matches(store.getStackInSlot(2), empty), "Unsafe bucket admission");
    }

    private void send(int type) {
        var store = items(type, 7);
        for (int slot = 0; slot < 2; slot++) {
            var drain = items(type, 10 + slot * 3);
            var preview = store.extractItem(slot, 1, true);
            h.assertTrue(drain.insertItem(0, preview.copy(), true).isEmpty(), "Drain busy");
            var actual = store.extractItem(slot, 1, false);
            h.assertTrue(ItemStack.matches(preview, actual) && drain.insertItem(0, actual, false).isEmpty(), "Drain rejected");
        }
    }

    private void audit(int type, boolean drained) {
        guard(type);
        var store = items(type, 7);
        h.assertTrue(fluid(type, 1).getFluidInTank(0).isEmpty(), "Duplicate source");
        var withheld = store.extractItem(3, 1, true);
        h.assertTrue(ItemStack.matches(withheld, bucket(type, true)), "Missing quarantined bucket");
        var contents = withheld.copy().getCapability(Capabilities.FluidHandler.ITEM)
                .drain(1000, IFluidHandler.FluidAction.SIMULATE);
        boolean allowDrain = !withheld.has(DataComponents.CUSTOM_DATA)
                && FluidStack.matches(contents, ShelterInlet.pure(1000));
        h.assertTrue(!allowDrain && ItemStack.matches(store.getStackInSlot(3), withheld), "Unsafe drain admission");
        for (int slot = 4; slot < store.getSlots(); slot++) h.assertTrue(store.getStackInSlot(slot).isEmpty(), "Extra item");
        for (int slot = 0; slot < 2; slot++) {
            int z = 10 + slot * 3;
            var out = fluid(type, z).getFluidInTank(0);
            var held = items(type, z).getStackInSlot(0);
            if (!drained) {
                h.assertTrue(ItemStack.matches(store.getStackInSlot(slot), bucket(type, slot == 1))
                        && held.isEmpty() && out.isEmpty(), "Staged identity changed " + TYPES[type]);
            } else {
                var ref = fluid(0, 10).getFluidInTank(0);
                var encoded = out.saveOptional(h.getLevel().registryAccess());
                LogUtils.getLogger().info("AF_BUCKET drain={} stage={} sameControl={} pure={} value={} returned={}",
                        slot, TYPES[type], FluidStack.matches(out, ref), FluidStack.matches(out, ShelterInlet.pure(1000)),
                        encoded, held);
                var record = h.getLevel().getBlockEntity(at(type, 7));
                var key = "DrainBeforeReload" + slot;
                if (!record.getPersistentData().contains(key)) {
                    h.assertTrue("release".equals(System.getProperty("afterfall.depotBoot")), "Missing reference");
                    record.getPersistentData().put(key, encoded.copy());
                    record.setChanged();
                }
                h.assertTrue(encoded.equals(record.getPersistentData().get(key)), "Drain state changed");
                h.assertTrue(store.getStackInSlot(slot).isEmpty() && out.getAmount() == 1000
                        && out.getFluid() == net.minecraft.world.level.material.Fluids.WATER
                        && !out.has(DataComponents.CUSTOM_DATA) && FluidStack.matches(out, ref)
                        && ItemStack.matches(held, new ItemStack(Items.BUCKET)), "Review drain identity " + TYPES[type]);
            }
        }
    }

    void run(String phase) {
        if (phase.equals("block")) for (int i = 0; i < 5; i++) install(i);
        h.runAtTickTime(60, () -> {
            for (int i = 0; i < 5; i++) {
                if (phase.equals("block")) seed(i);
                audit(i, phase.equals("verify"));
                if (phase.equals("release")) send(i);
            }
        });
        for (int t = 1; t < 320; t++) h.runAtTickTime(t, () -> h.assertTrue(h.getLevel()
                .getEntitiesOfClass(ItemEntity.class, new AABB(new BlockPos(264, 72, 7)).inflate(9)).isEmpty(), "Spill"));
        h.runAtTickTime(320, () -> {
            for (int i = 0; i < 5; i++) audit(i, !phase.equals("block"));
            LogUtils.getLogger().warn("AF_BUCKET HAZARD {} heldBack=10000 totalMb=20000 containers=20 drops=0", phase);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}