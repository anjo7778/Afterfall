package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only by tools/alpha3-street-reach.init.gradle, next to the street check. It asks Minecraft's own path finder whether a
 * zombie could walk to the player: from places where one could spawn, and from where each real zombie nearby stands.
 *
 * <p>The question is put with a zombie object that never joins the world. No real zombie gets a path, a target or a move, no chunk
 * is loaded and no block is changed. One place is asked per tick.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class StreetReach {
    /** After the count of StreetWatch, which takes one long tick. */
    private static final int START_AFTER = 400;
    private static final int START_LATEST = 3000;
    private static final int WINDOW = 100;
    private static final int RANGE = 48;
    /** Up to this far above or below the player counts as street height, as in StreetWatch. */
    private static final int STREET = 4;
    /** Nothing spawns naturally closer to a player. */
    private static final int CLOSE = 24;
    /** From further away hardly any way fits into the 35 blocks that a zombie walks. */
    private static final int OUTER = 32;

    /** NEAR and FAR are controls: some near places must reach the player, and no far one can. */
    private enum Group {
        NEAR(20), FAR(20), STREET(120), INDOORS(60), BELOW(60), ABOVE(60);

        final int limit;

        Group(int limit) {
            this.limit = limit;
        }
    }

    private record Place(Group group, BlockPos pos) {}

    // Server thread only.
    private static final ArrayDeque<Place> waiting = new ArrayDeque<>();
    private static BlockPos at;
    private static int since;
    private static boolean started;
    private static int asked;
    private static Zombie probe;

    private StreetReach() {}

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
            started = false;
            asked = 0;
            waiting.clear();
            probe = new Zombie(level); // Never added to the level.
        }
        if (!started && now - since >= START_AFTER && (missing(level) == 0 || now - since >= START_LATEST)) {
            started = true;
            collect(level);
        } else if (!waiting.isEmpty()) {
            ask(player, waiting.poll());
        }
        if (now % WINDOW == WINDOW - 1) zombies(level, player);
    }

    private static int missing(ServerLevel level) {
        int missing = 0;
        for (int x = at.getX() - RANGE >> 4; x <= at.getX() + RANGE >> 4; x++) {
            for (int z = at.getZ() - RANGE >> 4; z <= at.getZ() + RANGE >> 4; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) missing++;
            }
        }
        return missing;
    }

    private static void collect(ServerLevel level) {
        var found = new EnumMap<Group, List<BlockPos>>(Group.class);
        for (var group : Group.values()) found.put(group, new ArrayList<>());
        var pos = new BlockPos.MutableBlockPos();
        for (int dx = -RANGE; dx <= RANGE; dx++) {
            for (int dz = -RANGE; dz <= RANGE; dz++) {
                int x = at.getX() + dx;
                int z = at.getZ() + dz;
                if (dx * dx + dz * dz > RANGE * RANGE || level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) continue;
                int top = Math.min(level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z), at.getY() + OUTER);
                for (int y = Math.max(level.getMinBuildHeight() + 1, at.getY() - OUTER); y <= top; y++) {
                    int dy = y - at.getY();
                    var group = group(level, pos.set(x, y, z), dx * dx + dy * dy + dz * dz, dy);
                    if (group != null) found.get(group).add(pos.immutable());
                }
            }
        }
        var sizes = new ArrayList<String>();
        for (var group : Group.values()) {
            var places = found.get(group);
            int sample = Math.min(places.size(), group.limit);
            for (int i = 0; i < sample; i++) waiting.add(new Place(group, places.get(i * places.size() / sample))); // Evenly spread.
            sizes.add(name(group) + "=" + places.size() + "," + sample);
        }
        LogUtils.getLogger().info("AF_ZCT_REACH begin x={} y={} z={} missing={} follow={} {}", at.getX(), at.getY(), at.getZ(), missing(level),
                Math.round(probe.getAttributeValue(Attributes.FOLLOW_RANGE)), String.join(" ", sizes));
        if (waiting.isEmpty()) LogUtils.getLogger().info("AF_ZCT_REACH end asked=0");
    }

    /** The group of a place where a zombie fits, or null. The controls ignore light, the others need a place open for a spawn. */
    private static Group group(ServerLevel level, BlockPos pos, int distance, int dy) {
        boolean near = distance >= 6 * 6 && distance <= 12 * 12;
        boolean far = distance >= 40 * 40;
        boolean ring = distance > CLOSE * CLOSE && distance <= OUTER * OUTER;
        if (!ring && (Math.abs(dy) > STREET || !near && !far)) return null;
        if (!SpawnPlacements.isSpawnPositionOk(EntityType.ZOMBIE, level, pos)) return null;
        boolean street = Math.abs(dy) <= STREET && level.canSeeSky(pos);
        if (!ring && !street || !level.noCollision(EntityType.ZOMBIE.getSpawnAABB(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5))) return null;
        if (!ring) return near ? Group.NEAR : Group.FAR;
        if (level.getBrightness(LightLayer.BLOCK, pos) > level.dimensionType().monsterSpawnBlockLightLimit()) return null;
        return street ? Group.STREET : dy < -STREET ? Group.BELOW : dy > STREET ? Group.ABOVE : Group.INDOORS;
    }

    private static void ask(ServerPlayer player, Place place) {
        var path = path(player, Vec3.atBottomCenterOf(place.pos));
        asked++;
        var end = path == null ? null : path.getEndNode();
        LogUtils.getLogger().info("AF_ZCT_REACH at={} x={} y={} z={} reach={} steps={} end={}", name(place.group), place.pos.getX(),
                place.pos.getY(), place.pos.getZ(), path != null && path.canReach(), path == null ? 0 : path.getNodeCount(),
                end == null ? "-" : end.x + "," + end.y + "," + end.z);
        if (waiting.isEmpty()) LogUtils.getLogger().info("AF_ZCT_REACH end asked={}", asked);
    }

    /** The way that a zombie at this place would take to the player, as for its melee attack. The path is never followed. */
    private static Path path(ServerPlayer player, Vec3 from) {
        probe.setPos(from);
        probe.setOnGround(true);
        return probe.getNavigation().createPath(player, 1);
    }

    private static void zombies(ServerLevel level, ServerPlayer player) {
        var seen = new ArrayList<String>();
        double follow = probe.getAttributeValue(Attributes.FOLLOW_RANGE);
        for (var entity : level.getAllEntities()) {
            if (!(entity instanceof Zombie zombie) || zombie.distanceToSqr(player) > follow * follow) continue;
            var path = path(player, zombie.position());
            seen.add(zombie.getUUID().toString().substring(0, 8) + ":" + Math.round(zombie.getY() - player.getY()) + ":"
                    + level.canSeeSky(zombie.blockPosition()) + ":" + (path != null && path.canReach()));
        }
        LogUtils.getLogger().info("AF_ZCT_REACH zombies={}", seen.isEmpty() ? "-" : String.join(";", seen));
    }

    private static String name(Group group) {
        return group.name().toLowerCase(Locale.ROOT);
    }
}
