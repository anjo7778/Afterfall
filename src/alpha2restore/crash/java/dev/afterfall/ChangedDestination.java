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

/** Destination-first crash. Pending custody is private, never a claim on visible slots. */
final class ChangedDestination {
    private static final ColdStorageExposure A = new ColdStorageExposure(100, 240, 120, 0);
    private static final ColdStorageExposure B = new ColdStorageExposure(100, 240, 60, 20);
    private enum Case { CONSUMED, RESTOCKED, REPLACED, OLD_RECEIPT, WRONG_HISTORY, MISSING }
    private enum Result { ACK, HELD, DONE }

    static void run(GameTestHelper h, String phase, Path root) {
        var level = h.getLevel();
        boolean seed = phase.equals("split");
        boolean verify = phase.equals("verify");
        h.assertTrue(seed || verify || phase.equals("resume"), "Wrong phase");
        for (var c : Case.values()) {
            var pos = position(c);
            for (var at : new BlockPos[]{pos, pos.east(1024)}) {
                level.setChunkForced(at.getX() >> 4, at.getZ() >> 4, true);
                level.getChunkAt(at);
                if (seed) {
                    h.assertTrue(level.isEmptyBlock(at), "Dirty fixture");
                    level.setBlockAndUpdate(at, Blocks.BARREL.defaultBlockState());
                }
            }
            if (seed) deliver(h, pos);
        }
        h.runAtTickTime(20, () -> {
            if (seed) {
                FoodCrashGameTest.flush(h);
                for (var c : Case.values()) {
                    var pos = position(c);
                    h.assertTrue(reconcile(barrel(h, pos), barrel(h, pos.east(1024))) == Result.ACK, "Seed receipt");
                }
                FoodCrashGameTest.cut(root, phase, 86);
                return;
            }
            for (var c : Case.values()) {
                var pos = position(c);
                var source = barrel(h, pos);
                var target = barrel(h, pos.east(1024));
                boolean acknowledged = c == Case.CONSUMED || c == Case.RESTOCKED;
                if (!verify) {
                    h.assertTrue(source.getPersistentData().contains("Pending", 10), "Expected interrupted ack");
                    inventory(h, source);
                    inventory(h, target, lot(3, A), lot(2, B));
                    // Legitimate unrelated stock, including a lookalike of the original cargo.
                    source.setItem(2, lot(3, A));
                    source.setItem(3, new ItemStack(Items.CARROT, 11));
                    target = modify(h, c, target);
                }
                check(h, c, source, target);
                var before = target.saveWithFullMetadata(level.registryAccess());
                var prior = source.saveWithFullMetadata(level.registryAccess());
                var expected = acknowledged ? (verify ? Result.DONE : Result.ACK) : Result.HELD;
                h.assertTrue(reconcile(source, target) == expected, "Incorrect disposition " + c);
                h.assertTrue(reconcile(source, target) == (acknowledged ? Result.DONE : Result.HELD), "Replay " + c);
                h.assertTrue(before.equals(target.saveWithFullMetadata(level.registryAccess())), "Target changed");
                if (!acknowledged || verify)
                    h.assertTrue(prior.equals(source.saveWithFullMetadata(level.registryAccess())), "Source changed");
                h.assertTrue(source.getPersistentData().contains("Pending", 10) == !acknowledged, "Custody changed");
                check(h, c, source, target);
                System.out.println("AF_CHANGED " + phase + " " + c + " " + expected);
            }
            FoodCrashGameTest.flush(h);
            com.mojang.logging.LogUtils.getLogger().info("AF_CRASH PASS {} changed acknowledged=2 held=4 drops=0", phase);
            h.succeed();
        });
    }

    private static BlockPos position(Case c) {
        return new BlockPos(264, 72, 8 + 64 * c.ordinal());
    }

    private static BarrelBlockEntity barrel(GameTestHelper h, BlockPos pos) {
        return (BarrelBlockEntity) h.getLevel().getBlockEntity(pos);
    }

