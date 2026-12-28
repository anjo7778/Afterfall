package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;

/**
 * Compiled only by tools/alpha3-safe-travel.init.gradle. Brings the player to the next container of GunCityCheck in moves
 * of one chunk, and makes each move only after the client has followed the last one and dropped what the server dropped.
 *
 * <p>The server sends chunks up to view distance + 1 away, and the client finds chunks up to view distance + 3 away. So a
 * move of up to two chunks leaves no chunk out of reach. This class only moves the player and reads. It unloads no chunk,
 * handles no exception, and logs a chunk that is out of reach without stopping what follows from it.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class SafeTravel {
    /** The visited area is nine chunks wide, so a longer way can only be the first one, from the world spawn. */
    private static final int LONGEST = 8;
    private static final int WAIT_TICKS = 1200;
    private static final Set<String> CHUTES = Set.of("create:chute", "create:smart_chute");

    /** What the client held at the start of one of its ticks. */
    private record Seen(long tick, ChunkPos player, Set<Long> held, boolean chutes) {}

    // Client thread only.
    private static final Set<LevelChunk> HELD = new LinkedHashSet<>();
    private static long ticks;
    // Written by one thread, read by the other.
    private static volatile Seen seen;
    private static volatile int pass;
    /** True from the one long move until the client has arrived. */
    private static volatile boolean starting;
    private static volatile boolean started;
    // Server thread only. One server has stopped before the next one starts.
    private static long movedAt;
    private static int waited;

    private SafeTravel() {}

    @SubscribeEvent
    public static void opening(ServerAboutToStartEvent event) {
        pass++;
        starting = false;
        movedAt = 0;
        waited = 0;
    }

    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ClientLevel && event.getChunk() instanceof LevelChunk chunk) HELD.add(chunk);
    }

    /** The game posts this only if it still finds the chunk that the server told it to forget. */
    @SubscribeEvent
    public static void unloaded(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel && event.getChunk() instanceof LevelChunk chunk) HELD.remove(chunk);
    }

    /** Packets are handled between ticks, and block entities tick after this. */
    @SubscribeEvent
    public static void tick(ClientTickEvent.Pre event) {
        var client = Minecraft.getInstance();
        var level = client.level;
        ticks++;
        if (level == null || client.player == null) {
            if (level == null) HELD.clear();
            seen = null;
            return;
        }
        var held = new HashSet<Long>();
        for (var chunks = HELD.iterator(); chunks.hasNext();) {
            var chunk = chunks.next();
            var place = chunk.getPos();
            if (level.getChunkSource().getChunk(place.x, place.z, ChunkStatus.FULL, false) == chunk) {
                held.add(place.toLong());
                continue;
            }
            LogUtils.getLogger().info("AF_SAFE_TRAVEL {} pass={} time={} chunk={} player={} chutes={}", starting ? "left_behind" : "lost",
                    pass, level.getGameTime(), text(place), text(client.player.chunkPosition()), chutes(chunk));
            chunks.remove();
        }
        seen = new Seen(ticks, client.player.chunkPosition(), held, !started && HELD.stream().anyMatch(SafeTravel::chutes));
    }

    /** Called in each server tick by the derived GunCityCheck until it returns true. Then the container is in this chunk. */
    static boolean arrived(ServerPlayer player, ServerLevel level, BlockPos pos) {
        var here = player.chunkPosition();
        var target = new ChunkPos(pos);
        if (!followed(player, here)) {
            if (++waited > WAIT_TICKS) throw new IllegalStateException("AF_SAFE_TRAVEL failed client did not follow to " + text(here));
            return false;
        }
        int distance = here.getChessboardDistance(target);
        if (distance > LONGEST && !whole(player)) {
            if (++waited > WAIT_TICKS) throw new IllegalStateException("AF_SAFE_TRAVEL failed spawn chunks missing on the client");
            return false;
        }
        waited = 0;
        starting = false;
        if (distance == 0) {
            LogUtils.getLogger().info("AF_SAFE_TRAVEL arrived pass={} time={} pos={},{},{} chunk={}",
                    pass, level.getGameTime(), pos.getX(), pos.getY(), pos.getZ(), text(here));
            return true;
        }
        var next = target;
        if (distance > LONGEST) {
            // Walking here from the world spawn would generate a long strip of new chunks and change the world.
            if (pass != 1 || started) throw new IllegalStateException("AF_SAFE_TRAVEL failed second long way from " + text(here));
            if (seen.chutes) throw new IllegalStateException("AF_SAFE_TRAVEL failed chutes near the world spawn, a long move is not safe");
            starting = true;
        } else {
            next = new ChunkPos(here.x + Integer.signum(target.x - here.x), here.z + Integer.signum(target.z - here.z));
        }
        if (level.getChunkSource().getChunkNow(next.x, next.z) == null) {
            throw new IllegalStateException("AF_SAFE_TRAVEL failed chunk not loaded " + text(next));
        }
        started = true;
        LogUtils.getLogger().info("AF_SAFE_TRAVEL {} pass={} time={} from={} to={} held={}",
                starting ? "start" : "hop", pass, level.getGameTime(), text(here), text(next), seen.held.size());
        movedAt = seen.tick;
        int x = next.getMiddleBlockX();
        int z = next.getMiddleBlockZ();
        // Above the roofs, so the player touches nothing during the few ticks of a stop.
        player.teleportTo(level, x + 0.5, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) + 8, z + 0.5, 0, 90);
        return false;
    }

    /** The server tracks this place, and the client stands there and holds nothing that the server told it to forget. */
    private static boolean followed(ServerPlayer player, ChunkPos here) {
        var now = seen;
        return now != null && now.tick >= movedAt + 2 && now.player.equals(here)
                && player.getChunkTrackingView() instanceof ChunkTrackingView.Positioned view && view.center().equals(here)
                && now.held.stream().allMatch(chunk -> view.contains(ChunkPos.getX(chunk), ChunkPos.getZ(chunk)));
    }

    /** The client holds every chunk of its view, so none is on its way during the one long move. */
    private static boolean whole(ServerPlayer player) {
        var missing = new HashSet<Long>();
        player.getChunkTrackingView().forEach(place -> missing.add(place.toLong()));
        missing.removeAll(seen.held);
        return missing.isEmpty();
    }

    private static boolean chutes(LevelChunk chunk) {
        return chunk.getBlockEntities().values().stream()
                .map(entity -> String.valueOf(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType())))
                .collect(Collectors.toSet()).stream().anyMatch(CHUTES::contains);
    }

    private static String text(ChunkPos place) {
        return place.x + "," + place.z;
    }
}
