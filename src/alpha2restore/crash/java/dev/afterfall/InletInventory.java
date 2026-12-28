package dev.afterfall;

import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;

/** One exclusively controlled barrel, one open request. Inventory and its receipt share a chunk. */
final class InletInventory {
    private static final BlockPos DEST = new BlockPos(1288, 72, 8);
    private final GameTestHelper h;
    private final InletDraw meter;
    private final BarrelBlockEntity barrel;
    private final CompoundTag ack;
    private final ItemStack bottle = ThirstWasTaken2.pureBottle();

    private InletInventory(GameTestHelper helper, boolean seed) {
        h = helper;
        meter = new InletDraw(h, seed);
        var level = h.getLevel();
        h.assertTrue(!bottle.isEmpty() && bottle.getCount() == 1, "Missing pure bottle");
        level.setChunkForced(DEST.getX() >> 4, DEST.getZ() >> 4, true);
        level.getChunkAt(DEST);
        if (seed) {
            h.assertTrue(level.isEmptyBlock(DEST), "Occupied destination");
            level.setBlockAndUpdate(DEST, Blocks.BARREL.defaultBlockState());
        }
        barrel = (BarrelBlockEntity) level.getBlockEntity(DEST);
        ack = barrel.getPersistentData();
        if (seed) {
            barrel.setItem(0, new ItemStack(Items.GLASS_BOTTLE, 3));
            barrel.setItem(1, new ItemStack(Items.IRON_INGOT));
            barrel.setItem(2, new ItemStack(Items.IRON_INGOT));
            barrel.setItem(3, new ItemStack(Items.IRON_INGOT, 62));
            for (int i = 4; i < barrel.getContainerSize(); i++) barrel.setItem(i, new ItemStack(Items.STONE, 64));
            ack.putUUID("Meter", meter.id());
            ack.putInt("Delivered", 0);
            barrel.setChanged();
        }
    }

