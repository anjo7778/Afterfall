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

/** Experimental private journal. Acknowledgement changes status only, never visible inventory. */
final class HeldCustody {
    private static final BlockPos FROM = new BlockPos(264, 72, 8);
    private static final BlockPos TO = FROM.east(1024);
    private static final ColdStorageExposure A = new ColdStorageExposure(100, 240, 120, 0);
    private static final ColdStorageExposure B = new ColdStorageExposure(100, 240, 60, 20);
    private static final int COUNT = 5;
    private static final String HELD = "held";
    private static final String SETTLED = "settled";

    static void run(GameTestHelper h, String phase, Path root) {
        boolean seed = phase.equals("split");
        boolean verify = phase.equals("verify");
        boolean interrupt = phase.equals("repair");
        h.assertTrue(seed || verify || interrupt || phase.equals("resume"), "Bad custody phase");
        var sender = open(h, FROM, seed);
        if (seed) {
            var receiver = open(h, TO, true);
            initialize(h, sender, receiver);
            stock(h, sender, receiver);
            records(h, sender, false);
            h.runAtTickTime(20, () -> {
                FoodCrashGameTest.flush(h);
                FoodCrashGameTest.cut(root, phase, 86);
            });
            return;
        }
        h.runAtTickTime(20, () -> {
            records(h, sender, verify);
            var saved = image(h, sender);
            h.assertTrue(!loaded(h), "Destination should start unloaded");
            for (int i = 0; i < COUNT; i++)
                h.assertTrue(!settle(h, sender, i), "Release without live proof");
            h.assertTrue(!loaded(h) && saved.equals(image(h, sender)), "Retry changed custody or loaded target");
        });
        h.runAtTickTime(80, () -> {
            var receiver = open(h, TO, false);
            stock(h, sender, receiver);
            var targetImage = image(h, receiver);
            // An earlier receipt for the same cargo, missing proof, wrong exposure and wrong sender.
            for (int i = 1; i < COUNT; i++) {
                var before = image(h, sender);
                h.assertTrue(!settle(h, sender, i) && before.equals(image(h, sender)), "Changed held entry " + i);
            }
            h.assertTrue(settle(h, sender, 0) == !verify, "Wrong acknowledgement count");
            h.assertTrue(!settle(h, sender, 0), "Duplicate acknowledgement");
            records(h, sender, true);
            stock(h, sender, receiver);
            h.assertTrue(targetImage.equals(image(h, receiver)), "Acknowledgement rewrote target");
            System.out.println("AF_CUSTODY " + phase + " held=4 settled=1 new=" + (verify ? 0 : 1));
            if (interrupt) {
                // The only valid transition has occurred in memory but has not been flushed.
                FoodCrashGameTest.cut(root, phase, 87);
                return;
            }
            FoodCrashGameTest.flush(h);
            com.mojang.logging.LogUtils.getLogger().info("AF_CRASH PASS {} custody held=4 settled=1 drops=0", phase);
            h.succeed();
        });
    }

    private static void initialize(GameTestHelper h, BarrelBlockEntity sender, BarrelBlockEntity receiver) {
        var s = sender.getPersistentData();
        var d = receiver.getPersistentData();
        s.putUUID("Installation", UUID.randomUUID());
        d.putUUID("Installation", UUID.randomUUID());
        for (int i = 0; i < COUNT; i++) {
            var order = new CompoundTag();
            order.putInt("Version", 1);
            order.putInt("Sequence", i + 1);
            order.putUUID("Transfer", UUID.randomUUID());
            order.putUUID("From", s.getUUID("Installation"));
            order.putUUID("To", d.getUUID("Installation"));
            sender.setItem(i, lot(3, A));
            var stack = sender.removeItem(i, 3);
            order.put("Cargo", stack.save(h.getLevel().registryAccess()));
            receiver.setItem(i, stack);
            var entry = new CompoundTag();
            entry.put("Order", order.copy());
            entry.putString("Status", HELD);
            s.put("Entry" + i, entry);
            if (i == 2) continue;
            var receipt = i == 1 ? d.getCompound("Receipt0").copy() : order.copy();
            if (i == 3) receipt.put("Cargo", lot(3, B).save(h.getLevel().registryAccess()));
            if (i == 4) receipt.putUUID("From", UUID.randomUUID());
            d.put("Receipt" + i, receipt);
        }
        // Consumed after delivery. A lookalike and unrelated stock remain in the sender.
        receiver.removeItem(0, 3);
        receiver.setItem(0, new ItemStack(Items.APPLE, 9));
        sender.setItem(0, lot(3, A));
        sender.setItem(1, new ItemStack(Items.CARROT, 11));
        sender.setChanged();
        receiver.setChanged();
    }

