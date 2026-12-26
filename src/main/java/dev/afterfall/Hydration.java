package dev.afterfall;

import java.util.OptionalInt;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.util.INBTSerializable;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

final class Hydration {
    private static final ResourceLocation KEY = ResourceLocation.fromNamespaceAndPath("thirst", "player_thirst");

    private Hydration() {}

    // Only read on explicit status requests. Do not initialize another mod's data,
    // store a shadow value, or assume a missing or incompatible provider means zero.
    static OptionalInt read(Player player) {
        if (ModList.get().isLoaded("thirstwastaken2")) return ThirstWasTaken2.read(player);
        var type = NeoForgeRegistries.ATTACHMENT_TYPES.get(KEY);
        if (type == null || !player.hasData(type)) return OptionalInt.empty();
        if (player.getData(type) instanceof INBTSerializable<?> data
                && data.serializeNBT(player.registryAccess()) instanceof CompoundTag tag) {
            return parse(tag);
        }
        return OptionalInt.empty();
    }

    static OptionalInt parse(CompoundTag tag) {
        if (!tag.contains("thirst", Tag.TAG_INT) || (tag.contains("enable") && !tag.getBoolean("enable"))) {
            return OptionalInt.empty();
        }
        int value = tag.getInt("thirst");
        return value >= 0 && value <= 20 ? OptionalInt.of(value) : OptionalInt.empty();
    }
}
