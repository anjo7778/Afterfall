package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.kinetics.crafter.MechanicalCrafterBlock;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

/** Powered assembly fixture. Independent water wheels drive the mechanical crafters. */
record PhysicalCrafting(GameTestHelper h, BlockPos center) {
    private BlockPos table() { return center.above(6); }
    private BlockPos output() { return center.below(3); }

    private IItemHandler inventory(BlockPos pos) {
        var port = h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.SOUTH);
        h.assertTrue(port != null, "missing item port " + pos);
        return port;
    }

    private static BlockState crafter(Direction target) {
        var state = WaterRig.state("create:mechanical_crafter")
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH);
        var arrow = state.getBlock().getStateDefinition().getProperty("pointing");
        for (int i = 0; i < 4; i++) {
            if (MechanicalCrafterBlock.getTargetDirection(state) == target) return state;
            state = state.cycle(arrow);
        }
        throw new IllegalStateException("Missing crafter orientation " + target);
    }

    private void drive(BlockPos pos, String machine) {
        var level = h.getLevel();
        level.setBlockAndUpdate(pos, WaterRig.state(machine)
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH));
        HydroGameTest.waterWheels(h, pos);
        level.setBlockAndUpdate(pos.south(), WaterRig.state("create:shaft")
                .setValue(BlockStateProperties.AXIS, Direction.Axis.Z));
    }

    private void insert(BlockPos pos, ItemStack stack) {
        h.assertTrue(inventory(pos).insertItem(0, stack, false).isEmpty(), "blocked feed " + pos);
    }

    private ItemStack collect(BlockPos pos, String id, int count) {
        var port = inventory(pos);
        for (int i = 0; i < port.getSlots(); i++) {
            var part = port.extractItem(i, count, false);
            if (part.isEmpty()) continue;
            h.assertTrue(BuiltInRegistries.ITEM.getKey(part.getItem()).toString().equals(id)
                    && part.getCount() == count, "expected " + count + " " + id + ", got " + part);
            empty(pos);
            return part;
        }
        throw new IllegalStateException("No output for " + id + " at " + pos);
    }

    void start() {
        var level = h.getLevel();
        var iron = center.above(10);
        var copper = center.above(15);
        var mill = center.above(20);
        for (var depot : List.of(iron, copper)) {
            level.setBlockAndUpdate(depot, WaterRig.state("create:depot"));
            drive(depot.above(2), "create:mechanical_press");
        }
        drive(mill, "createaddition:rolling_mill");
        var sheets = new ArrayList<ItemStack>();
        var wires = new ArrayList<ItemStack>();
        var rods = new ArrayList<ItemStack>();
        h.runAtTickTime(50, () -> insert(mill, new ItemStack(Items.IRON_INGOT)));
        h.runAtTickTime(250, () -> rods.add(collect(mill, "createaddition:iron_rod", 2)));
        for (int i = 0; i < 8; i++) {
            int tick = 50 + 260 * i;
            h.runAtTickTime(tick, () -> {
                insert(iron, new ItemStack(Items.IRON_INGOT));
                insert(copper, new ItemStack(Items.COPPER_INGOT));
            });
            h.runAtTickTime(tick + 250, () -> {
                sheets.add(collect(iron, "create:iron_sheet", 1));
                insert(mill, collect(copper, "create:copper_sheet", 1));
            });
            h.runAtTickTime(tick + 440, () -> {
                var pair = collect(mill, "createaddition:copper_wire", 2);
                wires.add(pair.split(1));
                wires.add(pair);
            });
        }
        assemble(sheets, wires, rods);
    }

    private void assemble(List<ItemStack> sheets, List<ItemStack> wires, List<ItemStack> rods) {
        var level = h.getLevel();
        level.setBlockAndUpdate(table(), Blocks.CRAFTER.defaultBlockState());
        level.setBlockAndUpdate(table().north(), Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(output(), Blocks.BARREL.defaultBlockState());
        for (int i = 0; i < 25; i++) {
            if (Math.abs(i % 5 - 2) + Math.abs(2 - i / 5) > 2) continue;
            int x = i % 5 - 2;
            var pos = center.offset(x, 2 - i / 5, 0);
            var target = x == 0 ? Direction.DOWN : x < 0 ? Direction.EAST : Direction.WEST;
            level.setBlockAndUpdate(pos, crafter(target));
        }
        var drive = center.above(3);
        level.setBlockAndUpdate(drive, WaterRig.state("create:cogwheel")
                .setValue(BlockStateProperties.AXIS, Direction.Axis.Z));
        HydroGameTest.waterWheels(h, drive);
        h.runAtTickTime(2350, () -> {
            h.assertTrue(sheets.size() == 8 && wires.size() == 16 && rods.size() == 1, "material count");
            LogUtils.getLogger().info("AF_METAL PASS 8 iron sheets, 2 rods and 16 wires");
            var inputs = new PowerCrafting(h).alternatorInputs(sheets, wires, rods.getFirst());
            var materials = List.of(Items.IRON_INGOT, Items.COPPER_INGOT, Items.IRON_INGOT,
                    Items.REDSTONE, Items.GLASS, Items.REDSTONE,
                    Items.IRON_INGOT, Items.COPPER_INGOT, Items.IRON_INGOT);
            for (int i = 0; i < materials.size(); i++) {
                h.assertTrue(inventory(table()).insertItem(i, new ItemStack(materials.get(i)), false).isEmpty(),
                        "inlet crafter slot " + i);
            }
            int count = 0;
            for (int i = 0; i < inputs.size(); i++) {
                var part = inputs.get(i);
                if (part.isEmpty()) continue;
                var slot = inventory(center.offset(i % 5 - 2, 2 - i / 5, 0));
                h.assertTrue(part.getCount() == 1 && slot.insertItem(0, part, false).isEmpty(), "part " + i);
                count++;
            }
            h.assertTrue(count == 13, "wrong part count");
        });
        h.runAtTickTime(2370, () -> {
            empty(output());
            empty(table().north());
            level.setBlockAndUpdate(table().south(), Blocks.REDSTONE_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(drive.south(), WaterRig.state("create:shaft")
                    .setValue(BlockStateProperties.AXIS, Direction.Axis.Z));
        });
    }

    private void empty(BlockPos pos) {
        var port = inventory(pos);
        for (int slot = 0; slot < port.getSlots(); slot++) {
            h.assertTrue(port.getStackInSlot(slot).isEmpty(), "unexpected stock " + pos + " slot " + slot);
        }
    }

    void install(BlockPos generator) {
        empty(table());
        for (int x = -2; x <= 2; x++) {
            for (int y = -2; y <= 2; y++) {
                if (Math.abs(x) + Math.abs(y) <= 2) empty(center.offset(x, y, 0));
            }
        }
        var inlet = inventory(table().north()).extractItem(0, 1, false);
        var alternator = inventory(output()).extractItem(0, 1, false);
        h.assertTrue(inlet.is(ShelterInlet.BLOCK.get().asItem()), "missing crafted inlet");
        h.assertTrue(alternator.is(WaterRig.state("createaddition:alternator").getBlock().asItem()),
                "missing crafted alternator");
        empty(table().north());
        empty(output());
        place(generator.west(), inlet);
        place(generator, alternator);
        LogUtils.getLogger().info("AF_ASSEMBLY PASS 13 mechanical inputs and 9 inlet inputs consumed");
    }

    private void place(BlockPos pos, ItemStack stack) {
        var level = h.getLevel();
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        player.setYRot(0);
        player.setXRot(0);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        var hit = new BlockHitResult(pos.below().getCenter(), Direction.UP, pos.below(), false);
        var item = stack.getItem();
        h.assertTrue(stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit)).consumesAction()
                && stack.isEmpty() && level.getBlockState(pos).getBlock().asItem() == item, "placement " + pos);
    }
}