    private static boolean settle(GameTestHelper h, BarrelBlockEntity sender, int index) {
        if (!loaded(h) || sender.isRemoved() || sender != h.getLevel().getBlockEntity(FROM)
                || !(h.getLevel().getBlockEntity(TO) instanceof BarrelBlockEntity receiver) || receiver.isRemoved())
            return false;
        var s = sender.getPersistentData();
        var d = receiver.getPersistentData();
        var entry = s.getCompound("Entry" + index);
        var order = entry.getCompound("Order");
        if (!HELD.equals(entry.getString("Status")) || order.getInt("Version") != 1
                || order.getInt("Sequence") != index + 1 || !order.hasUUID("Transfer")
                || !s.hasUUID("Installation") || !d.hasUUID("Installation")
                || !order.hasUUID("From") || !order.hasUUID("To")
                || !s.getUUID("Installation").equals(order.getUUID("From"))
                || !d.getUUID("Installation").equals(order.getUUID("To"))
                || !order.equals(d.getCompound("Receipt" + index))
                || ItemStack.parseOptional(h.getLevel().registryAccess(), order.getCompound("Cargo")).isEmpty())
            return false;
        entry.putString("Status", SETTLED);
        sender.setChanged();
        return true;
    }

    private static void records(GameTestHelper h, BarrelBlockEntity sender, boolean settled) {
        var seen = new java.util.HashSet<UUID>();
        for (int i = 0; i < COUNT; i++) {
            var entry = sender.getPersistentData().getCompound("Entry" + i);
            var order = entry.getCompound("Order");
            var payload = ItemStack.parseOptional(h.getLevel().registryAccess(), order.getCompound("Cargo"));
            h.assertTrue(order.getInt("Version") == 1 && order.getInt("Sequence") == i + 1
                    && seen.add(order.getUUID("Transfer")) && ItemStack.matches(payload, lot(3, A))
                    && entry.getString("Status").equals(settled && i == 0 ? SETTLED : HELD), "Bad journal " + i);
        }
    }

    private static void stock(GameTestHelper h, BarrelBlockEntity s, BarrelBlockEntity d) {
        for (int i = 0; i < 27; i++) {
            var a = i == 0 ? lot(3, A) : i == 1 ? new ItemStack(Items.CARROT, 11) : ItemStack.EMPTY;
            var b = i == 0 ? new ItemStack(Items.APPLE, 9) : i < COUNT ? lot(3, A) : ItemStack.EMPTY;
            h.assertTrue(ItemStack.matches(s.getItem(i), a) && ItemStack.matches(d.getItem(i), b), "Changed slot " + i);
        }
        for (var pos : new BlockPos[]{FROM, TO})
            h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(4)).isEmpty(), "Spill");
    }

    private static CompoundTag image(GameTestHelper h, BarrelBlockEntity barrel) {
        return barrel.saveWithFullMetadata(h.getLevel().registryAccess()).copy();
    }

    private static boolean loaded(GameTestHelper h) {
        return h.getLevel().getChunkSource().getChunkNow(TO.getX() >> 4, TO.getZ() >> 4) != null;
    }

    private static BarrelBlockEntity open(GameTestHelper h, BlockPos pos, boolean seed) {
        var level = h.getLevel();
        level.setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
        level.getChunkAt(pos);
        if (seed) {
            h.assertTrue(level.isEmptyBlock(pos), "Dirty site");
            level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
        }
        return (BarrelBlockEntity) level.getBlockEntity(pos);
    }
}
