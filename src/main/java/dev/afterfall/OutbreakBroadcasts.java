package dev.afterfall;

import java.util.Locale;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

final class OutbreakBroadcasts {
    private static final String LAST_DAY = "afterfall:last_broadcast_day_v" + SaveVersion.CURRENT;

    private OutbreakBroadcasts() {}

    static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("afterfall")
                .requires(source -> source.getEntity() instanceof ServerPlayer && AfterfallConfig.ALPHA1_OUTBREAK.get())
                .then(EmergencyDispatch.commands())
                .then(ArmorMenu.commands())
                .then(Commands.literal("status").executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    player.sendSystemMessage(SurvivalNeeds.report(player));
                    if (Infection.enabled()) player.sendSystemMessage(Infection.report(player));
                    int seconds = Wounds.remaining(player);
                    if (seconds > 0) player.sendSystemMessage(
                            Component.translatable("message.afterfall.wound.remaining", seconds));
                    ServerLevel level = player.serverLevel();
                    if (level.dimension() != Level.OVERWORLD) {
                        player.sendSystemMessage(Component.translatable("message.afterfall.outbreak.no_signal"));
                        return 1;
                    }
                    RegionalOutbreak data = RegionalOutbreak.get(level);
                    if (!data.readable()) {
                        player.sendSystemMessage(Component.translatable("message.afterfall.outbreak.unavailable"));
                        return 1;
                    }
                    player.sendSystemMessage(report(player, data, level.getSeed()));
                    EmergencyDispatch.menu(player, data, level.getSeed());
                    return 1;
                })));
    }

    static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.getTickCount() % 20 != 0 || !AfterfallConfig.ALPHA1_OUTBREAK.get()) return;

        ServerLevel level = server.overworld();
        RegionalOutbreak data = RegionalOutbreak.get(level);
        if (!data.readable()) return;
        for (ServerPlayer player : level.players()) {
            deliver(player, data, level.getSeed());
        }
    }

    static boolean deliver(Player player, RegionalOutbreak data, long seed) {
        if (!player.isAlive()) return false;
        CompoundTag tag = player.getPersistentData();
        CompoundTag persisted = tag.getCompound(Player.PERSISTED_NBT_TAG);
        if (!OutbreakCalendar.due(data.day(), persisted.getLong(LAST_DAY))) return false;

        player.sendSystemMessage(report(player, data, seed));
        persisted.putLong(LAST_DAY, data.day());
        tag.put(Player.PERSISTED_NBT_TAG, persisted);
        return true;
    }

    static Component report(Player player, RegionalOutbreak data, long seed) {
        District district = District.at(player.getBlockX(), player.getBlockZ());
        District.Report report = data.report(seed, district);
        String stage = report.stage().name().toLowerCase(Locale.ROOT);
        if (report.aid() == 0 && report.stage() != District.Stage.OFFLINE) stage = "depleted";
        return Component.translatable("message.afterfall.outbreak.header", data.day(), district.x(), district.z())
                .append(Component.translatable("message.afterfall.outbreak." + stage))
                .append(Component.translatable("message.afterfall.outbreak.stock", report.aid()));
    }
}
