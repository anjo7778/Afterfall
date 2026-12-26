package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.lang.reflect.Method;
import java.util.OptionalInt;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;

/** Lazy, read-only access to the optional provider. No mod classes in Afterfall's signatures. */
final class ThirstWasTaken2 {
    private record Readers(Method enabled, Method thirst) {}

    private static final Readers API = resolve();

    private ThirstWasTaken2() {}

    // Only loaded after ModList confirms the provider. Resolve once, never on a player tick.
    private static Readers resolve() {
        try {
            Class<?> api = Class.forName("com.thirstwastaken2.api.ThirstApi");
            if (api.getField("API_VERSION").getInt(null) >= 2
                    && Integer.valueOf(20).equals(api.getMethod("maxThirst").invoke(null))) {
                return new Readers(api.getMethod("isEnabled", Player.class), api.getMethod("thirst", Player.class));
            }
            LogUtils.getLogger().warn("Unsupported Thirst Was Taken 2 API or scale, omitting water from status");
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            LogUtils.getLogger().warn("Cannot access Thirst Was Taken 2 API, omitting water from status", failure);
        }
        return null;
    }

    static ItemStack pureBottle() {
        if (API == null) return ItemStack.EMPTY;
        try {
            var api = API.thirst().getDeclaringClass();
            if (api.getMethod("waterBottle", int.class).invoke(null, 3) instanceof ItemStack bottle
                    && bottle.is(Items.POTION) && bottle.getCount() == 1
                    && bottle.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).is(Potions.WATER)
                    && Integer.valueOf(3).equals(api.getMethod("purity", ItemStack.class).invoke(null, bottle))
                    && Boolean.FALSE.equals(api.getMethod("isSalt", ItemStack.class).invoke(null, bottle))) {
                return bottle;
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            LogUtils.getLogger().debug("Water bottle provider unavailable", failure);
        }
        return ItemStack.EMPTY;
    }

    static OptionalInt read(Player player) {
        if (API == null) return OptionalInt.empty();
        try {
            if (Boolean.TRUE.equals(API.enabled().invoke(null, player))
                    && API.thirst().invoke(null, player) instanceof Integer value && value >= 0 && value <= 20) {
                return OptionalInt.of(value);
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            LogUtils.getLogger().debug("Water reading unavailable", failure);
        }
        return OptionalInt.empty();
    }
}
