package dev.afterfall;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;

final class ClothSalvage extends CustomRecipe {
    ClothSalvage(CraftingBookCategory category) {
        super(category);
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        if (!AfterfallConfig.ALPHA1_OUTBREAK.get()) return false;
        boolean shears = false;
        boolean cloth = false;
        for (int i = 0; i < input.size(); i++) {
            ItemStack item = input.getItem(i);
            if (item.isEmpty()) continue;
            if (!shears && item.is(Items.SHEARS)) shears = true;
            else if (!cloth && item.is(ItemTags.WOOL_CARPETS)) cloth = true;
            else return false;
        }
        return shears && cloth;
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) {
        return new ItemStack(Afterfall.BANDAGE.get());
    }

    @Override
    public NonNullList<ItemStack> getRemainingItems(CraftingInput input) {
        var remainder = NonNullList.withSize(input.size(), ItemStack.EMPTY);
        for (int i = 0; i < input.size(); i++) {
            if (!input.getItem(i).is(Items.SHEARS)) continue;
            ItemStack tool = input.getItem(i).copyWithCount(1);
            if (tool.isDamageableItem()) {
                if (tool.getDamageValue() + 1 >= tool.getMaxDamage()) continue;
                tool.setDamageValue(tool.getDamageValue() + 1);
            }
            remainder.set(i, tool);
        }
        return remainder;
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= 2;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return Afterfall.CLOTH_SALVAGE.get();
    }
}
