package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.fluids.spout.FillingBySpout;
import com.simibubi.create.content.fluids.transfer.GenericItemEmptying;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import net.neoforged.neoforge.registries.RegisterEvent;

/** One reusable item per lane. Private tanks have no external fluid handler. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class SealedTransfer {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("afterfall", "trial_sealed_carrier");
    private static final String[] STAGES = {"GREY", "RECLAIMED", "RESIDUAL", "FINAL"};
    private static final int[] MB = {1000, 950, 100, 50};
    private final GameTestHelper h;

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        if ("true".equals(System.getenv("AF_SEALED_TRANSFER")))
            event.register(Registries.ITEM, ID, () -> new Item(new Item.Properties().stacksTo(1)));
    }

    SealedTransfer(GameTestHelper helper) { h = helper; }

    private BlockPos base(int lane) { return new BlockPos(259 + 3 * lane, 72, 8); }
    private Container inventory(BlockPos p) { return (Container) h.getLevel().getBlockEntity(p); }
    private ItemStack shell() { return new ItemStack(BuiltInRegistries.ITEM.get(ID)); }

    @SuppressWarnings("unchecked")
    private FluidStack sample(int lane, int grade) {
        var stack = ShelterInlet.pure(MB[lane]);
        var marker = new CompoundTag();
        marker.putString("afterfall_trial_stage", STAGES[lane]);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(marker));
        stack.set((DataComponentType<Integer>) BuiltInRegistries.DATA_COMPONENT_TYPE.get(
                ResourceLocation.parse("thirstwastaken2:water_purity")), grade);
        return stack;
    }

    private FluidStack expected(int lane) { return sample(lane, 3 - lane); }

    private CompoundTag data(BlockPos p) {
        return h.getLevel().getBlockEntity(p).getPersistentData();
    }

    private boolean validPair(BlockPos dest) {
        var origin = data(dest.above(3));
        var recipient = data(dest);
        return origin.hasUUID("TrialPair") && recipient.hasUUID("TrialPair")
                && origin.getUUID("TrialPair").equals(recipient.getUUID("TrialPair"))
                && recipient.contains("TrialTank", 10) && recipient.getCompound("TrialTank").isEmpty();
    }

    private FluidTank tank(BlockPos p) {
        var level = h.getLevel();
        var data = level.getBlockEntity(p).getPersistentData();
        return new FluidTank(1000).readFromNBT(level.registryAccess(), data.getCompound("TrialTank"));
    }

    private void persist(BlockPos p, FluidTank tank) {
        var level = h.getLevel();
        var be = level.getBlockEntity(p);
        be.getPersistentData().put("TrialTank", tank.writeToNBT(level.registryAccess(), new CompoundTag()));
        be.setChanged();
    }

    private ItemStack sealed(FluidStack water) {
        var item = shell();
        var data = new CompoundTag();
        data.put("Fluid", water.save(h.getLevel().registryAccess()));
        item.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        return item;
    }

    private FluidStack decode(ItemStack item) {
        if (!item.is(BuiltInRegistries.ITEM.get(ID)) || item.getCount() != 1) return FluidStack.EMPTY;
        var data = item.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return FluidStack.parseOptional(h.getLevel().registryAccess(), data.getCompound("Fluid"));
    }

    private void install(int lane) {
        var level = h.getLevel();
        var dest = base(lane);
        var source = dest.above(3);
        var hopper = Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.DOWN);
        level.setBlockAndUpdate(dest, Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(dest.above().east(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(dest.above(), hopper);
        level.setBlockAndUpdate(dest.above(2), hopper);
        level.setBlockAndUpdate(source, Blocks.BARREL.defaultBlockState());
        var origin = new FluidTank(1000);
        h.assertTrue(origin.fill(expected(lane), FluidAction.EXECUTE) == MB[lane], "Seed");
        var pair = java.util.UUID.randomUUID();
        data(source).putUUID("TrialPair", pair);
        data(dest).putUUID("TrialPair", pair);
        persist(source, origin);
        persist(dest, new FluidTank(1000));
        inventory(source).setItem(0, shell());
        inventory(source).setChanged();
        pack(lane);
    }

    private void pack(int lane) {
        var source = base(lane).above(3);
        var store = inventory(source);
        var origin = tank(source);
        var preview = origin.drain(1000, FluidAction.SIMULATE);
        var carrier = sealed(preview);
        h.assertTrue(ItemStack.matches(store.getItem(0), shell()) && FluidStack.matches(expected(lane), preview)
                && FluidStack.matches(decode(carrier), preview), "Cannot seal source");
        h.assertTrue(FluidStack.matches(origin.drain(1000, FluidAction.EXECUTE), preview), "Short source");
        persist(source, origin);
        store.setItem(0, carrier);
        store.setChanged();
    }

    private boolean unpack(int lane, BlockPos target, FluidStack request) {
        var dest = base(lane);
        if (!target.equals(dest) || !validPair(dest)) return false;
        var store = inventory(dest);
        var item = store.getItem(0);
        var water = decode(item);
        if (!FluidStack.matches(water, expected(lane)) || !FluidStack.matches(water, request)
                || !ItemStack.matches(item, sealed(water))) return false;
        var sink = tank(dest);
        if (!sink.getFluid().isEmpty() || sink.fill(water, FluidAction.SIMULATE) != MB[lane]) return false;
        h.assertTrue(sink.fill(water, FluidAction.EXECUTE) == MB[lane], "Short receipt");
        persist(dest, sink);
        store.setItem(0, shell());
        store.setChanged();
        return true;
    }

    private void replaceEmptyReceiver(int lane) {
        var dest = base(lane);
        var level = h.getLevel();
        h.assertTrue(validPair(dest) && inventory(dest).isEmpty(), "Replace only an empty receiver");
        level.removeBlock(dest, false);
        level.setBlockAndUpdate(dest, Blocks.BARREL.defaultBlockState());
        var replacement = data(dest);
        h.assertTrue(!replacement.hasUUID("TrialPair") && !replacement.contains("TrialTank"), "Stale binding");
        replacement.putUUID("TrialPair", java.util.UUID.randomUUID());
        persist(dest, new FluidTank(1000));
    }

    private void authorizeReplacement(int lane) {
        var dest = base(lane);
        var replacement = data(dest);
        h.assertTrue(!unpack(lane, dest, expected(lane)), "Default acceptance by replacement");
        audit(lane, 0, false);
        // Explicit test operator authorization only for this freshly installed empty receiver.
        h.assertTrue(replacement.contains("TrialTank", 10) && replacement.getCompound("TrialTank").isEmpty(),
                "Replacement not known empty");
        replacement.putUUID("TrialPair", data(dest.above(3)).getUUID("TrialPair"));
        replacement.remove("TrialTank");
        h.assertTrue(!unpack(lane, dest, expected(lane)), "Missing tank interpreted as empty");
        var malformed = new CompoundTag();
        malformed.putString("Fluid", "invalid");
        replacement.put("TrialTank", malformed);
        h.assertTrue(!unpack(lane, dest, expected(lane)) && replacement.getCompound("TrialTank").equals(malformed)
                && ItemStack.matches(inventory(dest).getItem(0), sealed(expected(lane))), "Corrupt tank mutated");
        // Restore only the known test fixture state after injecting the two faults.
        persist(dest, new FluidTank(1000));
        LogUtils.getLogger().info("AF_SEALED rejected replacement, missing and malformed tank lane={}", lane);
    }

    private void audit(int lane, int height, boolean opened) {
        var dest = base(lane);
        var level = h.getLevel();
        h.assertTrue(tank(dest.above(3)).getFluid().isEmpty()
                && FluidStack.matches(tank(dest).getFluid(), opened ? expected(lane) : FluidStack.EMPTY), "Tank mismatch");
        for (int y = 0; y <= 3; y++) {
            var pos = dest.above(y);
            for (var face : Direction.values())
                h.assertTrue(level.getCapability(Capabilities.FluidHandler.BLOCK, pos, face) == null, "Exposed port");
            h.assertTrue(level.getCapability(Capabilities.FluidHandler.BLOCK, pos, (Direction) null) == null, "Unsided port");
            var inv = inventory(pos);
            for (int slot = 0; slot < inv.getContainerSize(); slot++) {
                var actual = inv.getItem(slot);
                if (y != height || slot != 0) {
                    h.assertTrue(actual.isEmpty(), "Duplicate carrier");
                    continue;
                }
                h.assertTrue(ItemStack.matches(actual, opened ? shell() : sealed(expected(lane)))
                        && FluidStack.matches(decode(actual), opened ? FluidStack.EMPTY : expected(lane)), "Carrier mismatch");
                h.assertTrue(actual.getCapability(Capabilities.FluidHandler.ITEM) == null
                        && !GenericItemEmptying.canItemBeEmptied(level, actual)
                        && !FillingBySpout.canItemBeFilled(level, actual), "Unsafe conversion");
            }
        }
    }

    void run(String phase) {
        for (int i = 0; i < 4; i++) {
            int lane = i;
            var dest = base(lane);
            if (phase.equals("block")) install(lane);
            if (phase.equals("release")) {
                h.runAtTickTime(60, () -> {
                    audit(lane, 1, false);
                    if (lane == 0) replaceEmptyReceiver(lane);
                    h.getLevel().setBlockAndUpdate(dest.above().east(), Blocks.AIR.defaultBlockState());
                });
                h.runAtTickTime(180, () -> {
                    audit(lane, 0, false);
                    if (lane == 0) authorizeReplacement(lane);
                    h.assertTrue(!unpack(lane, base((lane + 1) % 4), expected(lane))
                            && !unpack(lane, dest, sample(lane, lane))
                            && !unpack(lane, dest, sample((lane + 1) % 4, 3 - lane).copyWithAmount(MB[lane]))
                            && !unpack(lane, dest, ShelterInlet.pure(MB[lane])), "Unauthorized conversion");
                    audit(lane, 0, false);
                    h.assertTrue(unpack(lane, dest, expected(lane)) && !unpack(lane, dest, expected(lane)), "Replay");
                    audit(lane, 0, true);
                });
            }
            if (phase.equals("verify")) h.runAtTickTime(60, () -> {
                h.assertTrue(!unpack(lane, dest, expected(lane)), "Replayed after restart");
                audit(lane, 0, true);
            });
        }
        for (int tick = 1; tick < 380; tick++) h.runAtTickTime(tick, () -> h.assertTrue(h.getLevel()
                .getEntitiesOfClass(ItemEntity.class, new AABB(base(1)).inflate(9)).isEmpty(), "Spill"));
        h.runAtTickTime(380, () -> {
            boolean opened = !phase.equals("block");
            for (int i = 0; i < 4; i++) audit(i, opened ? 0 : 1, opened);
            LogUtils.getLogger().info("AF_SEALED PASS {} lanes=4 carriers=4 mb=2100 received={} drops=0", phase, opened);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}