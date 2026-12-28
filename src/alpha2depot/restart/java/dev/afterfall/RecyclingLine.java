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

/** Vanilla metal salvage with hopper feed, a powered belt and two filtered destinations. */
final class RecyclingLine {
    private static final BlockPos DRIVE = new BlockPos(261, 72, 5);
    private static final BlockPos END = DRIVE.east(5);
    private static final BlockPos RESERVE = DRIVE.north(3);
    private final GameTestHelper h;
    private final ItemStack gold = new ItemStack(Items.GOLD_NUGGET);
    private final ItemStack iron = new ItemStack(Items.IRON_NUGGET);
    private final ItemStack stone = new ItemStack(Items.STONE, 64);
    private BlockPos input, furnace, output, precious, metal;

    RecyclingLine(GameTestHelper helper) { h = helper; }

    void run(String phase) {
        switch (phase) {
            case "block" -> {
                var level = h.getLevel();
                var shaft = WaterRig.state("create:shaft").setValue(BlockStateProperties.AXIS, Direction.Axis.Z);
                level.setBlockAndUpdate(DRIVE, shaft);
                level.setBlockAndUpdate(END, shaft);
                BeltConnectorItem.createBelts(level, DRIVE, END);
                PressRestart.wheels(h, DRIVE);
                h.runAtTickTime(80, () -> level.setBlockAndUpdate(DRIVE.south(), shaft));
                h.runAtTickTime(140, this::install);
                h.runAtTickTime(880, () -> audit(false));
            }
            case "release" -> {
                h.runAtTickTime(60, () -> { locate(); audit(false); });
                h.runAtTickTime(160, () -> {
                    audit(false);
                    var moved = box(metal).removeItem(17, 64);
                    h.assertTrue(ItemStack.matches(moved, stone), "Wrong blocker");
                    box(RESERVE).setItem(0, moved);
                    box(RESERVE).setChanged();
                    box(metal).setChanged();
                });
                h.runAtTickTime(500, () -> audit(true));
            }
            case "verify" -> h.runAtTickTime(60, () -> { locate(); audit(true); });
            default -> throw new IllegalArgumentException(phase);
        }
        for (int t = 1; t < 940; t++) h.runAtTickTime(t, this::noDrops);
        h.runAtTickTime(940, () -> {
            boolean done = !phase.equals("block");
            audit(done);
            LogUtils.getLogger().info("AF_RECYCLE PASS {} gold=1 ironOnBelt={} ironSorted={} stone=1728 drops=0",
                    phase, done ? 0 : 1, done ? 1 : 0);
            DepotRestartGameTest.finish(h, phase);
        });
    }

    private BeltBlockEntity belt() { return (BeltBlockEntity) h.getLevel().getBlockEntity(DRIVE); }
    private Container box(BlockPos pos) { return (Container) h.getLevel().getBlockEntity(pos); }

    private void locate() {
        var dir = belt().getMovementFacing();
        for (int z = 0; z < 5; z++) {
            var pos = DRIVE.south(z);
            var be = h.getLevel().getBlockEntity(pos);
            if (be instanceof com.simibubi.create.content.kinetics.base.KineticBlockEntity node)
                LogUtils.getLogger().info("AF_RECYCLE drive={} rpm={} state={}", z, node.getSpeed(), node.getBlockState());
        }
        h.assertTrue(belt().getSpeed() != 0 && dir.getAxis() == Direction.Axis.X, "Belt drive unavailable");
        var first = dir == Direction.EAST ? DRIVE : END;
        output = first.relative(dir).above();
        furnace = output.above();
        input = furnace.above();
        precious = first.relative(dir, 3).above().north();
        metal = first.relative(dir, 6).above();
    }

    private void install() {
        locate();
        var level = h.getLevel();
        for (var pos : new BlockPos[]{precious, metal, RESERVE})
            level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(metal.below(), Blocks.STONE.defaultBlockState());
        for (int i = 0; i < 27; i++) box(metal).setItem(i, stone.copy());
        box(metal).setChanged();
        funnel(precious, Direction.SOUTH, gold);
        funnel(metal, belt().getMovementFacing().getOpposite(), iron);
        var hopper = Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.DOWN);
        level.setBlockAndUpdate(output, hopper);
        level.setBlockAndUpdate(furnace, Blocks.FURNACE.defaultBlockState());
        level.setBlockAndUpdate(input, hopper);
        box(furnace).setItem(1, new ItemStack(Items.COAL));
        box(input).setItem(0, new ItemStack(Items.GOLDEN_SHOVEL));
        box(input).setItem(1, new ItemStack(Items.IRON_SHOVEL));
        box(input).setChanged();
        box(furnace).setChanged();
    }

    private void funnel(BlockPos target, Direction face, ItemStack filter) {
        var level = h.getLevel();
        var pos = target.relative(face);
        var state = WaterRig.state("create:brass_belt_funnel")
                .setValue(BlockStateProperties.HORIZONTAL_FACING, face)
                .setValue(BeltFunnelBlock.SHAPE, BeltFunnelBlock.getShapeForPosition(level, pos, face, false));
        level.setBlockAndUpdate(pos, state);
        BlockEntityBehaviour.get(level, pos, FilteringBehaviour.TYPE).setFilter(filter.copy());
    }

    private void noDrops() {
        h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class,
                new AABB(DRIVE.east(2).above()).inflate(7)).isEmpty(), "Dropped scrap");
    }

    private void audit(boolean delivered) {
        var cargo = belt().getInventory().getTransportedItems();
        LogUtils.getLogger().info("AF_RECYCLE rpm={} feed={} furnace={} out={} cargo={} gold={} iron={}",
                belt().getSpeed(), box(input).getItem(0), box(furnace).getItem(2), box(output).getItem(0),
                cargo.stream().map(t -> t.stack.toString()).toList(), box(precious).getItem(0), box(metal).getItem(17));
        h.assertTrue(belt().getSpeed() != 0 && box(input).isEmpty() && box(furnace).isEmpty()
                && box(output).isEmpty(), "Unprocessed stock");
        h.assertTrue(delivered ? cargo.isEmpty() : cargo.size() == 1 && ItemStack.matches(cargo.get(0).stack, iron),
                "Incorrect belt inventory");
        for (int i = 0; i < 27; i++) {
            h.assertTrue(ItemStack.matches(box(precious).getItem(i), i == 0 ? gold : ItemStack.EMPTY)
                    && ItemStack.matches(box(metal).getItem(i), delivered && i == 17 ? iron : stone)
                    && ItemStack.matches(box(RESERVE).getItem(i), delivered && i == 0 ? stone : ItemStack.EMPTY),
                    "Misrouted salvage at " + i);
        }
        noDrops();
    }
}