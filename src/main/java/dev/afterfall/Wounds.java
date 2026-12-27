package dev.afterfall;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

final class Wounds {
    // Entity data survives logout but is intentionally not copied to a new life.
    private static final String KEY = "afterfall:bleeding_seconds_v" + SaveVersion.CURRENT;
    private static final int DURATION = 60;

    // Some packs attribute a bullet directly to its shooter without the vanilla projectile tag.
    private static final TagKey<DamageType> BULLETS =
            TagKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath("tacz", "bullets"));

    private Wounds() {}

    static void onDamage(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof Player player && !player.level().isClientSide
                && AfterfallConfig.ALPHA1_OUTBREAK.get()) {
            injure(player, event.getSource(), event.getNewDamage());
        }
    }

    // Thorns credits the armor wearer as both the direct and causing entity.
    static boolean isContactHit(DamageSource source) {
        return source.getDirectEntity() != null && source.getDirectEntity() == source.getEntity()
                && !source.is(DamageTypes.THORNS) && !source.is(DamageTypeTags.IS_PROJECTILE)
                && !source.is(DamageTypeTags.IS_EXPLOSION) && !source.is(BULLETS);
    }

    static void injure(Player player, DamageSource source, float damage) {
        if (!(source.getDirectEntity() instanceof Zombie) || damage < 2 || !player.isAlive()
                || !isContactHit(source)
                || player.getAbilities().invulnerable || remaining(player) > 0) return;
        player.getPersistentData().putInt(KEY, DURATION);
        player.sendSystemMessage(Component.translatable("message.afterfall.wound.start"));
    }

    static int remaining(Player player) {
        return player.getPersistentData().getInt(KEY);
    }

    static void second(Player player) {
        int seconds = remaining(player);
        if (seconds <= 0 || !player.isAlive()) return;
        seconds--;
        if (seconds % 10 == 0 && !player.getAbilities().invulnerable && player.getHealth() > 1) {
            player.hurt(player.damageSources().generic(), Math.min(1, player.getHealth() - 1));
        }
        if (seconds == 0) {
            player.getPersistentData().remove(KEY);
            player.sendSystemMessage(Component.translatable("message.afterfall.wound.stopped"));
        } else {
            player.getPersistentData().putInt(KEY, seconds);
        }
    }

    static boolean needsCare(Player player) {
        return remaining(player) > 0 || player.getHealth() < player.getMaxHealth();
    }

    static boolean treat(Player player, float amount) {
        if (!player.isAlive()) return false;
        float health = player.getHealth();
        boolean bleeding = remaining(player) > 0;
        if (bleeding) player.getPersistentData().remove(KEY);
        if (health < player.getMaxHealth()) player.heal(amount);
        return bleeding || player.getHealth() > health;
    }
}
