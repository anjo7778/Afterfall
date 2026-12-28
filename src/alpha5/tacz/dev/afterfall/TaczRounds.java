package dev.afterfall;

import java.util.Optional;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/**
 * Reads the caliber of TaCZ rounds from the stack itself, without any TaCZ class. TaCZ 1.2.0 hotfix2 uses one item for
 * all rounds, keeps the caliber as text in the custom data and sets the stack limit on each stack.
 */
final class TaczRounds {
    static final ResourceLocation ITEM = ResourceLocation.fromNamespaceAndPath("tacz", "ammo");
    private static final String CALIBER = "AmmoId";

    private TaczRounds() {}

    /** Empty for anything that is not a TaCZ round or names no valid caliber. */
    static Optional<ResourceLocation> caliber(ItemStack stack) {
        if (stack.isEmpty() || !BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(ITEM)) return Optional.empty();
        var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return data.contains(CALIBER, Tag.TAG_STRING)
                ? Optional.ofNullable(ResourceLocation.tryParse(data.getString(CALIBER))) : Optional.empty();
    }

    /**
     * A bench for the caliber of this round only. Squad supply issues nothing but full magazines, so the capacity never
     * exceeds what one stack of the caliber can hold.
     */
    static Armory bench(Container store, Item magazine, ItemStack round, int capacity) {
        var wanted = caliber(round);
        if (wanted.isEmpty()) throw new IllegalArgumentException("Not a TaCZ round: " + round);
        return new Armory(store, magazine, stack -> caliber(stack).equals(wanted),
                Math.min(capacity, round.getMaxStackSize()));
    }
}
