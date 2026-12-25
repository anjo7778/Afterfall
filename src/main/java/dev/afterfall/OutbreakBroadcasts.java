package dev.afterfall;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

final class OutbreakBroadcasts {
    private static final String LAST_DAY = "afterfall:last_broadcast_day_v" + SaveVersion.CURRENT;

    private OutbreakBroadcasts() {}

    static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.getTickCount() % 20 != 0 || !AfterfallConfig.ALPHA1_OUTBREAK.get()) return;

        long day = OutbreakCalendar.day(server.overworld().getDayTime());
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!player.isAlive()) continue;
            CompoundTag data = player.getPersistentData();
            CompoundTag persisted = data.getCompound(Player.PERSISTED_NBT_TAG);
            String key = OutbreakCalendar.bulletin(day, persisted.getLong(LAST_DAY));
            if (key == null) continue;

            player.sendSystemMessage(Component.translatable(key, day));
            persisted.putLong(LAST_DAY, day);
            data.put(Player.PERSISTED_NBT_TAG, persisted);
        }
    }
}
