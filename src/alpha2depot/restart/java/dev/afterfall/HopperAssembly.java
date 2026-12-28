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

/** Only the hopper may export an inlet. The fixture moves one obstructing stack of stone. */
final class HopperAssembly {
    private static final BlockPos BUFFER = MaterialStarvation.CENTER.below(2);
    private static final BlockPos HOPPER = BUFFER.below();
    private static final BlockPos SHARED = HOPPER.below();
    private static final BlockPos RESERVE = SHARED.east(4);
    private static final int SLOT = 17;
    private final GameTestHelper h;
    private final MaterialStarvation rig;
    private final ItemStack inlet = new ItemStack(ShelterInlet.BLOCK.get());
    private final ItemStack stone = new ItemStack(Items.STONE, 64);

    HopperAssembly(GameTestHelper helper) {
        h = helper;
        rig = new MaterialStarvation(h);
    }

    void run(String phase) {
        var flag = AfterfallConfig.ALPHA2_UTILITIES;
        boolean previous = flag.get();
        flag.set(true);
        switch (phase) {
            case "block" -> {
                rig.install();
                var level = h.getLevel();
                level.setBlockAndUpdate(SHARED, Blocks.BARREL.defaultBlockState());
                level.setBlockAndUpdate(RESERVE, Blocks.BARREL.defaultBlockState());
                level.setBlockAndUpdate(HOPPER, Blocks.HOPPER.defaultBlockState()
                        .setValue(HopperBlock.FACING, Direction.DOWN));
                for (int i = 0; i < 27; i++)
                    h.assertTrue(rig.port(SHARED).insertItem(i, stone.copy(), false).isEmpty(), "Barrel setup");
                h.runAtTickTime(100, () -> {
                    for (int i = 0; i < 9; i++) if (i != 4) rig.insert(i, false);
                    h.assertTrue(rig.port(BUFFER).insertItem(0, inlet.copy(), true).isEmpty(), "Staging blocked");
                    rig.insert(4, false);
                });
                h.runAtTickTime(820, () -> audit(false));
            }
            case "release" -> {
                h.runAtTickTime(10, () -> audit(false));
                h.runAtTickTime(180, () -> {
                    audit(false);
                    var reserve = rig.port(RESERVE);
                    var source = rig.port(SHARED);
                    var preview = source.extractItem(SLOT, 64, true);
                    h.assertTrue(ItemStack.matches(preview, stone)
                            && reserve.insertItem(0, preview, true).isEmpty(), "No space for stone");
                    audit(false);
                    var moved = source.extractItem(SLOT, 64, false);
                    h.assertTrue(ItemStack.matches(moved, stone)
                            && reserve.insertItem(0, moved, false).isEmpty(), "Stone transfer failed");
                });
                h.runAtTickTime(240, () -> audit(true));
            }
            case "verify" -> h.runAtTickTime(10, () -> audit(true));
            default -> throw new IllegalArgumentException(phase);
        }
        for (int i = 1; i < 940; i++) h.runAtTickTime(i, this::noDrops);
        h.runAtTickTime(940, () -> {
            boolean delivered = !phase.equals("block");
            audit(delivered);
            flag.set(previous);
            LogUtils.getLogger().info("AF_HOPPER PASS {} hopper={} delivered={} stone=1728 drops=0",
                    phase, delivered ? 0 : 1, delivered ? 1 : 0);
            DepotRestartGameTest.finish(h, phase);
        });
    }

    private void noDrops() {
        h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(BUFFER).inflate(7)).isEmpty(), "Spill");
    }

    private void audit(boolean delivered) {
        var level = h.getLevel();
        for (int i = 0; i < 9; i++) {
            var pos = MaterialStarvation.cell(i);
            h.assertTrue(rig.port(pos).getStackInSlot(0).isEmpty(), "Unconsumed input " + i);
            var tag = level.getBlockEntity(pos).saveWithFullMetadata(level.registryAccess());
            var grid = tag.getCompound("GroupedItems").getList("Grid", 10);
            for (int n = 0; n < grid.size(); n++)
                h.assertTrue(ItemStack.parseOptional(level.registryAccess(), grid.getCompound(n).getCompound("item"))
                        .isEmpty(), "Remaining assembly " + i);
        }
        var hopper = rig.port(HOPPER);
        h.assertTrue(hopper.getSlots() == 5, "Unexpected hopper");
        for (int i = 0; i < 5; i++)
            h.assertTrue(ItemStack.matches(hopper.getStackInSlot(i), !delivered && i == 0 ? inlet : ItemStack.EMPTY),
                    "Hopper mismatch " + i);
        for (int i = 0; i < 27; i++) {
            var expected = delivered && i == SLOT ? inlet : stone;
            var reserve = delivered && i == 0 ? stone : ItemStack.EMPTY;
            h.assertTrue(rig.port(BUFFER).getStackInSlot(i).isEmpty()
                    && ItemStack.matches(rig.port(SHARED).getStackInSlot(i), expected)
                    && ItemStack.matches(rig.port(RESERVE).getStackInSlot(i), reserve), "Barrel mismatch " + i);
        }
        noDrops();
    }
}