package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class ShelterInletGameTest {
    private ShelterInletGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void shelterSupply(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer, "Run on an isolated test server");
        var flag = AfterfallConfig.ALPHA2_UTILITIES;
        boolean previous = flag.get();
        try {
            var pos = h.absolutePos(new BlockPos(1, 1, 1));
            world.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState());
            var energy = world.getCapability(Capabilities.EnergyStorage.BLOCK, pos, Direction.WEST);
            var in = world.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.UP);
            var out = world.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN);
            h.assertTrue(world.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.NORTH) == null
                    && world.getCapability(Capabilities.EnergyStorage.BLOCK, pos, Direction.DOWN) == null, "wrong side");
            var slots = List.of(Items.IRON_INGOT, Items.COPPER_INGOT, Items.IRON_INGOT,
                    Items.REDSTONE, Items.GLASS, Items.REDSTONE,
                    Items.IRON_INGOT, Items.COPPER_INGOT, Items.IRON_INGOT).stream().map(ItemStack::new).toList();
            var grid = CraftingInput.of(3, 3, slots);
            var recipes = world.getRecipeManager();
            flag.set(false);
            h.assertTrue(recipes.getRecipeFor(RecipeType.CRAFTING, grid, world).isEmpty(), "disabled recipe");
            h.assertTrue(energy.receiveEnergy(500, false) == 0, "disabled inlet accepted FE");
            flag.set(true);
            var craft = recipes.getRecipeFor(RecipeType.CRAFTING, grid, world);
            if (ModList.get().isLoaded("thirstwastaken2")) {
                var recipe = craft.orElseThrow().value();
                var result = recipe.assemble(grid, world.registryAccess());
                h.assertTrue(result.is(ShelterInlet.BLOCK.get().asItem()) && result.getCount() == 1
                        && recipe.getRemainingItems(grid).stream().allMatch(ItemStack::isEmpty)
                        && !recipe.canCraftInDimensions(2, 2), "inlet recipe output");
                for (int i = 0; i < slots.size(); i++) {
                    var missing = new java.util.ArrayList<>(slots);
                    missing.set(i, ItemStack.EMPTY);
                    h.assertTrue(!recipe.matches(CraftingInput.of(3, 3, missing), world), "missing ingredient " + i);
                }
                flag.set(false);
                h.assertTrue(recipe.assemble(grid, world.registryAccess()).isEmpty(), "stale craft");
                flag.set(true);
            } else {
                h.assertTrue(craft.isEmpty(), "inlet recipe without purity support");
            }
            h.assertTrue(energy.receiveEnergy(500, true) == 500 && energy.getEnergyStored() == 0
                    && energy.receiveEnergy(500, false) == 500, "FE simulation");
            h.assertTrue(in.fill(new FluidStack(Fluids.WATER, 500), EXECUTE) == 0
                    && energy.getEnergyStored() == 500, "unstamped water");
            if (ModList.get().isLoaded("thirstwastaken2")) {
                checkSupply(h, pos, energy, in, out);
            } else {
                h.assertTrue(ShelterInlet.pure(1).isEmpty(), "missing provider");
            }
        } finally {
            flag.set(previous);
        }
        h.succeed();
    }

    @SuppressWarnings("unchecked")
    private static void checkSupply(GameTestHelper h, BlockPos pos,
            net.neoforged.neoforge.energy.IEnergyStorage energy,
            net.neoforged.neoforge.fluids.capability.IFluidHandler in,
            net.neoforged.neoforge.fluids.capability.IFluidHandler out) {
        var world = h.getLevel();
        var registry = BuiltInRegistries.DATA_COMPONENT_TYPE;
        var grade = (DataComponentType<Integer>) registry.get(ResourceLocation.parse("thirstwastaken2:water_purity"));
        var salt = (DataComponentType<Boolean>) registry.get(ResourceLocation.parse("thirstwastaken2:water_salty"));
        var water = ShelterInlet.pure(1500);
        for (int i = 0; i < 3; i++) {
            var dirty = water.copy();
            dirty.set(grade, i);
            h.assertTrue(in.fill(dirty, EXECUTE) == 0, "accepted grade " + i);
        }
        var salty = water.copy();
        salty.set(salt, true);
        h.assertTrue(in.fill(salty, EXECUTE) == 0, "accepted salty water");
        h.assertTrue(out.fill(water, EXECUTE) == 0 && in.fill(water, SIMULATE) == 500
                && energy.getEnergyStored() == 500 && out.drain(1, EXECUTE).isEmpty(), "simulation or backflow");
        h.assertTrue(in.fill(water, EXECUTE) == 500 && in.fill(water, EXECUTE) == 0
                && in.drain(500, EXECUTE).isEmpty(), "power cut");
        world.setBlockAndUpdate(pos.east(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        energy.receiveEnergy(1000, false);
        h.assertTrue(in.fill(water, EXECUTE) == 0 && out.drain(250, EXECUTE).getAmount() == 250, "supply cut");
        var saved = world.getBlockEntity(pos).saveWithoutMetadata(world.registryAccess());
        world.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        world.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState());
        world.getBlockEntity(pos).loadWithComponents(saved, world.registryAccess());
        h.assertTrue(out.drain(1, EXECUTE).isEmpty(), "stale port");
        in = world.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.UP);
        out = world.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN);
        energy = world.getCapability(Capabilities.EnergyStorage.BLOCK, pos, Direction.WEST);
        AfterfallConfig.ALPHA2_UTILITIES.set(false);
        h.assertTrue(out.drain(250, EXECUTE).isEmpty(), "disabled drain");
        AfterfallConfig.ALPHA2_UTILITIES.set(true);
        h.assertTrue(out.drain(500, SIMULATE).getAmount() == 250 && out.drain(500, EXECUTE).getAmount() == 250
                && out.drain(1, EXECUTE).isEmpty() && energy.getEnergyStored() == 1000, "reserve accounting");
        world.setBlockAndUpdate(pos.east(), Blocks.AIR.defaultBlockState());
        h.assertTrue(in.fill(water, EXECUTE) == 1000 && energy.receiveEnergy(100, false) == 100
                && in.fill(water, EXECUTE) == 0 && energy.getEnergyStored() == 100, "restoration or full outlet");
        if (ModList.get().isLoaded("create")) {
            var tank = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:fluid_tank"));
            world.setBlockAndUpdate(pos.east(), tank.defaultBlockState());
            var storage = world.getCapability(Capabilities.FluidHandler.BLOCK, pos.east(), Direction.UP);
            h.assertTrue(FluidUtil.tryFluidTransfer(storage, out, 1000, true).getAmount() == 1000
                    && storage.getFluidInTank(0).get(grade) == 3 && out.drain(1, EXECUTE).isEmpty(), "Create tank");
            h.assertTrue(FluidUtil.tryFluidTransfer(in, storage, 1000, true).getAmount() == 100
                    && storage.getFluidInTank(0).getAmount() == 900 && energy.getEnergyStored() == 0, "metered return");
        }
        com.mojang.logging.LogUtils.getLogger().info("AF_INLET PASS create={} physics={}",
                ModList.get().isLoaded("create"), ModList.get().isLoaded("pipesnphysics"));
    }
}
