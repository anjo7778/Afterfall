package dev.afterfall;

import java.util.List;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

/** The registered inlet remains available to old saves when utilities are disabled. */
final class ShelterInletRecipe extends CustomRecipe {
    private static final List<Item> PATTERN = List.of(
            Items.IRON_INGOT, Items.COPPER_INGOT, Items.IRON_INGOT,
            Items.REDSTONE, Items.GLASS, Items.REDSTONE,
            Items.IRON_INGOT, Items.COPPER_INGOT, Items.IRON_INGOT);

    ShelterInletRecipe(CraftingBookCategory category) {
        super(category);
    }

    private boolean valid(CraftingInput input) {
        if (input.width() != 3 || input.height() != 3 || !AfterfallConfig.ALPHA2_UTILITIES.get()) return false;
        for (int slot = 0; slot < PATTERN.size(); slot++) {
            if (!input.getItem(slot).is(PATTERN.get(slot))) return false;
        }
        return !ShelterInlet.pure(1).isEmpty();
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        return valid(input);
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) {
        return valid(input) ? new ItemStack(ShelterInlet.BLOCK.get()) : ItemStack.EMPTY;
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width >= 3 && height >= 3;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return Afterfall.INLET_RECIPE.get();
    }
}
