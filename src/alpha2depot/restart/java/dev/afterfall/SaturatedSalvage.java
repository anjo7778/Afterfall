package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.kinetics.belt.BeltBlockEntity;
import com.simibubi.create.content.kinetics.belt.item.BeltConnectorItem;
import com.simibubi.create.content.logistics.funnel.BeltFunnelBlock;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.filtering.FilteringBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;

/** Single-batch admission with the side hopper and barrel both completely full. */
final class SaturatedSalvage {
    private static final BlockPos DRIVE = new BlockPos(261, 72, 5);
    private static final BlockPos END = DRIVE.east(5);
    private static final BlockPos RESERVE = DRIVE.north(3);
    private static final BlockPos FEED = DRIVE.offset(-2, 2, -1);
    private static final BlockPos SOURCE = FEED.east(2).above();
    private boolean sawGold, sawIron;
    private final GameTestHelper h;
    private final ItemStack gold = new ItemStack(Items.GOLD_NUGGET);
    private final ItemStack iron = new ItemStack(Items.IRON_NUGGET);
    private final ItemStack stone = new ItemStack(Items.STONE, 64);
    private BlockPos input, furnace, output, precious, metal;

    SaturatedSalvage(GameTestHelper helper) { h = helper; }

    void run(String phase) {
        switch (phase) {
            case "block" -> {
                var level = h.getLevel();
                var shaft = WaterRig.state("create:shaft").setValue(BlockStateProperties.AXIS, Direction.Axis.Z);
                level.setBlockAndUpdate(DRIVE, shaft);
                level.setBlockAndUpdate(END, shaft);
                BeltConnectorItem.createBelts(level, DRIVE, END);
                PressRestart.wheels(h, DRIVE);
                level.setBlockAndUpdate(FEED, shaft);
                level.setBlockAndUpdate(FEED.east(4), shaft);
                BeltConnectorItem.createBelts(level, FEED, FEED.east(4));
                PressRestart.wheels(h, FEED);
                h.runAtTickTime(80, () -> {
                    level.setBlockAndUpdate(DRIVE.south(), shaft);
                    level.setBlockAndUpdate(FEED.south(), shaft);
                });
                h.runAtTickTime(140, this::install);
                h.runAtTickTime(160, this::held);
                h.runAtTickTime(500, this::held);
            }
            case "release" -> {
                h.runAtTickTime(20, () -> {
                    locate();
                    held();
                    for (int i = 0; i < 6; i++) {
                        var moved = box(precious.below()).removeItem(17 + i, 64);
                        h.assertTrue(ItemStack.matches(moved, stone), "Missing blocker");
                        box(RESERVE).setItem(i, moved);
                    }
                    box(RESERVE).setChanged();
                    box(precious.below()).setChanged();
                    h.assertTrue(!room(), "Empty barrel slots must not bypass a full hopper");
                });
                h.runAtTickTime(100, () -> {
                    h.assertTrue(room() && box(precious).isEmpty(), "Side buffer failed to drain");
                    inputs();
                    storage(false, true);
                    h.getLevel().setBlockAndUpdate(SOURCE.above(), Blocks.AIR.defaultBlockState());
                });
                for (int i = 101; i < 500; i++) h.runAtTickTime(i, this::observe);
                h.runAtTickTime(920, () -> {
                    h.assertTrue(sawGold && sawIron, "Both tools must traverse the feed belt");
                    finished();
                });
            }
            case "verify" -> h.runAtTickTime(60, () -> { locate(); finished(); });
            default -> throw new IllegalArgumentException(phase);
        }
        for (int t = 1; t < 940; t++) h.runAtTickTime(t, this::noDrops);
        h.runAtTickTime(940, () -> {
            boolean done = !phase.equals("block");
            if (done) finished(); else held();
            LogUtils.getLogger().info("AF_SIDE_FULL PASS {} queued={} nuggets={} blockers=5 stone=1728 drops=0",
                    phase, done ? 0 : 2, done ? 2 : 0);
            DepotRestartGameTest.finish(h, phase);
        });
    }

    private final ItemStack[] blockers = {
            new ItemStack(Items.WOODEN_SHOVEL), new ItemStack(Items.WOODEN_PICKAXE),
            new ItemStack(Items.WOODEN_AXE), new ItemStack(Items.WOODEN_HOE), new ItemStack(Items.WOODEN_SWORD)
    };

    private BeltBlockEntity belt() { return (BeltBlockEntity) h.getLevel().getBlockEntity(DRIVE); }
    private Container box(BlockPos pos) { return (Container) h.getLevel().getBlockEntity(pos); }

    private void locate() {
        var dir = belt().getMovementFacing();
        h.assertTrue(belt().getSpeed() != 0 && dir.getAxis() == Direction.Axis.X, "Belt drive unavailable");
        h.assertTrue(dir == Direction.EAST && feed().getMovementFacing() == dir && feed().getSpeed() != 0,
                "Expected two eastbound belts");
        var first = DRIVE;
        output = first.relative(dir).above();
        furnace = output.above();
        input = furnace.above();
        precious = first.relative(dir, 3).above().north();
        metal = first.relative(dir, 6).above();
    }