    private static void deliver(GameTestHelper h, BlockPos pos) {
        var source = barrel(h, pos);
        var target = barrel(h, pos.east(1024));
        var intent = new CompoundTag();
        intent.putUUID("Transfer", UUID.randomUUID());
        intent.putUUID("From", UUID.randomUUID());
        intent.putUUID("To", UUID.randomUUID());
        source.getPersistentData().putUUID("Installation", intent.getUUID("From"));
        target.getPersistentData().putUUID("Installation", intent.getUUID("To"));
        for (int i = 0; i < 2; i++) {
            source.setItem(i, i == 0 ? lot(3, A) : lot(2, B));
            var part = source.removeItem(i, 64);
            intent.put("Cargo" + i, part.save(h.getLevel().registryAccess()));
            target.setItem(i, part);
        }
        source.getPersistentData().put("Pending", intent.copy());
        target.getPersistentData().put("Receipt", intent.copy());
        source.setChanged();
        target.setChanged();
    }

    private static BarrelBlockEntity modify(GameTestHelper h, Case c, BarrelBlockEntity target) {
        var data = target.getPersistentData();
        switch (c) {
            case CONSUMED -> {
                target.removeItem(0, 3);
                target.removeItem(1, 2);
            }
            case RESTOCKED -> {
                target.removeItem(0, 2);
                target.setItem(1, new ItemStack(Items.POTATO, 13));
            }
            case REPLACED -> {
                var at = target.getBlockPos();
                var receipt = data.getCompound("Receipt").copy();
                target.clearContent();
                h.getLevel().removeBlock(at, false);
                h.getLevel().setBlockAndUpdate(at, Blocks.BARREL.defaultBlockState());
                var replacement = barrel(h, at);
                h.assertTrue(replacement != target && target.isRemoved(), "Expected distinct replacement");
                replacement.getPersistentData().putUUID("Installation", UUID.randomUUID());
                replacement.getPersistentData().put("Receipt", receipt);
                replacement.setItem(0, new ItemStack(Items.APPLE, 9));
                target = replacement;
            }
            case OLD_RECEIPT -> data.getCompound("Receipt").putUUID("Transfer", UUID.randomUUID());
            case WRONG_HISTORY -> data.getCompound("Receipt").put("Cargo0", lot(3, B).save(h.getLevel().registryAccess()));
            case MISSING -> data.remove("Receipt");
        }
        target.setChanged();
        return target;
    }

    private static Result reconcile(BarrelBlockEntity source, BarrelBlockEntity target) {
        var s = source.getPersistentData();
        var d = target.getPersistentData();
        if (!s.contains("Pending")) return Result.DONE;
        var order = s.getCompound("Pending");
        if (source.isRemoved() || target.isRemoved() || !order.hasUUID("Transfer")
                || !order.hasUUID("From") || !order.hasUUID("To")
                || !order.contains("Cargo0", 10) || !order.contains("Cargo1", 10)
                || !s.hasUUID("Installation") || !d.hasUUID("Installation")
                || !order.getUUID("From").equals(s.getUUID("Installation"))
                || !order.getUUID("To").equals(d.getUUID("Installation"))
                || !order.equals(d.getCompound("Receipt"))) return Result.HELD;
        s.remove("Pending");
        source.setChanged();
        return Result.ACK;
    }

    private static void check(GameTestHelper h, Case c, BarrelBlockEntity source, BarrelBlockEntity target) {
        inventory(h, source, ItemStack.EMPTY, ItemStack.EMPTY, lot(3, A), new ItemStack(Items.CARROT, 11));
        switch (c) {
            case CONSUMED -> inventory(h, target);
            case RESTOCKED -> inventory(h, target, lot(1, A), new ItemStack(Items.POTATO, 13));
            case REPLACED -> inventory(h, target, new ItemStack(Items.APPLE, 9));
            default -> inventory(h, target, lot(3, A), lot(2, B));
        }
    }

    private static void inventory(GameTestHelper h, BarrelBlockEntity store, ItemStack... expected) {
        h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class,
                new AABB(store.getBlockPos()).inflate(5)).isEmpty(), "Spill");
        for (int i = 0; i < 27; i++)
            h.assertTrue(ItemStack.matches(i < expected.length ? expected[i] : ItemStack.EMPTY, store.getItem(i)),
                    "Unrelated stock changed at " + store.getBlockPos() + "/" + i);
    }
}
