package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** Manual wash trial, exclusive single-tick access to three isolated Create tanks.
 * Synthetic budget per tunic: 250 mB drawn, 200 collected and 50 retained in the wash. */
final class LaundryReturn {
    private static final BlockPos BARREL = new BlockPos(264, 72, 8);
    private static final BlockPos CLEAN = BARREL.west(4), RETURN = BARREL.east(4), STORE = BARREL.north(4);
    private final GameTestHelper h;
    LaundryReturn(GameTestHelper h) { this.h = h; }

    private IFluidHandler tank(BlockPos pos) {
        var handler = h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.UP);
        h.assertTrue(handler != null && handler.getTanks() == 1, "Missing tank");
        return handler;
    }

    private BarrelBlockEntity barrel() {
        return (BarrelBlockEntity) h.getLevel().getBlockEntity(BARREL);
    }

    private static FluidStack grey(int amount) {
        var water = ShelterInlet.pure(amount);
        var tag = new CompoundTag();
        tag.putString("afterfall_trial_stage", "GREY");
        water.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return water;
    }

    private static ItemStack tunic(boolean dyed) {
        var item = new ItemStack(Items.LEATHER_CHESTPLATE);
        item.set(DataComponents.CUSTOM_NAME, Component.literal("Laundry witness"));
        item.setDamageValue(7);
        if (dyed) item.set(DataComponents.DYED_COLOR, new DyedItemColor(0x503080, true));
        return item;
    }

    private static boolean exact(FluidStack actual, FluidStack expected) {
        return actual.getAmount() == expected.getAmount() && FluidStack.isSameFluidSameComponents(actual, expected);
    }

    private void put(BlockPos pos, FluidStack water) {
        int amount = water.getAmount();
        h.assertTrue(tank(pos).fill(water, EXECUTE) == amount, "Short fill");
    }

    private void collect(int amount) {
        var moved = tank(RETURN).drain(grey(amount), EXECUTE);
        h.assertTrue(exact(moved, grey(amount)), "Wrong collection");
        put(STORE, moved);
    }

    private boolean wash(BlockPos source) {
        var garment = barrel().getItem(0);
        if (!garment.is(Items.LEATHER_CHESTPLATE) || garment.getCount() != 1
                || !garment.has(DataComponents.DYED_COLOR)) return false;
        var feed = tank(source);
        if (!exact(feed.drain(250, SIMULATE), ShelterInlet.pure(250))
                || tank(RETURN).fill(grey(200), SIMULATE) != 200) return false;
        h.assertTrue(exact(feed.drain(250, EXECUTE), ShelterInlet.pure(250)), "Wrong intake");
        put(RETURN, grey(200));
        var washed = garment.copy();
        washed.remove(DataComponents.DYED_COLOR);
        barrel().setItem(0, washed);
        barrel().setChanged();
        return true;
    }

    private void audit(int space, boolean done) {
        int capacity = tank(RETURN).getTankCapacity(0);
        h.assertTrue(exact(tank(CLEAN).getFluidInTank(0), ShelterInlet.pure(done ? 250 : 500))
                && exact(tank(RETURN).getFluidInTank(0), grey(capacity - space))
                && exact(tank(STORE).getFluidInTank(0), grey(250 + space + (done ? 200 : 0))), "Water mismatch");
        for (int i = 0; i < barrel().getContainerSize(); i++) {
            var expected = i == 0 ? tunic(!done) : i == 1 ? new ItemStack(Items.STRING, 13) : ItemStack.EMPTY;
            h.assertTrue(ItemStack.matches(barrel().getItem(i), expected), "Inventory mismatch " + i);
        }
        h.assertTrue(h.getLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(BARREL).inflate(6)).isEmpty(), "Item spill");
    }

    void run(String phase) {
        var level = h.getLevel();
        boolean blocked = phase.equals("block");
        if (blocked) {
            level.setBlockAndUpdate(BARREL, Blocks.BARREL.defaultBlockState());
            for (var pos : new BlockPos[]{CLEAN, RETURN, STORE})
                level.setBlockAndUpdate(pos, WaterRig.state("create:fluid_tank"));
            barrel().setItem(0, tunic(true));
            barrel().setItem(1, new ItemStack(Items.STRING, 13));
            barrel().setChanged();
        }
        h.runAtTickTime(100, () -> {
            switch (phase) {
                case "block" -> {
                    put(CLEAN, ShelterInlet.pure(500));
                    put(RETURN, grey(tank(RETURN).getTankCapacity(0)));
                    put(STORE, grey(250));
                    h.assertTrue(!wash(CLEAN), "Full return accepted");
                    audit(0, false);
                    collect(199);
                    h.assertTrue(!wash(CLEAN), "Partial return accepted");
                    audit(199, false);
                }
                case "release" -> {
                    audit(199, false);
                    h.assertTrue(!wash(CLEAN), "Forgot capacity after reload");
                    collect(1);
                    h.assertTrue(!wash(STORE), "Grey cross-feed accepted");
                    audit(200, false);
                    h.assertTrue(wash(CLEAN), "Clean wash failed");
                    audit(0, true);
                    collect(200);
                }
                case "verify" -> audit(200, true);
                default -> throw new IllegalArgumentException(phase);
            }
        });
        h.runAtTickTime(940, () -> {
            h.assertTrue(!wash(CLEAN), "Repeated wash");
            audit(blocked ? 199 : 200, !blocked);
            LogUtils.getLogger().info("AF_LAUNDRY PASS {} clean={} return={} store={} loss={}", phase,
                    tank(CLEAN).getFluidInTank(0).getAmount(), tank(RETURN).getFluidInTank(0).getAmount(),
                    tank(STORE).getFluidInTank(0).getAmount(), blocked ? 0 : 50);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