    private void install() {
        locate();
        var level = h.getLevel();
        for (var pos : new BlockPos[]{precious.below(), metal, RESERVE})
            level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(metal.below(), Blocks.STONE.defaultBlockState());
        for (int i = 0; i < 27; i++) box(precious.below()).setItem(i, stone.copy());
        box(precious.below()).setChanged();
        level.setBlockAndUpdate(precious, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.DOWN));
        funnel(precious, Direction.SOUTH, gold);
        funnel(metal, belt().getMovementFacing().getOpposite(), iron);
        var hopper = Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.DOWN);
        level.setBlockAndUpdate(output, hopper);
        level.setBlockAndUpdate(furnace, Blocks.FURNACE.defaultBlockState());
        level.setBlockAndUpdate(input, hopper);
        level.setBlockAndUpdate(SOURCE, hopper);
        funnel(input, Direction.NORTH, ItemStack.EMPTY);
        level.setBlockAndUpdate(FEED.east(5), Blocks.STONE.defaultBlockState());
        for (int i = 0; i < 5; i++) box(precious).setItem(i, blockers[i].copy());
        box(precious).setChanged();
        if (!room()) level.setBlockAndUpdate(SOURCE.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        box(furnace).setItem(1, new ItemStack(Items.COAL));
        box(SOURCE).setItem(0, new ItemStack(Items.GOLDEN_SHOVEL));
        box(SOURCE).setItem(1, new ItemStack(Items.IRON_SHOVEL));
        box(SOURCE).setChanged();
        box(furnace).setChanged();
    }

    private void funnel(BlockPos target, Direction face, ItemStack filter) {
        var level = h.getLevel();
        var pos = target.relative(face);
        var state = WaterRig.state("create:brass_belt_funnel")
                .setValue(BlockStateProperties.HORIZONTAL_FACING, face)
                .setValue(BeltFunnelBlock.SHAPE, BeltFunnelBlock.getShapeForPosition(level, pos, face, false));
        level.setBlockAndUpdate(pos, state);
        if (!filter.isEmpty()) BlockEntityBehaviour.get(level, pos, FilteringBehaviour.TYPE).setFilter(filter.copy());
    }

    private void noDrops() {
        h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class,
                new AABB(DRIVE.east(2).above()).inflate(7)).isEmpty(), "Dropped scrap");
    }

    private BeltBlockEntity feed() { return (BeltBlockEntity) h.getLevel().getBlockEntity(FEED); }

    private void observe() {
        for (var cargo : feed().getInventory().getTransportedItems()) {
            if (cargo.stack.isEmpty()) continue;
            if (ItemStack.matches(cargo.stack, new ItemStack(Items.GOLDEN_SHOVEL))) sawGold = true;
            else if (ItemStack.matches(cargo.stack, new ItemStack(Items.IRON_SHOVEL))) sawIron = true;
            else h.fail("Unexpected tool on feed belt");
        }
    }

    private boolean room() {
        var port = h.getLevel().getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,
                precious, Direction.SOUTH);
        h.assertTrue(port != null && port.getSlots() == 5, "Missing side port");
        for (int i = 0; i < 5; i++) if (port.insertItem(i, gold.copy(), true).isEmpty()) return true;
        return false;
    }

    private void check(BlockPos pos, int slot, ItemStack expected) {
        var actual = box(pos).getItem(slot);
        h.assertTrue(ItemStack.matches(actual, expected), "Unexpected " + actual + " at " + pos + " slot " + slot);
    }

    private void inputs() {
        h.assertTrue(!h.getLevel().getBlockState(SOURCE).getValue(HopperBlock.ENABLED), "Feed unlocked early");
        check(SOURCE, 0, new ItemStack(Items.GOLDEN_SHOVEL));
        check(SOURCE, 1, new ItemStack(Items.IRON_SHOVEL));
        for (int i = 2; i < 5; i++) check(SOURCE, i, ItemStack.EMPTY);
        check(furnace, 0, ItemStack.EMPTY);
        check(furnace, 1, new ItemStack(Items.COAL));
        check(furnace, 2, ItemStack.EMPTY);
    }

    private void storage(boolean done, boolean drained) {
        h.assertTrue(belt().getSpeed() != 0 && feed().getSpeed() != 0
                && feed().getInventory().getTransportedItems().isEmpty()
                && belt().getInventory().getTransportedItems().isEmpty()
                && box(input).isEmpty() && box(output).isEmpty(), "Unexpected transport stock or outage");
        for (int i = 0; i < 5; i++) check(precious, i, drained ? ItemStack.EMPTY : blockers[i]);
        for (int i = 0; i < 27; i++) {
            var expected = !drained || i < 17 || i > 22 ? stone
                    : i < 22 ? blockers[i - 17] : done ? gold : ItemStack.EMPTY;
            check(precious.below(), i, expected);
            check(metal, i, done && i == 0 ? iron : ItemStack.EMPTY);
            check(RESERVE, i, drained && i < 6 ? stone : ItemStack.EMPTY);
        }
        noDrops();
    }

    private void held() {
        h.assertTrue(!room(), "Unexpected side capacity");
        inputs();
        storage(false, false);
    }

    private void finished() {
        h.assertTrue(box(SOURCE).isEmpty() && box(furnace).isEmpty(), "Unprocessed tools");
        storage(true, true);
    }
}