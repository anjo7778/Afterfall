package dev.afterfall;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * Guns on the outside of a backpack. The whole gun is a component of the pack's own stack, so taking off, dropping, dying and
 * saving move both together. Nothing here knows a player, a slot or a weapon mod.
 */
final class PackMounts {
    /** What a gun needs. The order matters: a mount takes its own size and everything before it. */
    enum Size { COMPACT, LONG, HEAVY }

    enum Pack {
        SLING("sling_bag", 0, Size.COMPACT),
        DAY("day_pack", 1, Size.COMPACT),
        RANGER("ranger_pack", 1, Size.LONG),
        EXPEDITION("expedition_pack", 2, Size.LONG),
        /** Optional. No private pack of this name is known, so without one it is never used. */
        HEAVY("heavy_pack", 2, Size.HEAVY);

        final String id;
        final int mounts;
        private final Size largest;

        Pack(String id, int mounts, Size largest) {
            this.id = id;
            this.mounts = mounts;
            this.largest = largest;
        }

        boolean takes(Size size) {
            return mounts > 0 && size.compareTo(largest) <= 0;
        }

        static Optional<Pack> named(String id) {
            for (var pack : values()) if (pack.id.equals(id)) return Optional.of(pack);
            return Optional.empty();
        }
    }

    /** Not minecraft:container, so that no other code takes a pack for a box that can be emptied. */
    private static DataComponentType<ItemContainerContents> type;

    private PackMounts() {}

    static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, path);
    }

    static boolean loaded(ItemStack pack) {
        return pack.has(type);
    }

    /** Copies, by mount, with empty stacks for free mounts. A caller cannot change a gun inside the component. */
    static List<ItemStack> guns(ItemStack pack) {
        return pack.getOrDefault(type, ItemContainerContents.EMPTY).stream().toList();
    }

    static ItemStack gun(ItemStack pack, int mount) {
        var guns = guns(pack);
        return mount >= 0 && mount < guns.size() ? guns.get(mount) : ItemStack.EMPTY;
    }

    private static int free(ItemStack pack, Pack kind) {
        for (int mount = 0; mount < kind.mounts; mount++) if (gun(pack, mount).isEmpty()) return mount;
        return -1;
    }

    /** Why this gun cannot go on this pack, as the end of a message key, or null. */
    static String refusal(ItemStack pack, Pack kind, ItemStack gun, Optional<Size> size) {
        if (pack.getCount() != 1 || kind.mounts == 0) return "no_mounts";
        // Only a gun the weapon adapter knows. That keeps packs, boxes and magazines out as well, the second test does it again.
        if (gun.getCount() != 1 || size.isEmpty() || loaded(gun) || ReserveBox.count(gun) > 0) return "not_a_gun";
        if (!kind.takes(size.get())) return "too_large";
        return free(pack, kind) < 0 ? "mounts_full" : null;
    }

    /** Puts a copy of the gun on the pack. The caller owns both stacks and has to take the original away in the same step. */
    static boolean stow(ItemStack pack, Pack kind, ItemStack gun, Optional<Size> size) {
        if (refusal(pack, kind, gun, size) != null) return false;
        var guns = new ArrayList<>(guns(pack));
        int mount = free(pack, kind);
        while (guns.size() <= mount) guns.add(ItemStack.EMPTY);
        guns.set(mount, gun);
        pack.set(type, ItemContainerContents.fromItems(guns));
        return true;
    }

    /** Takes the gun off the pack. The other one keeps its mount. Works for every pack, so no gun can get stuck. */
    static ItemStack draw(ItemStack pack, int mount) {
        var gun = gun(pack, mount);
        if (pack.getCount() != 1 || gun.isEmpty()) return ItemStack.EMPTY;
        var guns = new ArrayList<>(guns(pack));
        guns.set(mount, ItemStack.EMPTY);
        var rest = ItemContainerContents.fromItems(guns);
        if (rest.equals(ItemContainerContents.EMPTY)) pack.remove(type);
        else pack.set(type, rest);
        return gun;
    }

    @EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        private Setup() {}

        @SubscribeEvent
        public static void register(RegisterEvent event) {
            event.register(Registries.DATA_COMPONENT_TYPE, id("pack_mounts"), () -> type =
                    DataComponentType.<ItemContainerContents>builder().persistent(ItemContainerContents.CODEC)
                            .networkSynchronized(ItemContainerContents.STREAM_CODEC).build());
        }
    }
}
