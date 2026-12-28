package dev.afterfall;

import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/**
 * A proposal, compiled for GunIdCheck only. An ID on one gun, as one more entry in Minecraft's own custom data. Everything else
 * on the gun stays as it is, and no TaCZ class is named or changed.
 *
 * <p>An ID says that two items come from the same gun, not that there is only one. Whatever copies the item copies the ID. What
 * to do with a gun that is found, missing or found twice is not decided here.
 */
final class GunId {
    /** Test data, not a save format. With the mod's name, because custom data is shared by all mods. */
    private static final String KEY = Afterfall.MOD_ID + ":gun_id_test";

    private GunId() {}

    /** Keeps an ID that is already there. */
    static UUID mark(ItemStack gun) {
        if (gun.getCount() != 1 || gun.getMaxStackSize() != 1) throw new IllegalArgumentException("Not a single gun: " + gun);
        var known = of(gun);
        if (known.isPresent()) return known.get();
        var id = UUID.randomUUID();
        CustomData.update(DataComponents.CUSTOM_DATA, gun, data -> data.putUUID(KEY, id));
        return id;
    }

    static Optional<UUID> of(ItemStack gun) {
        var data = gun.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return data.hasUUID(KEY) ? Optional.of(data.getUUID(KEY)) : Optional.empty();
    }

    /** A copy as it would be without the ID. */
    static ItemStack without(ItemStack gun) {
        var copy = gun.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, copy, data -> data.remove(KEY));
        return copy;
    }
}
