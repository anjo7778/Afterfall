package dev.afterfall;

import net.minecraft.network.chat.Component;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

final class Wounds {
    // Entity data survives logout but is intentionally not copied to a new life.
    private static final String KEY = "afterfall:bleeding_seconds_v" + SaveVersion.CURRENT;
    private static final int DURATION = 60;

    private Wounds() {}

    static void onDamage(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof Player player && !player.level().isClientSide
                && AfterfallConfig.ALPHA1_OUTBREAK.get()) {
            injure(player, event.getSource(), event.getNewDamage());
        }
    }

    static void injure(Player player, DamageSource source, float damage) {
        if (!(source.getDirectEntity() instanceof Zombie) || damage < 2 || !player.isAlive()
                || player.getAbilities().invulnerable || remaining(player) > 0) return;
        player.getPersistentData().putInt(KEY, DURATION);
        player.sendSystemMessage(Component.translatable("message.afterfall.wound.start"));
    }

    static int remaining(Player player) {
        return player.getPersistentData().getInt(KEY);
    }

    static void tick(PlayerTickEvent.Post event) {
        Player player = event.getEntity();
        if (!player.level().isClientSide && player.tickCount % 20 == 0
                && AfterfallConfig.ALPHA1_OUTBREAK.get()) second(player);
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
