package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.kinetics.crafter.MechanicalCrafterBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

/** Eight real ingredients wait under power. Only a glass block is supplied after reload. */
final class MaterialStarvation {
    private static final BlockPos CENTER = new BlockPos(264, 72, 5);
    private static final Item[] RECIPE = {
            Items.IRON_INGOT, Items.COPPER_INGOT, Items.IRON_INGOT,
            Items.REDSTONE, Items.GLASS, Items.REDSTONE,
            Items.IRON_INGOT, Items.COPPER_INGOT, Items.IRON_INGOT
    };
    private final GameTestHelper h;

    MaterialStarvation(GameTestHelper helper) { h = helper; }

    void run(String phase) {
        var flag = AfterfallConfig.ALPHA2_UTILITIES;
        boolean previous = flag.get();
        flag.set(true);
        switch (phase) {
            case "block" -> {
                install();
                h.runAtTickTime(100, () -> {
                    for (int i = 0; i < RECIPE.length; i++) if (i != 4) insert(i, false);
                    audit(false);
                });
                for (int t : new int[]{200, 400, 600, 800}) h.runAtTickTime(t, () -> audit(false));
            }
            case "release" -> {
                h.runAtTickTime(100, () -> audit(false));
                h.runAtTickTime(160, () -> {
                    insert(4, true);
                    audit(false);
                    insert(4, false);
                });
                h.runAtTickTime(820, () -> audit(true));
            }
            case "verify" -> {
                h.runAtTickTime(100, () -> audit(true));
                h.runAtTickTime(500, () -> audit(true));
            }
            default -> throw new IllegalArgumentException(phase);
        }
        h.runAtTickTime(940, () -> {
            audit(!phase.equals("block"));
            flag.set(previous);
            LogUtils.getLogger().info("AF_MATERIAL PASS {} powered=9 remaining={} output={} drops=0",
                    phase, phase.equals("block") ? 8 : 0, phase.equals("block") ? 0 : 1);
            DepotRestartGameTest.finish(h, phase);
        });
    }

    private static BlockPos cell(int i) { return CENTER.offset(i % 3 - 1, 1 - i / 3, 0); }

    private void install() {
        var level = h.getLevel();
        level.setBlockAndUpdate(CENTER.below(2), Blocks.BARREL.defaultBlockState());
        for (int i = 0; i < RECIPE.length; i++) {
            int x = i % 3 - 1;
            var target = x == 0 ? Direction.DOWN : x < 0 ? Direction.EAST : Direction.WEST;
            level.setBlockAndUpdate(cell(i), crafter(target));
        }
        var drive = CENTER.above(2);
        level.setBlockAndUpdate(drive, WaterRig.state("create:cogwheel")
                .setValue(BlockStateProperties.AXIS, Direction.Axis.Z));
        PressRestart.wheels(h, drive);
        level.setBlockAndUpdate(drive.south(), WaterRig.state("create:shaft")
                .setValue(BlockStateProperties.AXIS, Direction.Axis.Z));
    }

    private static BlockState crafter(Direction target) {
        var state = WaterRig.state("create:mechanical_crafter")
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH);
        var arrow = state.getBlock().getStateDefinition().getProperty("pointing");
        for (int i = 0; i < 4; i++) {
            if (MechanicalCrafterBlock.getTargetDirection(state) == target) return state;
            state = state.cycle(arrow);
        }
        throw new IllegalStateException("Missing crafter orientation");
    }

    private IItemHandler port(BlockPos pos) {
        var handler = h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.SOUTH);
        h.assertTrue(handler != null, "Missing inventory at " + pos);
        return handler;
    }

    private void insert(int i, boolean preview) {
        h.assertTrue(port(cell(i)).insertItem(0, new ItemStack(RECIPE[i]), preview).isEmpty(), "Rejected slot " + i);
    }

    private void audit(boolean finished) {
        for (int i = 0; i < RECIPE.length; i++) {
            var pos = cell(i);
            var machine = (KineticBlockEntity) h.getLevel().getBlockEntity(pos);
            h.assertTrue(Math.abs(machine.getSpeed()) > 0, "Unpowered slot " + i);
            var handler = port(pos);
            h.assertTrue(handler.getSlots() == 1, "Unexpected shared input");
            var expected = finished || i == 4 ? ItemStack.EMPTY : new ItemStack(RECIPE[i]);
            h.assertTrue(ItemStack.matches(handler.getStackInSlot(0), expected), "Changed input at " + i);
        }
        var output = port(CENTER.below(2));
        for (int i = 0; i < output.getSlots(); i++) {
            var expected = finished && i == 0 ? new ItemStack(ShelterInlet.BLOCK.get()) : ItemStack.EMPTY;
            h.assertTrue(ItemStack.matches(output.getStackInSlot(i), expected), "Output mismatch at " + i);
        }
        h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(CENTER).inflate(6)).isEmpty(), "Spill");
    }
}
