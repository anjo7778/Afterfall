package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.api.ThirstApi;
import com.thirstwastaken2.data.ThirstData;
import com.thirstwastaken2.data.ThirstManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.GameType;
import net.neoforged.fml.ModList;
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
    @GameTest(template = "empty", timeoutTicks = 1280)
    public static void gravityOnly(GameTestHelper h) {
        var level = h.getLevel();
        var depot = h.absolutePos(new BlockPos(1, 2, 1));
        boolean gravity = ModList.get().isLoaded("pipesnphysics");
        level.setBlockAndUpdate(depot, WaterRig.state("create:depot"));
        level.setBlockAndUpdate(depot.above(2), WaterRig.state("create:spout"));
        level.setBlockAndUpdate(depot.above(4), WaterRig.state("create:fluid_tank"));
        level.setBlockAndUpdate(depot.above(3), WaterRig.state("create:fluid_pipe")
                .setValue(BlockStateProperties.UP, true).setValue(BlockStateProperties.DOWN, true));
        var tank = level.getCapability(Capabilities.FluidHandler.BLOCK, depot.above(4), Direction.DOWN);
        var spout = level.getCapability(Capabilities.FluidHandler.BLOCK, depot.above(2), Direction.UP);
        var items = level.getCapability(Capabilities.ItemHandler.BLOCK, depot, Direction.UP);
        h.assertTrue(tank.fill(ShelterInlet.pure(1000), EXECUTE) == 1000, "gravity tank refused supply");
        if (gravity) {
            for (int tick : new int[]{1, 2, 5, 10, 20, 50, 100, 180}) {
                h.runAtTickTime(tick, () -> LogUtils.getLogger().info(
                        "AF_COLUMN tick={} source={} pipe={} spout={}", tick,
                        tank.getFluidInTank(0).getAmount(), pipeVolume(h, depot.above(3)),
                        spout.getFluidInTank(0).getAmount()));
            }
        }
        h.runAtTickTime(200, () -> offerBottle(h, items));
        for (int tick : new int[]{360, 520, 680, 840, 1000, 1160}) {
            h.runAtTickTime(tick, () -> {
                var result = takeOne(items);
                int source = tank.getFluidInTank(0).getAmount();
                int target = spout.getFluidInTank(0).getAmount();
                int held = gravity ? pipeVolume(h, depot.above(3)) : 0;
                LogUtils.getLogger().info("AF_GRAVITY enabled={} tick={} tank={} pipe={} spout={} item={}",
                        gravity, tick, source, held, target, result);
                if (!gravity) {
                    h.assertTrue(result.is(Items.GLASS_BOTTLE) && source == 1000 && target == 0, "unpowered control");
                } else {
                    boolean draw = tick <= 840 || tick == 1160;
                    h.assertTrue(draw ? pureBottle(result) : result.is(Items.GLASS_BOTTLE),
                            "wrong gravity draw at " + tick);
                    int delivered = tick <= 840 ? (tick - 200) / 160 * 250 : tick == 1000 ? 1000 : 1250;
                    int supplied = tick <= 1000 ? 1000 : 1250;
                    h.assertTrue(source == 0 && held + target + delivered == supplied, "gravity volume mismatch");
                    if (!draw) h.assertTrue(target < 250, "enough water to fill another bottle");
                    if (tick == 1000) {
                        h.assertTrue(tank.fill(ShelterInlet.pure(250), EXECUTE) == 250, "refill failed");
                    }
                }
                if (tick == 1160) h.succeed();
                else offerBottle(h, items);
            });
        }
    }

    // Read the exact trial version's pipe storage. No pipe implementation in gameplay.
    private static int pipeVolume(GameTestHelper h, BlockPos pos) {
        try {
            var probe = Class.forName("de.devin.pipesnphysics.engine.store.PipeStore");
            var status = probe.getMethod("at", net.minecraft.world.level.Level.class, BlockPos.class)
                    .invoke(null, h.getLevel(), pos);
            return (int) status.getClass().getMethod("amount").invoke(status);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Missing 3.2.1 pipe diagnostic", failure);
        }
    }

    private static void drink(GameTestHelper h, ItemStack bottle) {
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        ThirstManager.set(player, new ThirstData(8, 0, 0.0F, true));
        h.assertTrue(Hydration.read(player).orElse(-1) == 8, "initial water");
        player.setItemInHand(InteractionHand.MAIN_HAND, bottle);
        var left = bottle.finishUsingItem(h.getLevel(), player);
        player.setItemInHand(InteractionHand.MAIN_HAND, left);
        int water = Hydration.read(player).orElse(-1);
        int reserve = ThirstApi.quenched(player);
        h.assertTrue(water == 14 && reserve == 4 && left.is(Items.GLASS_BOTTLE) && left.getCount() == 1,
                "Pure Spout drink or remainder");
        var restored = h.makeMockPlayer(GameType.SURVIVAL);
        restored.load(player.saveWithoutId(new CompoundTag()));
        h.assertTrue(Hydration.read(restored).orElse(-1) == water && ThirstApi.quenched(restored) == reserve,
                "Spout drink changed on reload");
        LogUtils.getLogger().info("AF_DRINK PASS water=8->{} reserve={} remainder={}", water, reserve, left);
    }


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
                    if (tick == 620) drink(h, result);
                    offerBottle(h, items);
                }
            });
        }
    }

    static void offerBottle(GameTestHelper h, IItemHandler depot) {
        h.assertTrue(ItemHandlerHelper.insertItem(depot, new ItemStack(Items.GLASS_BOTTLE), false).isEmpty(),
                "depot refused bottle");
    }

    static ItemStack takeOne(IItemHandler depot) {
        for (int i = 0; i < depot.getSlots(); i++) {
            var item = depot.extractItem(i, 1, false);
            if (!item.isEmpty()) return item;
        }
        return ItemStack.EMPTY;
    }

    @SuppressWarnings("unchecked")
    static boolean pureBottle(ItemStack stack) {
        var grade = (DataComponentType<Integer>) BuiltInRegistries.DATA_COMPONENT_TYPE.get(
                ResourceLocation.parse("thirstwastaken2:water_purity"));
        var salt = (DataComponentType<Boolean>) BuiltInRegistries.DATA_COMPONENT_TYPE.get(
                ResourceLocation.parse("thirstwastaken2:water_salty"));
        return stack.is(Items.POTION) && stack.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY)
                .is(Potions.WATER) && Integer.valueOf(3).equals(stack.get(grade))
                && !stack.getOrDefault(salt, false);
    }
}
