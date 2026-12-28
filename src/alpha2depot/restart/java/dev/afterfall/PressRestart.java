package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

/** Two wheel-driven presses interrupted on opposite sides of the conversion point. */
final class PressRestart {
    private final GameTestHelper h;
    private final BlockPos depot;
    private final BlockPos press;
    private final boolean before;
    private final Item ingot;
    private final Item sheet;
    private int stopped = -1;

    private PressRestart(GameTestHelper helper, boolean early) {
        h = helper;
        before = early;
        depot = new BlockPos(early ? 260 : 268, 72, 4);
        press = depot.above(2);
        ingot = early ? Items.IRON_INGOT : Items.COPPER_INGOT;
        sheet = BuiltInRegistries.ITEM.get(ResourceLocation.parse(early ? "create:iron_sheet" : "create:copper_sheet"));
        h.assertTrue(sheet != Items.AIR, "Missing sheet");
    }

    static void schedule(GameTestHelper h, String phase) {
        var early = new PressRestart(h, true);
        var late = new PressRestart(h, false);
        early.schedule(phase);
        late.schedule(phase);
        h.runAtTickTime(650, () -> {
            for (var lane : new PressRestart[]{early, late}) {
                if (phase.equals("block")) lane.paused();
                else lane.finished();
            }
            LogUtils.getLogger().info("AF_PRESS PASS {} lanes=2 drops=0", phase);
            DepotRestartGameTest.finish(h, phase);
        });
    }

    private void schedule(String phase) {
        switch (phase) {
            case "block" -> {
                install();
                h.runAtTickTime(60, () -> {
                    h.assertTrue(items().insertItem(0, new ItemStack(ingot), false).isEmpty(), "Rejected ingot");
                    stock(ingot);
                });
                for (int t = 61; t <= 340; t++) h.runAtTickTime(t, this::interrupt);
                h.runAtTickTime(400, this::paused);
            }
            case "release" -> {
                h.runAtTickTime(30, () -> {
                    var data = h.getLevel().getBlockEntity(depot).getPersistentData();
                    h.assertTrue(data.contains("StoppedAt", 3), "Missing progress checkpoint");
                    stopped = data.getInt("StoppedAt");
                    paused();
                });
                h.runAtTickTime(160, () -> {
                    paused();
                    drive();
                });
                h.runAtTickTime(530, this::finished);
            }
            case "verify" -> h.runAtTickTime(60, this::finished);
            default -> throw new IllegalArgumentException(phase);
        }
    }

    private void install() {
        var level = h.getLevel();
        h.assertTrue(level.isEmptyBlock(depot) && level.isEmptyBlock(press), "Dirty press site");
        level.setBlockAndUpdate(depot, WaterRig.state("create:depot"));
        level.setBlockAndUpdate(press, WaterRig.state("create:mechanical_press")
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH));
        wheels(h, press);
        drive();
    }

    static void wheels(GameTestHelper h, BlockPos press) {
        var level = h.getLevel();
        var wheel = WaterRig.state("create:water_wheel").setValue(BlockStateProperties.FACING, Direction.SOUTH);
        var glass = Blocks.GLASS.defaultBlockState();
        for (int z = 1; z <= 5; z++) {
            for (int x = -2; x <= 2; x++) {
                var p = press.offset(x, 1, z);
                if (z == 1 || z == 5 || Math.abs(x) == 2) level.setBlockAndUpdate(p, glass);
                else level.setBlockAndUpdate(p.below(), x == 0 ? wheel : glass);
            }
        }
        for (int z = 2; z <= 4; z++) level.setBlockAndUpdate(press.offset(-1, 1, z), Blocks.WATER.defaultBlockState());
    }

    private void drive() {
        h.getLevel().setBlockAndUpdate(press.south(), WaterRig.state("create:shaft")
                .setValue(BlockStateProperties.AXIS, Direction.Axis.Z));
    }

    private CompoundTag state() {
        var level = h.getLevel();
        var tag = level.getBlockEntity(press).saveWithFullMetadata(level.registryAccess());
        h.assertTrue(tag.contains("Ticks", 3) && tag.contains("Running", 1), "No press state");
        return tag;
    }

    private void interrupt() {
        if (stopped >= 0) return;
        var tag = state();
        int progress = tag.getInt("Ticks");
        if (!tag.getBoolean("Running") || progress < (before ? 40 : 150)) return;
        h.assertTrue(progress < (before ? 120 : 240), "Missed stop window");
        stock(before ? ingot : sheet);
        var level = h.getLevel();
        level.removeBlock(press.south(), false);
        stopped = progress;
        var be = level.getBlockEntity(depot);
        be.getPersistentData().putInt("StoppedAt", stopped);
        be.setChanged();
        LogUtils.getLogger().info("AF_PRESS interrupted before={} ticks={}", before, stopped);
    }

    private void paused() {
        var tag = state();
        h.assertTrue(stopped > 0 && h.getLevel().isEmptyBlock(press.south()) && tag.getBoolean("Running")
                && tag.getInt("Ticks") == stopped, "Changed paused press " + stopped + " vs " + tag.getInt("Ticks"));
        stock(before ? ingot : sheet);
    }

    private void finished() {
        h.assertTrue(!state().getBoolean("Running"), "Press did not finish");
        stock(sheet);
    }

    private IItemHandler items() {
        return h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, depot, Direction.UP);
    }

    private void stock(Item expected) {
        var inventory = items();
        int count = 0;
        for (int i = 0; i < inventory.getSlots(); i++) {
            var stack = inventory.getStackInSlot(i);
            if (stack.isEmpty()) continue;
            h.assertTrue(stack.is(expected), "Wrong press stock " + stack + " expected " + expected);
            count += stack.getCount();
        }
        h.assertTrue(count == 1 && h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(depot).inflate(3))
                .isEmpty(), "Lost or duplicate press stock " + count);
    }
}
