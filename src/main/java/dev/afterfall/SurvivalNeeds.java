package dev.afterfall;

import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

final class SurvivalNeeds {
    private SurvivalNeeds() {}

    static void tick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && player.tickCount % 20 == 0) {
            second(player);
            TrailLoad.update(player, Fatigue.at(awakeTicks(player), AfterfallConfig.FATIGUE_MINUTES.get()));
        }
    }

    static void second(ServerPlayer player) {
        if (!AfterfallConfig.ALPHA1_OUTBREAK.get()) return;
        Wounds.second(player);
        Infection.second(player);
        int interval = AfterfallConfig.FATIGUE_MINUTES.get();
        if (interval == 0 || !player.isAlive() || player.isSleeping() || player.isSpectator()
                || player.getAbilities().invulnerable) return;

        int ticks = awakeTicks(player);
        Fatigue state = Fatigue.at(ticks, interval);
        if (state.justReached(ticks, interval)) {
            player.displayClientMessage(Component.translatable(state == Fatigue.TIRED
                    ? "message.afterfall.rest.warning" : "message.afterfall.rest.sprint"), true);
        }
        if (state == Fatigue.EXHAUSTED && player.isSprinting() && !player.isPassenger()) {
            player.causeFoodExhaustion(0.25F);
        }
    }

    private static int awakeTicks(ServerPlayer player) {
        return player.getStats().getValue(Stats.CUSTOM.get(Stats.TIME_SINCE_REST));
    }

    static Component report(ServerPlayer player) {
        var line = Component.translatable("message.afterfall.food", player.getFoodData().getFoodLevel());
        Hydration.read(player).ifPresent(value -> line.append(Component.translatable("message.afterfall.water", value)));
        Fatigue state = Fatigue.at(awakeTicks(player), AfterfallConfig.FATIGUE_MINUTES.get());
        if (state != Fatigue.OFF) {
            line.append(Component.translatable("message.afterfall.rest." + state.name().toLowerCase(Locale.ROOT)));
        }
        return line;
    }
}
