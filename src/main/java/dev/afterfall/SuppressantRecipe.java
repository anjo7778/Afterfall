package dev.afterfall;

import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

final class SuppressantRecipe extends CustomRecipe {
    SuppressantRecipe(CraftingBookCategory category) {
        super(category);
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        if (!Infection.enabled() || input.ingredientCount() != 3) return false;
        boolean paper = false;
        boolean charcoal = false;
        boolean sugar = false;
        for (int i = 0; i < input.size(); i++) {
            var stack = input.getItem(i);
            if (stack.is(Items.PAPER)) paper = true;
            if (stack.is(Items.CHARCOAL)) charcoal = true;
            if (stack.is(Items.SUGAR)) sugar = true;
        }
        return paper && charcoal && sugar;
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) {
        return new ItemStack(Afterfall.SUPPRESSANT.get());
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= 3;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return Afterfall.SUPPRESSANT_RECIPE.get();
    }
}
