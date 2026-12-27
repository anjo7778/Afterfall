package dev.afterfall;

import static dev.afterfall.ColdStorageExposure.Condition.*;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

/** One lot per dedicated slot. Scripted observation intervals, no freshness component or aging. */
final class FoodTransfer {
    private static final BlockPos A = new BlockPos(264, 72, 8);
    private static final BlockPos B = A.east(3);

    static void run(GameTestHelper h, String phase) {
        var level = h.getLevel();
        level.setChunkForced(A.getX() >> 4, A.getZ() >> 4, true);
        level.getChunkAt(A);
        if (phase.equals("outage")) {
            for (var pos : new BlockPos[]{A, B}) {
                h.assertTrue(level.isEmptyBlock(pos), "Expected fresh compartment");
                level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
            }
            store(h, A).setItem(0, lot(7));
            FoodRestartGameTest.save(store(h, A), ColdStorageExposure.start(100)
                    .observe(100, 120, COLD).observe(120, 180, WARM));
        }
        h.runAtTickTime(20, () -> {
            var source = port(h, A);
            var target = port(h, B);
            switch (phase) {
                case "outage" -> {
                    var prior = history(h, A);
                    var preview = source.extractItem(0, 3, true);
                    h.assertTrue(ItemStack.matches(preview, lot(3)) && target.insertItem(0, preview, true).isEmpty(),
                            "Preview rejected");
                    stock(h, 7, 0);
                    h.assertTrue(prior.equals(history(h, A)) && !store(h, B).getPersistentData().contains("Exposure"),
                            "Preview changed history");
                    var portion = source.extractItem(0, 3, false);
                    h.assertTrue(ItemStack.matches(portion, lot(3)) && target.insertItem(0, portion, false).isEmpty(),
                            "Split failed");
                    FoodRestartGameTest.save(store(h, B), prior);
                    h.assertTrue(prior.equals(history(h, A)) && compatibleHistory(h, A, B), "Reset at split");
                }
                case "return" -> {
                    stock(h, 4, 3);
                    var initial = new ColdStorageExposure(100, 180, 60, 0);
                    h.assertTrue(history(h, A).equals(initial) && history(h, B).equals(initial), "Lost split history");
                    FoodRestartGameTest.save(store(h, A), history(h, A).observe(180, 240, WARM));
                    FoodRestartGameTest.save(store(h, B), history(h, B).observe(200, 240, COLD));
                    diverged(h);
                }
                case "verify" -> {
                    diverged(h);
                    // Vanilla can merge the identical food. The opt-in route refuses conflicting histories.
                    var part = target.extractItem(0, 3, true);
                    h.assertTrue(ItemStack.matches(part, lot(3)) && source.insertItem(0, part, true).isEmpty(),
                            "Expected mechanically stackable lots");
                    h.assertTrue(!compatibleHistory(h, B, A), "Conflicting lots combined");
                    diverged(h);
                }
                default -> throw new IllegalArgumentException(phase);
            }
            stock(h, 4, 3);
            for (long ticket : level.getForcedChunks().toLongArray())
                level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
            level.getServer().saveEverything(true, true, true);
            LogUtils.getLogger().info("AF_FOOD PASS {} split=4+3 drops=0 A={} B={}", phase, history(h, A), history(h, B));
            h.succeed();
        });
    }

    private static boolean compatibleHistory(GameTestHelper h, BlockPos from, BlockPos to) {
        return history(h, from).equals(history(h, to));
    }

    private static void diverged(GameTestHelper h) {
        var a = history(h, A);
        var b = history(h, B);
        h.assertTrue(a.equals(new ColdStorageExposure(100, 240, 120, 0))
                && b.equals(new ColdStorageExposure(100, 240, 60, 20))
                && b.equals(b.observe(180, 240, COLD)) && a.equals(a.observe(180, 240, WARM)), "Lost exposure");
    }

    private static BarrelBlockEntity store(GameTestHelper h, BlockPos pos) {
        return (BarrelBlockEntity) h.getLevel().getBlockEntity(pos);
    }

    private static ColdStorageExposure history(GameTestHelper h, BlockPos pos) {
        return FoodRestartGameTest.read(store(h, pos));
    }

    private static IItemHandler port(GameTestHelper h, BlockPos pos) {
        return h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.UP);
    }

    private static ItemStack lot(int count) {
        var stack = new ItemStack(Items.BEEF, count);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Lot C"));
        return stack;
    }

    private static void stock(GameTestHelper h, int left, int right) {
        for (var pos : new BlockPos[]{A, B}) {
            var inventory = port(h, pos);
            for (int i = 0; i < inventory.getSlots(); i++) {
                int count = pos.equals(A) ? left : right;
                var expected = i == 0 && count > 0 ? lot(count) : ItemStack.EMPTY;
                h.assertTrue(ItemStack.matches(expected, inventory.getStackInSlot(i)), "Changed lot");
            }
        }
        h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(A).inflate(6)).isEmpty(), "Spill");
    }
}
