package dev.afterfall;

import static dev.afterfall.FoodStackHistory.lot;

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

/** Fixed sender/receiver pair, two reusable lanes. Each lane has an independent non-wrapping generation. */
final class BoundedCustody {
    private static final BlockPos SOURCE = new BlockPos(264, 72, 8);
    private static final BlockPos TARGET = SOURCE.east(1024);
    private static final ColdStorageExposure HISTORY = new ColdStorageExposure(100, 240, 60, 20);
    private static final int LIMIT = 2;
    private final GameTestHelper h;
    private final BarrelBlockEntity source;
    private final BarrelBlockEntity target;
    private final CompoundTag s;
    private final CompoundTag d;

    BoundedCustody(GameTestHelper helper, boolean seed) {
        h = helper;
        source = open(SOURCE, seed);
        target = open(TARGET, seed);
        s = source.getPersistentData();
        d = target.getPersistentData();
        if (seed) {
            s.putUUID("Origin", UUID.randomUUID());
            d.putUUID("Destination", UUID.randomUUID());
            s.putUUID("Destination", d.getUUID("Destination"));
            d.putUUID("Origin", s.getUUID("Origin"));
            for (int i = 0; i < LIMIT; i++) {
                s.putLong("Floor" + i, 0);
                d.putLong("Floor" + i, 0);
            }
            source.setItem(0, lot(12, HISTORY));
            source.setItem(2, new ItemStack(Items.CARROT, 11));
            target.setItem(2, new ItemStack(Items.APPLE, 9));
            dirty();
        }
    }

    private BarrelBlockEntity open(BlockPos pos, boolean seed) {
        var level = h.getLevel();
        level.setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
        level.getChunkAt(pos);
        if (seed) {
            h.assertTrue(level.isEmptyBlock(pos), "Dirty fixture");
            level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
        }
        return (BarrelBlockEntity) level.getBlockEntity(pos);
    }

    private void dirty() {
        source.setChanged();
        target.setChanged();
    }

    private CompoundTag order(int lane, long generation) {
        var o = new CompoundTag();
        o.putUUID("From", s.getUUID("Origin"));
        o.putUUID("To", s.getUUID("Destination"));
        o.putInt("Lane", lane);
        o.putLong("Generation", generation);
        o.put("Cargo", lot(3, HISTORY).save(h.getLevel().registryAccess()));
        return o;
    }

    private boolean valid(int lane) {
        return lane >= 0 && lane < LIMIT && s.hasUUID("Origin") && d.hasUUID("Origin")
                && s.hasUUID("Destination") && d.hasUUID("Destination")
                && s.getUUID("Origin").equals(d.getUUID("Origin"))
                && s.getUUID("Destination").equals(d.getUUID("Destination"))
                && s.contains("Floor" + lane, 4) && d.contains("Floor" + lane, 4)
                && s.getLong("Floor" + lane) >= 0 && s.getLong("Floor" + lane) < Long.MAX_VALUE;
    }

    private boolean free(int i) {
        return valid(i) && s.getLong("Floor" + i) == d.getLong("Floor" + i)
                && !s.contains("Order" + i) && !s.contains("Ack" + i) && !d.contains("Receipt" + i);
    }

    private boolean reserve() {
        for (int i = 0; i < LIMIT; i++) {
            if (!free(i)) continue;
            var stack = source.getItem(0);
            if (stack.getCount() < 3 || !ItemStack.isSameItemSameComponents(stack, lot(3, HISTORY))) return false;
            var record = order(i, s.getLong("Floor" + i) + 1);
            // Private reservation and visible debit share one block entity save.
            source.removeItem(0, 3);
            s.put("Order" + i, record);
            source.setChanged();
            return true;
        }
        return false;
    }

    private boolean current(int i, CompoundTag record) {
        return valid(i) && record.equals(order(i, s.getLong("Floor" + i) + 1))
                && record.equals(s.getCompound("Order" + i));
    }

    private boolean deliver(int i, CompoundTag record) {
        if (!current(i, record) || s.contains("Ack" + i) || d.contains("Receipt" + i)
                || s.getLong("Floor" + i) != d.getLong("Floor" + i)) return false;
        var stack = target.getItem(0);
        if (stack.isEmpty()) target.setItem(0, lot(3, HISTORY));
        else {
            if (!ItemStack.isSameItemSameComponents(stack, lot(3, HISTORY)) || stack.getCount() > 61) return false;
            stack.grow(3);
        }
        d.put("Receipt" + i, record.copy());
        target.setChanged();
        return true;
    }

    private boolean ack(int i, CompoundTag receipt) {
        if (!current(i, receipt) || s.contains("Ack" + i)
                || s.getLong("Floor" + i) != d.getLong("Floor" + i)
                || !receipt.equals(d.getCompound("Receipt" + i))) return false;
        s.put("Ack" + i, receipt.copy());
        source.setChanged();
        return true;
    }

    // Caller flushes the source acknowledgement before retirement, then the destination floor before reuse.
    private boolean retire(int i) {
        var ack = s.getCompound("Ack" + i);
        if (!current(i, ack) || !ack.equals(d.getCompound("Receipt" + i))
                || s.getLong("Floor" + i) != d.getLong("Floor" + i)) return false;
        d.putLong("Floor" + i, ack.getLong("Generation"));
        d.remove("Receipt" + i);
        target.setChanged();
        return true;
    }

