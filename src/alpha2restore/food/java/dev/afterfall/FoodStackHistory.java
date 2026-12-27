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
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

/** Only the exposure component differs. No per-lot nonce, freshness field or external provider. */
final class FoodStackHistory {
    private static final BlockPos TARGET = new BlockPos(264, 72, 8);
    private static final BlockPos HOPPER = TARGET.above();
    private static final BlockPos RESERVE = TARGET.east(3);
    private static final ColdStorageExposure A = new ColdStorageExposure(100, 240, 120, 0);
    private static final ColdStorageExposure B = new ColdStorageExposure(100, 240, 60, 20);
    private static final String KEY = "afterfall:trial_exposure";

    private static ItemStack lot(int count, ColdStorageExposure history) {
        if (count == 0) return ItemStack.EMPTY;
        var food = new ItemStack(Items.BEEF, count);
        var data = new CompoundTag();
        data.putString("other", "retained");
        food.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        CustomData.update(DataComponents.CUSTOM_DATA, food, tag -> tag.putLongArray(KEY,
                new long[]{history.startTick(), history.throughTick(), history.warmTicks(), history.unknownTicks()}));
        return food;
    }

    static void run(GameTestHelper h, String phase) {
        var level = h.getLevel();
        level.setChunkForced(TARGET.getX() >> 4, TARGET.getZ() >> 4, true);
        level.getChunkAt(TARGET);
        if (phase.equals("outage")) {
            for (var pos : new BlockPos[]{TARGET, HOPPER, RESERVE}) {
                h.assertTrue(level.isEmptyBlock(pos), "Expected fresh site");
                level.setBlockAndUpdate(pos, pos.equals(HOPPER)
                        ? Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.DOWN)
                                .setValue(HopperBlock.ENABLED, true)
                        : Blocks.BARREL.defaultBlockState());
            }
            var target = port(h, TARGET);
            var a = lot(6, A);
            var b = lot(5, B);
            put(h, port(h, HOPPER), 0, a.split(2));
            put(h, port(h, HOPPER), 1, b.split(3));
            put(h, target, 0, a);
            put(h, port(h, RESERVE), 0, b);
            for (int i = 1; i < 27; i++) put(h, target, i, stone());
            h.assertTrue(ItemStack.matches(target.insertItem(0, lot(1, B), true), lot(1, B))
                    && target.insertItem(0, lot(1, A), true).isEmpty(), "Preview ignored exposure");
            check(h, 4, 2, 3, 0, 2, false);
        }
        switch (phase) {
            case "outage" -> {
                for (int t : new int[]{10, 30, 60, 90, 120, 150}) {
                    h.runAtTickTime(t, () -> {
                        int count = port(h, TARGET).getStackInSlot(0).getCount();
                        h.assertTrue(count >= 4 && count <= 6, "Invalid hopper progress");
                        check(h, count, 6 - count, 3, 0, 2, false);
                    });
                }
                h.runAtTickTime(180, () -> check(h, 6, 0, 3, 0, 2, false));
            }
            case "return" -> {
                h.runAtTickTime(20, () -> check(h, 6, 0, 3, 0, 2, false));
                h.runAtTickTime(80, () -> {
                    check(h, 6, 0, 3, 0, 2, false);
                    var target = port(h, TARGET);
                    var reserve = port(h, RESERVE);
                    var portion = reserve.extractItem(0, 2, false);
                    var refused = target.insertItem(0, portion, false);
                    h.assertTrue(ItemStack.matches(refused, lot(2, B)), "Mismatched lot accepted");
                    put(h, reserve, 0, refused);
                    put(h, reserve, 1, target.extractItem(1, 64, false));
                    check(h, 6, 0, 3, 0, 2, true);
                });
                h.runAtTickTime(150, () -> {
                    check(h, 6, 0, 0, 3, 2, true);
                    put(h, port(h, TARGET), 1, port(h, RESERVE).extractItem(0, 2, false));
                    check(h, 6, 0, 0, 5, 0, true);
                });
            }
            case "verify" -> h.runAtTickTime(20, () -> check(h, 6, 0, 0, 5, 0, true));
            default -> throw new IllegalArgumentException(phase);
        }
        h.runAtTickTime(200, () -> {
            boolean blocked = phase.equals("outage");
            if (blocked) check(h, 6, 0, 3, 0, 2, false);
            else check(h, 6, 0, 0, 5, 0, true);
            for (long ticket : level.getForcedChunks().toLongArray())
                level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
            level.getServer().saveEverything(true, true, true);
            LogUtils.getLogger().info("AF_FOOD PASS {} stack A=6 B=5 hopperB={} stone=1664 drops=0",
                    phase, blocked ? 3 : 0);
            h.succeed();
        });
    }

    private static IItemHandler port(GameTestHelper h, BlockPos pos) {
        return h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.UP);
    }

    private static void put(GameTestHelper h, IItemHandler target, int slot, ItemStack stack) {
        h.assertTrue(!stack.isEmpty() && target.insertItem(slot, stack, false).isEmpty(), "Insert rejected");
    }

    private static ItemStack stone() { return new ItemStack(Items.STONE, 64); }

    private static void check(GameTestHelper h, int a, int ha, int hb, int b, int rb, boolean open) {
        var target = port(h, TARGET);
        var hopper = port(h, HOPPER);
        var reserve = port(h, RESERVE);
        h.assertTrue(a + ha == 6 && hb + b + rb == 5 && target.getSlots() == 27 && reserve.getSlots() == 27
                && hopper.getSlots() == 5 && h.getLevel().getEntitiesOfClass(ItemEntity.class,
                        new AABB(TARGET).inflate(6)).isEmpty(), "Inventory or drop mismatch");
        LogUtils.getLogger().info("AF_HOPPER cooldown={}", h.getLevel().getBlockEntity(HOPPER)
                .saveWithFullMetadata(h.getLevel().registryAccess()).getInt("TransferCooldown"));
        LogUtils.getLogger().info("AF_STACK tick={} state={} target={} hopper={} / {} reserve={}",
                h.getLevel().getGameTime(), h.getLevel().getBlockState(HOPPER), target.getStackInSlot(0),
                hopper.getStackInSlot(0), hopper.getStackInSlot(1), reserve.getStackInSlot(0));
        for (int i = 0; i < 27; i++) {
            exact(h, target, i, i == 0 ? lot(a, A) : i == 1 && open ? lot(b, B) : stone());
            exact(h, reserve, i, i == 0 ? lot(rb, B) : i == 1 && open ? stone() : ItemStack.EMPTY);
            if (i < 5) exact(h, hopper, i, i == 0 ? lot(ha, A) : i == 1 ? lot(hb, B) : ItemStack.EMPTY);
        }
    }

    private static void exact(GameTestHelper h, IItemHandler handler, int slot, ItemStack expected) {
        var actual = handler.getStackInSlot(slot);
        h.assertTrue(ItemStack.matches(expected, actual), "Changed stack at " + slot + " expected " + expected
                + " got " + actual + " actual components " + actual.getComponents());
        if (!actual.is(Items.BEEF)) return;
        var tag = actual.get(DataComponents.CUSTOM_DATA).copyTag();
        var values = tag.getLongArray(KEY);
        h.assertTrue(values.length == 4 && tag.getString("other").equals("retained"), "Missing batch data");
        var history = new ColdStorageExposure(values[0], values[1], values[2], values[3]);
        h.assertTrue(history.equals(A) || history.equals(B), "Invalid history");
    }
}
