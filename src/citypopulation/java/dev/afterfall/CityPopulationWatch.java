package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Arrays;
import java.util.stream.Collectors;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only by tools/alpha3-city-population.init.gradle, next to a copy of LootCheck that makes the visits.
 * Every 100 ticks it logs the monsters around the player and the last 100 tick times, which Minecraft keeps itself.
 * It only reads. Nothing is spawned, moved, loaded or changed.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class CityPopulationWatch {
    private static final int WINDOW = 100; // The length of Minecraft's own list of tick times.
    private static final double RANGE = 128; // Monsters spawn and stay within this distance of a player.
    private static final double NEAR = 48;
    private static final double NEAR_HEIGHT = 16;
    /** Calvale, the same site as LootCheck. */
    private static final ChunkPos CENTER = new ChunkPos(201, -122);
    private static final int CITY = 4;
    // Server thread only. One server has stopped before the next one starts.
    private static volatile int visit;
    private static volatile long last;
    private static long gap;

    private CityPopulationWatch() {}

    @SubscribeEvent
    public static void starting(ServerAboutToStartEvent event) {
        visit++;
        last = 0;
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        long now = System.nanoTime();
        gap = last == 0 ? 0 : Math.max(gap, now - last);
        last = now;
        if (server.getTickCount() % WINDOW != WINDOW - 1 || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        var level = player.serverLevel();
        int monsters = 0;
        int zombies = 0;
        int natural = 0;
        int near = 0;
        for (var entity : level.getAllEntities()) {
            if (!(entity instanceof Mob mob) || mob.getType().getCategory() != MobCategory.MONSTER
                    || mob.distanceToSqr(player) > RANGE * RANGE) continue;
            monsters++;
            if (!(mob instanceof Zombie)) continue; // Husks, drowned and zombie villagers count as zombies here.
            zombies++;
            if (mob.getSpawnType() == MobSpawnType.NATURAL) natural++;
            double x = mob.getX() - player.getX();
            double z = mob.getZ() - player.getZ();
            if (x * x + z * z <= NEAR * NEAR && Math.abs(mob.getY() - player.getY()) <= NEAR_HEIGHT) near++;
        }
        var spawning = level.getChunkSource().getLastSpawnState();
        LogUtils.getLogger().info("AF_ZCT_POP visit={} clock={} place={} chunks={} monsters={} zombies={} natural={} near={} gap={} ticks={}",
                visit, level.getDayTime() % 24000, player.chunkPosition().getChessboardDistance(CENTER) <= CITY ? "city" : "spawn",
                spawning == null ? 0 : spawning.getSpawnableChunkCount(), monsters, zombies, natural, near, gap / 1000,
                Arrays.stream(server.getTickTimesNanos()).mapToObj(nanos -> Long.toString(nanos / 1000))
                        .collect(Collectors.joining(","))); // Microseconds, without the pause between two ticks.
        gap = 0;
    }
}
