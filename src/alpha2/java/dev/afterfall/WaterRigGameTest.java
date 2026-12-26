package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

@GameTestHolder(Afterfall.MOD_ID)
public final class WaterRigGameTest {
    private WaterRigGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 880)
    public static void pumpThroughSandFilter(GameTestHelper h) {
        var rig = new WaterRig(h.getLevel(), h.absolutePos(new BlockPos(1, 2, 1)));
        rig.install();
        for (int tick : new int[]{80, 160, 240, 400}) {
            h.runAtTickTime(tick, () -> {
                rig.check(tick);
                if (tick == 400) bottleLine(h, rig);
            });
        }
    }

    private static void bottleLine(GameTestHelper h, WaterRig rig) {
        var level = rig.level();
        var depot = rig.base().south(2);
        var pump = depot.above(3);
        level.setBlockAndUpdate(depot, WaterRig.state("create:depot"));
        level.setBlockAndUpdate(depot.above(2), WaterRig.state("create:spout"));
        level.setBlockAndUpdate(depot.above(4), WaterRig.state("create:fluid_tank"));
        level.setBlockAndUpdate(pump, WaterRig.state("create:mechanical_pump")
                .setValue(BlockStateProperties.FACING, Direction.DOWN));
        level.setBlockAndUpdate(pump.east(), WaterRig.state("create:cogwheel")
                .setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
        var inlet = level.getCapability(Capabilities.FluidHandler.BLOCK, rig.base(), Direction.DOWN);
        var tank = level.getCapability(Capabilities.FluidHandler.BLOCK, depot.above(4), Direction.DOWN);
        var spout = level.getCapability(Capabilities.FluidHandler.BLOCK, depot.above(2), Direction.UP);
        var items = level.getCapability(Capabilities.ItemHandler.BLOCK, depot, Direction.UP);
        h.assertTrue(FluidStack.matches(FluidUtil.tryFluidTransfer(tank, inlet, 500, true), ShelterInlet.pure(500))
                && inlet.getFluidInTank(0).isEmpty(), "meter to elevated tank");
        level.setBlockAndUpdate(pump.east().below(), WaterRig.state("create:creative_motor")
                .setValue(BlockStateProperties.FACING, Direction.UP));
        h.runAtTickTime(520, () -> {
            h.assertTrue(tank.getFluidInTank(0).isEmpty()
                    && FluidStack.matches(spout.getFluidInTank(0), ShelterInlet.pure(500)), "tank to Spout");
            offerBottle(h, items);
        });
        for (int tick : new int[]{620, 720, 820}) {
            h.runAtTickTime(tick, () -> {
                var result = takeOne(items);
                int left = spout.getFluidInTank(0).getAmount();
                LogUtils.getLogger().info("AF_SPOUT tick={} result={} remaining={}", tick, result, left);
                h.assertTrue(tank.getFluidInTank(0).isEmpty() && inlet.getFluidInTank(0).isEmpty(), "unexpected refill");
                if (tick == 820) {
                    h.assertTrue(result.is(Items.GLASS_BOTTLE) && left == 0, "empty Spout produced water");
                    h.succeed();
                } else {
                    h.assertTrue(pureBottle(result) && left == (tick == 620 ? 250 : 0), "wrong bottle or volume");
                    offerBottle(h, items);
                }
            });
        }
    }

    private static void offerBottle(GameTestHelper h, IItemHandler depot) {
        h.assertTrue(ItemHandlerHelper.insertItem(depot, new ItemStack(Items.GLASS_BOTTLE), false).isEmpty(),
                "depot refused bottle");
    }

    private static ItemStack takeOne(IItemHandler depot) {
        for (int i = 0; i < depot.getSlots(); i++) {
            var item = depot.extractItem(i, 1, false);
            if (!item.isEmpty()) return item;
        }
        return ItemStack.EMPTY;
    }

    @SuppressWarnings("unchecked")
    private static boolean pureBottle(ItemStack stack) {
        var grade = (DataComponentType<Integer>) BuiltInRegistries.DATA_COMPONENT_TYPE.get(
                ResourceLocation.parse("thirstwastaken2:water_purity"));
        var salt = (DataComponentType<Boolean>) BuiltInRegistries.DATA_COMPONENT_TYPE.get(
                ResourceLocation.parse("thirstwastaken2:water_salty"));
        return stack.is(Items.POTION) && stack.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY)
                .is(Potions.WATER) && Integer.valueOf(3).equals(stack.get(grade))
                && !stack.getOrDefault(salt, false);
    }
}
