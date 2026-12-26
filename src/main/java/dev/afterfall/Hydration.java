package dev.afterfall;

import com.thirstwastaken2.api.ThirstApi;
import java.util.OptionalInt;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.player.Player;

final class Hydration {
    private Hydration() {}

    // Trial build with one required provider. Only the public API is used for the report.
    static OptionalInt read(Player player) {
        return ThirstApi.isEnabled(player) ? OptionalInt.of(ThirstApi.thirst(player)) : OptionalInt.empty();
    }

    // Retain the base branch's legacy provider-format regression test.
    static OptionalInt parse(CompoundTag tag) {
        if (!tag.contains("thirst", Tag.TAG_INT) || (tag.contains("enable") && !tag.getBoolean("enable"))) {
            return OptionalInt.empty();
        }
        int value = tag.getInt("thirst");
        return value >= 0 && value <= 20 ? OptionalInt.of(value) : OptionalInt.empty();
    }
}
