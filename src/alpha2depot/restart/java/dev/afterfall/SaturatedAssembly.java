package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.phys.AABB;

/** Saturated transport. Release two slots under redstone lock, then let vanilla ticks drain one stack and one inlet. */
final class SaturatedAssembly {
    private static final BlockPos STAGE = MaterialStarvation.CENTER.below(2);
    private static final BlockPos HOPPER = STAGE.below();
    private static final BlockPos TARGET = HOPPER.below();
    private static final BlockPos RESERVE = TARGET.east(4);
    private static final BlockPos LOCK = HOPPER.east();
    private final GameTestHelper h;
    private final MaterialStarvation rig;
    private final ItemStack inlet = new ItemStack(ShelterInlet.BLOCK.get());
    private final ItemStack stone = new ItemStack(Items.STONE, 64);
    private final ItemStack dirt = new ItemStack(Items.DIRT, 64);

    SaturatedAssembly(GameTestHelper helper) {
        h = helper;
        rig = new MaterialStarvation(h);
    }

    void run(String phase) {
        var flag = AfterfallConfig.ALPHA2_UTILITIES;
        boolean previous = flag.get();
        flag.set(true);
        var level = h.getLevel();
        switch (phase) {
            case "block" -> {
                rig.install();
                level.setBlockAndUpdate(TARGET, Blocks.BARREL.defaultBlockState());
                level.setBlockAndUpdate(RESERVE, Blocks.BARREL.defaultBlockState());
                level.setBlockAndUpdate(HOPPER, Blocks.HOPPER.defaultBlockState()
                        .setValue(HopperBlock.FACING, Direction.DOWN));
                for (int i = 0; i < 27; i++)
                    h.assertTrue(rig.port(TARGET).insertItem(i, stone.copy(), false).isEmpty(), "Target fill");
                for (int i = 0; i < 5; i++)
                    h.assertTrue(rig.port(HOPPER).insertItem(i, dirt.copy(), false).isEmpty(), "Hopper fill");
                h.runAtTickTime(100, () -> {
                    for (int i = 0; i < 9; i++) if (i != 4) rig.insert(i, false);
                    h.assertTrue(rig.port(STAGE).insertItem(0, inlet.copy(), true).isEmpty(), "Stage full");
                    rig.insert(4, false);
                });
                h.runAtTickTime(820, () -> audit(false, false));
            }
            case "release" -> {
                h.runAtTickTime(20, () -> {
                    audit(false, false);
                    level.setBlockAndUpdate(LOCK, Blocks.REDSTONE_BLOCK.defaultBlockState());
                });
                h.runAtTickTime(40, () -> {
                    h.assertTrue(!level.getBlockState(HOPPER).getValue(HopperBlock.ENABLED), "Lock failed");
                    for (int i = 0; i < 2; i++) {
                        var moved = rig.port(TARGET).extractItem(17 + i, 64, false);
                        h.assertTrue(ItemStack.matches(moved, stone)
                                && rig.port(RESERVE).insertItem(i, moved, false).isEmpty(), "Stone relocation");
                    }
                    audit(true, false);
                });
                h.runAtTickTime(160, () -> {
                    audit(true, false);
                    level.setBlockAndUpdate(LOCK, Blocks.AIR.defaultBlockState());
                });
                h.runAtTickTime(240, () -> {
                    h.assertTrue(level.getBlockState(HOPPER).getValue(HopperBlock.ENABLED), "Still locked");
                    int sent = rig.port(TARGET).getStackInSlot(17).getCount();
                    h.assertTrue(sent > 0 && sent < 64, "Missing partial drain");
                    check(STAGE, 0, inlet);
                    check(TARGET, 17, dirt.copyWithCount(sent));
                    check(TARGET, 18, ItemStack.EMPTY);
                    check(HOPPER, 0, dirt.copyWithCount(64 - sent));
                    for (int i = 1; i < 5; i++) check(HOPPER, i, dirt);
                    LogUtils.getLogger().info("AF_SATURATED partial={} remaining={}", sent, 320 - sent);
                });
                h.runAtTickTime(820, () -> audit(true, true));
            }
            case "verify" -> h.runAtTickTime(20, () -> audit(true, true));
            default -> throw new IllegalArgumentException(phase);
        }
        for (int i = 1; i < 940; i++) h.runAtTickTime(i, this::noDrops);
        h.runAtTickTime(940, () -> {
            boolean done = !phase.equals("block");
            audit(done, done);
            flag.set(previous);
            LogUtils.getLogger().info("AF_SATURATED PASS {} staged={} delivered={} dirt=320 stone=1728 drops=0",
                    phase, done ? 0 : 1, done ? 1 : 0);
            DepotRestartGameTest.finish(h, phase);
        });
    }

    private void noDrops() {
        h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(STAGE).inflate(7)).isEmpty(), "Spill");
    }

    private void check(BlockPos pos, int slot, ItemStack expected) {
        var actual = rig.port(pos).getStackInSlot(slot);
        h.assertTrue(ItemStack.matches(actual, expected), "Unexpected " + actual + " at " + pos + " slot " + slot);
    }

    private void audit(boolean open, boolean delivered) {
        var level = h.getLevel();
        for (int i = 0; i < 9; i++) {
            var pos = MaterialStarvation.cell(i);
            check(pos, 0, ItemStack.EMPTY);
            var tag = level.getBlockEntity(pos).saveWithFullMetadata(level.registryAccess());
            var grid = tag.getCompound("GroupedItems").getList("Grid", 10);
            for (int n = 0; n < grid.size(); n++)
                h.assertTrue(ItemStack.parseOptional(level.registryAccess(), grid.getCompound(n).getCompound("item"))
                        .isEmpty(), "Remaining assembly " + i);
        }
        for (int i = 0; i < 5; i++) check(HOPPER, i, delivered && i == 0 ? ItemStack.EMPTY : dirt);
        for (int i = 0; i < 27; i++) {
            check(STAGE, i, !delivered && i == 0 ? inlet : ItemStack.EMPTY);
            check(RESERVE, i, open && i < 2 ? stone : ItemStack.EMPTY);
            check(TARGET, i, !open || i < 17 || i > 18 ? stone : !delivered ? ItemStack.EMPTY : i == 17 ? dirt : inlet);
        }
        noDrops();
    }
}