    private void check(int requested, int applied, int delivered, int free) {
        meter.check(requested, applied);
        h.assertTrue(ack.hasUUID("Meter") && meter.id().equals(ack.getUUID("Meter"))
                && ack.contains("Delivered", 3) && ack.getInt("Delivered") == delivered
                && ItemStack.matches(barrel.getItem(0), new ItemStack(Items.GLASS_BOTTLE, 3 - delivered)),
                "Receipt or glass count");
        for (int i = 1; i <= 2; i++) {
            var expected = i <= delivered ? bottle : i == free ? ItemStack.EMPTY : new ItemStack(Items.IRON_INGOT);
            h.assertTrue(ItemStack.matches(barrel.getItem(i), expected), "Output slot " + i);
        }
        h.assertTrue(ItemStack.matches(barrel.getItem(3),
                new ItemStack(Items.IRON_INGOT, 62 + delivered + (free == 0 ? 0 : 1))), "Iron balance");
        for (int i = 4; i < barrel.getContainerSize(); i++)
            h.assertTrue(ItemStack.matches(barrel.getItem(i), new ItemStack(Items.STONE, 64)), "Filler " + i);
        for (var pos : new BlockPos[]{DEST, DEST.west(1024)})
            h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(5)).isEmpty(), "Spill");
    }

    private void changeSpace(int slot, boolean open) {
        int from = open ? slot : 3;
        int to = open ? 3 : slot;
        var item = barrel.removeItem(from, 1);
        h.assertTrue(item.is(Items.IRON_INGOT), "Wrong blocker");
        if (open) barrel.getItem(to).grow(1);
        else barrel.setItem(to, item);
        barrel.setChanged();
    }

    private boolean deliver(UUID id, int request) {
        if (!meter.id().equals(id) || !ack.hasUUID("Meter") || !ack.getUUID("Meter").equals(id)
                || !ack.contains("Delivered", 3) || request < 1 || request > 2
                || request != meter.requested() || request != ack.getInt("Delivered") + 1
                || h.getLevel().getBlockEntity(DEST) != barrel || !barrel.getItem(request).isEmpty()
                || !ItemStack.matches(barrel.getItem(0), new ItemStack(Items.GLASS_BOTTLE, 4 - request))) return false;
        // The entire barrel stays inaccessible to external consumers until both saves agree.
        barrel.removeItem(0, 1);
        barrel.setItem(request, bottle.copy());
        ack.putInt("Delivered", request);
        barrel.setChanged();
        return true;
    }

    private boolean reconcile(UUID id, int request) {
        if (!meter.id().equals(id) || !ack.hasUUID("Meter") || !ack.getUUID("Meter").equals(id)
                || !ack.contains("Delivered", 3) || request != meter.requested() || request < 1 || request > 2
                || h.getLevel().getBlockEntity(DEST) != barrel) return false;
        int prior = ack.getInt("Delivered");
        if (prior == request && ItemStack.matches(barrel.getItem(request), bottle))
            return meter.draw(id, request);
        if (prior != request - 1 || !barrel.getItem(request).isEmpty()
                || !ItemStack.matches(barrel.getItem(0), new ItemStack(Items.GLASS_BOTTLE, 4 - request))) return false;
        if (!meter.draw(id, request)) meter.check(request, request);
        return deliver(id, request);
    }

    static void run(GameTestHelper h, String phase, Path root) {
        AfterfallConfig.ALPHA2_UTILITIES.set(true);
        var route = new InletInventory(h, phase.equals("split"));
        var meter = route.meter;
        var id = meter.id();
        switch (phase) {
            case "split" -> {
                route.check(1, 0, 0, 0);
                h.assertTrue(!route.reconcile(id, 1), "Full inventory accepted");
                route.check(1, 0, 0, 0);
                route.changeSpace(1, true);
                route.check(1, 0, 0, 1);
                FoodCrashGameTest.flush(h);
                h.assertTrue(meter.draw(id, 1), "First debit");
                route.changeSpace(1, false);
                route.check(1, 1, 0, 0);
                FoodCrashGameTest.flush(h);
                route.changeSpace(1, true);
                h.assertTrue(route.deliver(id, 1), "Volatile credit");
                FoodCrashGameTest.cut(root, phase, 86);
            }
            case "repair" -> {
                route.check(1, 1, 0, 0);
                h.assertTrue(!route.reconcile(id, 1) && !meter.draw(id, 1), "Blocked replay");
                route.check(1, 1, 0, 0);
                route.changeSpace(1, true);
                h.assertTrue(!route.reconcile(UUID.randomUUID(), 1) && route.reconcile(id, 1)
                        && !route.reconcile(id, 1), "First repair");
                route.check(1, 1, 1, 0);
                meter.reserve(2);
                h.assertTrue(!route.reconcile(id, 2), "Second full");
                route.check(2, 1, 1, 0);
                route.changeSpace(2, true);
                // Opposite fault image: second bottle persisted but withdrawal marker still old.
                h.assertTrue(route.deliver(id, 2), "Second credit");
                route.check(2, 1, 2, 0);
                FoodCrashGameTest.flush(h);
                h.assertTrue(meter.draw(id, 2), "Volatile debit");
                FoodCrashGameTest.cut(root, phase, 87);
            }
            case "resume" -> {
                route.check(2, 1, 2, 0);
                route.ack.putUUID("Meter", UUID.randomUUID());
                h.assertTrue(!route.reconcile(id, 2), "Foreign destination");
                route.ack.putUUID("Meter", id);
                route.check(2, 1, 2, 0);
                h.assertTrue(route.reconcile(id, 2), "Second repair");
            }
            case "verify" -> { }
            default -> throw new IllegalArgumentException(phase);
        }
        route.check(2, 2, 2, 0);
        for (int i = 0; i <= 3; i++)
            h.assertTrue(!route.reconcile(id, i) && !route.deliver(id, i) && !meter.draw(id, i), "Duplicate");
        route.check(2, 2, 2, 0);
        AfterfallConfig.ALPHA2_UTILITIES.set(false);
        FoodCrashGameTest.flush(h);
        com.mojang.logging.LogUtils.getLogger().info("AF_CRASH PASS {} inventory bottles=2 glass=1 water=250 fe=125 reserve=7250", phase);
        h.succeed();
    }
}
