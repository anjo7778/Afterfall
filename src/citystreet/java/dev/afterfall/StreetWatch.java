package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only by tools/alpha3-city-street.init.gradle, next to a copy of CityNight that places the player on two streets.
 * Every 100 ticks it logs each zombie within 48 blocks: where it is, whether it stands under open sky and whether the player
 * could see it. Once at each stop it counts the places where a zombie could spawn, on the street and in the caves below, with
 * the game's own rules. It only reads, and never loads a chunk.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class StreetWatch {
    private static final int WINDOW = 100;
    /** The count waits until the land around the player is loaded. It takes one long tick, which the tick times then show. */
    private static final int COUNT_AFTER = 150;
    private static final int COUNT_LATEST = 3000;
    private static final int RANGE = 48;
    private static final int HEIGHT = 16;
    /** Up to this far above or below the player counts as street height. */
    private static final int STREET = 4;
    /** Nothing spawns naturally closer to a player. */
    private static final int CLOSE = 24;

    private enum Layer { STREET, INDOORS, BELOW, ABOVE }

    // Server thread only.
    private static BlockPos at;
    private static int since;
    private static boolean counted;

    private StreetWatch() {}

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        var level = player.serverLevel();
        int now = server.getTickCount();
        if (at == null || at.distManhattan(player.blockPosition()) > 2) {
            at = player.blockPosition();
            since = now;
            counted = false;
        }
        if (!counted && now - since >= COUNT_AFTER && (loaded(level) || now - since >= COUNT_LATEST)) {
            counted = true;
            count(level);
        }
        if (now % WINDOW != WINDOW - 1) return;
        var seen = new ArrayList<String>();
        for (var entity : level.getAllEntities()) {
            if (!(entity instanceof Zombie zombie)) continue; // Husks, drowned and zombie villagers count too.
            double x = zombie.getX() - player.getX();
            double y = zombie.getY() - player.getY();
            double z = zombie.getZ() - player.getZ();
            if (x * x + z * z > RANGE * RANGE || Math.abs(y) > HEIGHT) continue;
            seen.add(zombie.getUUID().toString().substring(0, 8) + ":" + Math.round(x) + ":" + Math.round(y) + ":" + Math.round(z) + ":"
                    + level.canSeeSky(zombie.blockPosition()) + ":" + player.hasLineOfSight(zombie) + ":" + zombie.getSpawnType());
        }
        LogUtils.getLogger().info("AF_ZCT_STREET see clock={} list={}", level.getDayTime() % 24000,
                seen.isEmpty() ? "-" : String.join(";", seen));
    }

    private static boolean loaded(ServerLevel level) {
        for (int x = at.getX() - RANGE >> 4; x <= at.getX() + RANGE >> 4; x++) {
            for (int z = at.getZ() - RANGE >> 4; z <= at.getZ() + RANGE >> 4; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) return false;
            }
        }
        return true;
    }

    /** For each layer: floors, floors too close to the player, floors where the block or the space refuses, lit floors, open floors. */
    private static void count(ServerLevel level) {
        var found = new int[Layer.values().length][5];
        var refused = new HashMap<String, Integer>();
        int missing = 0;
        var pos = new BlockPos.MutableBlockPos();
        for (int dx = -RANGE; dx <= RANGE; dx++) {
            for (int dz = -RANGE; dz <= RANGE; dz++) {
                if (dx * dx + dz * dz > RANGE * RANGE) continue;
                int x = at.getX() + dx;
                int z = at.getZ() + dz;
                if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) {
                    missing++;
                    continue;
                }
                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                for (int y = level.getMinBuildHeight() + 1; y <= top; y++) {
                    if (level.getBlockState(pos.set(x, y - 1, z)).getCollisionShape(level, pos).isEmpty()
                            || !level.getBlockState(pos.set(x, y, z)).getCollisionShape(level, pos).isEmpty()
                            || !level.getBlockState(pos.set(x, y + 1, z)).getCollisionShape(level, pos).isEmpty()) continue;
                    pos.set(x, y, z);
                    int dy = y - at.getY();
                    var layer = dy < -STREET ? Layer.BELOW : dy > STREET ? Layer.ABOVE : level.canSeeSky(pos) ? Layer.STREET : Layer.INDOORS;
                    var row = found[layer.ordinal()];
                    row[0]++;
                    if (dx * dx + dy * dy + dz * dz <= CLOSE * CLOSE) row[1]++;
                    else if (!SpawnPlacements.isSpawnPositionOk(EntityType.ZOMBIE, level, pos)
                            || !level.noCollision(EntityType.ZOMBIE.getSpawnAABB(x + 0.5, y, z + 0.5))) {
                        row[2]++;
                        if (layer == Layer.STREET) {
                            var block = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos.below()).getBlock()).toString();
                            refused.merge(block, 1, Integer::sum);
                        }
                    } else if (level.getBrightness(LightLayer.BLOCK, pos) > level.dimensionType().monsterSpawnBlockLightLimit()) row[3]++;
                    else row[4]++;
                }
            }
        }
        var layers = new ArrayList<String>();
        for (var layer : Layer.values()) {
            var row = found[layer.ordinal()];
            layers.add(layer.name().toLowerCase(java.util.Locale.ROOT) + "=" + row[0] + "," + row[1] + "," + row[2] + "," + row[3] + "," + row[4]);
        }
        LogUtils.getLogger().info("AF_ZCT_STREET count x={} y={} z={} missing={} {} refused={}", at.getX(), at.getY(), at.getZ(), missing,
                String.join(" ", layers), most(refused));
    }

    private static String most(Map<String, Integer> blocks) {
        List<Map.Entry<String, Integer>> rows = new ArrayList<>(blocks.entrySet());
        rows.sort((a, b) -> b.getValue() - a.getValue());
        return rows.isEmpty() ? "-" : rows.stream().limit(8).map(row -> row.getKey() + "*" + row.getValue()).collect(Collectors.joining(","));
    }
}