    private boolean reclaim(int i) {
        var ack = s.getCompound("Ack" + i);
        if (!current(i, ack) || d.contains("Receipt" + i)
                || ack.getLong("Generation") != d.getLong("Floor" + i)) return false;
        s.putLong("Floor" + i, ack.getLong("Generation"));
        s.remove("Order" + i);
        s.remove("Ack" + i);
        source.setChanged();
        return true;
    }

    private void pressure() {
        var before = source.saveWithFullMetadata(h.getLevel().registryAccess()).copy();
        var other = target.saveWithFullMetadata(h.getLevel().registryAccess()).copy();
        for (int n = 0; n < 16; n++) {
            h.assertTrue(!reserve() && !ack(1, order(1, 1)) && !ack(1, d.getCompound("Receipt1"))
                    && !retire(1) && !reclaim(1) && !deliver(1, order(1, 1)), "Evicted conflict");
        }
        h.assertTrue(before.equals(source.saveWithFullMetadata(h.getLevel().registryAccess()))
                && other.equals(target.saveWithFullMetadata(h.getLevel().registryAccess())), "Pressure mutated stock");
    }

    private void conflict() {
        h.assertTrue(s.getCompound("Order1").equals(order(1, 1)) && !s.contains("Ack1")
                && d.getCompound("Receipt1").equals(order(0, 1))
                && s.getLong("Floor1") == 0 && d.getLong("Floor1") == 0, "Conflict lost");
    }

    private void checkpoint() {
        // The normal finish helper releases the GameTest tickets. Keep both endpoints attached until done.
        h.getLevel().getServer().saveEverything(true, true, true);
        attached();
    }

    private void attached() {
        h.assertTrue(!source.isRemoved() && !target.isRemoved() && h.getLevel().getBlockEntity(SOURCE) == source
                && h.getLevel().getBlockEntity(TARGET) == target, "Detached custody endpoint");
    }

    private void stock(int from, int to) {
        attached();
        System.out.println("AF_BOUNDED actual=" + source.getItem(0) + "/" + target.getItem(0)
                + " expected=" + from + "/" + to + " floors=" + s.getLong("Floor0") + "/" + d.getLong("Floor0")
                + " order=" + s.getCompound("Order0").getLong("Generation")
                + " receipt=" + d.getCompound("Receipt0").getLong("Generation"));
        for (int i = 0; i < 27; i++) {
            var a = i == 0 ? lot(from, HISTORY) : i == 2 ? new ItemStack(Items.CARROT, 11) : ItemStack.EMPTY;
            var b = i == 0 ? lot(to, HISTORY) : i == 2 ? new ItemStack(Items.APPLE, 9) : ItemStack.EMPTY;
            h.assertTrue(ItemStack.matches(a, source.getItem(i)) && ItemStack.matches(b, target.getItem(i)), "Stock " + i);
        }
        for (var pos : new BlockPos[]{SOURCE, TARGET})
            h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(5)).isEmpty(), "Spill");
    }

    void run(String phase, Path root) {
        var old = order(0, 1);
        var next = order(0, 2);
        switch (phase) {
            case "split" -> {
                h.assertTrue(reserve() && reserve() && !reserve(), "Reservation limit");
                stock(6, 0);
                FoodCrashGameTest.flush(h);
                FoodCrashGameTest.cut(root, phase, 86);
            }
            case "repair" -> {
                stock(6, 0);
                h.assertTrue(!reserve() && deliver(0, old) && deliver(1, order(1, 1)), "Lost reservation");
                d.put("Receipt1", old.copy()); // Inject a reused proof for the same goods, different lane.
                dirty();
                stock(6, 6);
                checkpoint();
                h.assertTrue(ack(0, old) && !ack(0, old), "Duplicate acknowledgement");
                pressure();
                checkpoint();
                h.assertTrue(retire(0) && !free(0), "Early slot reuse");
                FoodCrashGameTest.flush(h);
                h.assertTrue(reclaim(0), "Reclaim failed");
                FoodCrashGameTest.cut(root, phase, 87);
            }
            case "resume" -> {
                stock(6, 6);
                conflict();
                pressure();
                h.assertTrue(s.getLong("Floor0") == 0 && d.getLong("Floor0") == 1
                        && reclaim(0) && !reclaim(0) && reserve(), "Interrupted retirement");
                stock(3, 6);
                checkpoint();
                h.assertTrue(!deliver(0, old) && !ack(0, old) && deliver(0, next) && !deliver(0, next), "Stale delivery");
                checkpoint();
            }
            case "verify" -> stock(3, 9);
            default -> throw new IllegalArgumentException(phase);
        }
        conflict();
        pressure();
        h.assertTrue(s.getCompound("Order0").equals(next) && d.getCompound("Receipt0").equals(next)
                && !ack(0, old) && !deliver(0, old) && !deliver(0, next) && !reclaim(0), "Stale proof");
        if (phase.equals("verify")) h.assertTrue(ack(0, next) && !ack(0, next), "Exact receipt rejected");
        stock(3, 9);
        pressure();
        conflict();
        FoodCrashGameTest.flush(h);
        com.mojang.logging.LogUtils.getLogger().info("AF_CRASH PASS {} bounded generation=2 held=1 source=3 target=9", phase);
        h.succeed();
    }
}
