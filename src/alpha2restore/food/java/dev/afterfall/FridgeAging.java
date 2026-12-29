package dev.afterfall;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/** Opt-in fixture. The item carries its original age and cumulative exposure across stores. */
final class FridgeAging {
    private static final String LOT = "afterfall:trial_food_v1";
    private static final String SENSOR = "afterfall:trial_fridge_v1";
    private static final StorageAging POLICY = new StorageAging(1, 4, 500);

    record Lot(long entryAge, ColdStorageExposure history) {
        StorageAging.Estimate age() { return POLICY.estimate(entryAge, history); }

        void write(ItemStack food) {
            CustomData.update(DataComponents.CUSTOM_DATA, food, tag -> tag.putLongArray(LOT,
                    new long[]{entryAge, history.startTick(), history.throughTick(),
                            history.warmTicks(), history.unknownTicks()}));
        }
    }

    static void enroll(ItemStack food, long age, long now) {
        if (!food.is(Items.BEEF) || age < 0 ||
                food.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().contains(LOT))
            throw new IllegalArgumentException("Invalid or existing trial lot");
        new Lot(age, ColdStorageExposure.start(now)).write(food);
    }

    static Lot read(ItemStack food) {
        var v = food.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getLongArray(LOT);
        if (!food.is(Items.BEEF) || v.length != 5 || v[0] < 0)
            throw new IllegalStateException("Missing or invalid food history");
        return new Lot(v[0], new ColdStorageExposure(v[1], v[2], v[3], v[4]));
    }

    // Accelerated test cabinet in tenths of a degree C. Each call samples one server tick.
    record Sensor(long tick, int temperature) {
        void save(BarrelBlockEntity store) {
            store.getPersistentData().putLongArray(SENSOR, new long[]{tick, temperature});
            store.setChanged();
        }
    }

    static Sensor sensor(BarrelBlockEntity store) {
        var v = store.getPersistentData().getLongArray(SENSOR);
        if (v.length != 2 || v[0] < 0 || v[1] < 20 || v[1] > 80)
            throw new IllegalStateException("Missing or invalid cabinet reading");
        return new Sensor(v[0], (int) v[1]);
    }

    static void sample(BarrelBlockEntity store) {
        var level = store.getLevel();
        var before = sensor(store);
        long now = level.getGameTime();
        if (now <= before.tick()) return;
        boolean cooling = level.hasNeighborSignal(store.getBlockPos());
        int temp = Math.clamp(before.temperature() + (cooling ? -2 : 2), 20, 80);
        observe(store, now, temp);
        new Sensor(now, temp).save(store);
    }

    // Missing ticks remain unknown. Only the latest observed tick receives a temperature.
    private static void observe(BarrelBlockEntity store, long now, int tenths) {
        var condition = tenths <= 40 ? ColdStorageExposure.Condition.COLD : ColdStorageExposure.Condition.WARM;
        for (int i = 0; i < store.getContainerSize(); i++) {
            var stack = store.getItem(i);
            if (!stack.is(Items.BEEF) ||
                    !stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().contains(LOT)) continue;
            var lot = read(stack);
            var next = lot.history().observe(now - 1, now, condition);
            if (next.equals(lot.history())) continue;
            var updated = stack.copy();
            new Lot(lot.entryAge(), next).write(updated);
            store.setItem(i, updated);
        }
    }
}
