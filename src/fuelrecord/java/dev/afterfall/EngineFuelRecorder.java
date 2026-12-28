package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/**
 * Compiled only by tools/alpha3-fuel-record.init.gradle, next to the visits of a gun run, which stay unchanged.
 * Looks at the portable engines of the vehicle base after every tick, and logs both sides of each change of pace or items.
 *
 * <p>It only reads, through the same call as CityFuelWatch. It loads no chunk and marks none as changed.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class EngineFuelRecorder {
    private static final String ENGINE = "simulated:portable_engine";
    /** The two vehicle boxes of reopen_check.py. */
    private static final List<BoundingBox> BOXES = List.of(
            new BoundingBox(1793, 66, 6877, 1805, 74, 6909), new BoundingBox(1826, 67, 6880, 1857, 75, 6925));

    /** What an engine would save after the tick "time". A missing BurnTime is null. */
    private record Seen(long time, Double burn, Map<String, Integer> items, boolean ticking) {
        boolean sameFuel(Seen other) {
            return Objects.equals(burn, other.burn) && items.equals(other.items);
        }
    }

    private static final class Track {
        Seen last;
        boolean logged;
        /** Units burned in the last tick. Null if that is unknown or items changed. */
        Double pace;
    }

    // Server thread only. One server has stopped before the next one starts.
    private static final Map<LevelChunk, Map<BlockPos, Track>> CHUNKS = new LinkedHashMap<>();
    private static volatile int pass;
    private static volatile boolean closed;
    /**
     * The last tick that engines have finished. Game time rises before chunks load and unload, and engines tick after that,
     * so game time itself would be one too high in between.
     */
    private static volatile long clock;

    private EngineFuelRecorder() {}

    @SubscribeEvent
    public static void starting(ServerAboutToStartEvent event) {
        pass++;
        CHUNKS.clear();
        clock = -1;
        closed = false;
    }

    /** Posted after the block entities of a chunk were restored and before they tick. */
    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (closed || !(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
                || !(event.getChunk() instanceof LevelChunk chunk)) return;
        var place = chunk.getPos();
        if (BOXES.stream().noneMatch(box -> box.intersects(
                place.getMinBlockX(), place.getMinBlockZ(), place.getMaxBlockX(), place.getMaxBlockZ()))) return;
        // The game can post this again for a chunk that never unloaded. Its engines are then already followed.
        if (CHUNKS.putIfAbsent(chunk, new HashMap<>()) != null) return;
        look(level, chunk, true);
    }

    @SubscribeEvent
    public static void before(LevelTickEvent.Pre event) {
        if (clock < 0 && event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD) {
            clock = level.getGameTime();
        }
    }

    @SubscribeEvent
    public static void after(LevelTickEvent.Post event) {
        if (closed || !(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) return;
        clock = level.getGameTime();
        for (var chunk : List.copyOf(CHUNKS.keySet())) look(level, chunk, false);
    }

    /** The game saves the chunk right after this. */
    @SubscribeEvent
    public static void unloading(ChunkEvent.Unload event) {
        if (closed || !(event.getLevel() instanceof ServerLevel level) || !(event.getChunk() instanceof LevelChunk chunk)) return;
        end("unloaded", level, chunk);
        CHUNKS.remove(chunk);
    }

    /** The world no longer ticks here, and nothing has been saved for the exit yet. Later unloads are part of the exit. */
    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        for (var chunk : CHUNKS.keySet()) end("held", event.getServer().overworld(), chunk);
        closed = true;
        CHUNKS.clear();
    }

    private static void look(ServerLevel level, LevelChunk chunk, boolean loading) {
        var tracks = CHUNKS.get(chunk);
        for (var engine : engines(chunk)) {
            var pos = engine.getBlockPos();
            var now = read(level, engine);
            var track = tracks.get(pos);
            if (track != null) {
                observe(pos, track, now);
                continue;
            }
            if (!loading) {
                LogUtils.getLogger().info("AF_FUEL_RECORD late pass={} time={} pos={},{},{} not there when its chunk loaded",
                        pass, now.time, pos.getX(), pos.getY(), pos.getZ());
            }
            track = new Track();
            track.last = now;
            track.logged = true;
            tracks.put(pos, track);
            log("loaded", pos, now);
        }
    }

    /** Logs nothing while an engine burns the same amount in every tick, or nothing at all. */
    private static void observe(BlockPos pos, Track track, Seen now) {
        var last = track.last;
        if (now.equals(last)) return; // The world was paused.
        boolean next = now.time - last.time == 1 && now.items.equals(last.items);
        var pace = next && now.burn != null && last.burn != null && now.ticking == last.ticking ? (Double) (last.burn - now.burn) : null;
        if ((pace == null || !pace.equals(track.pace)) && !track.logged) log("sample", pos, last);
        if (!next) log("sample", pos, now);
        track.last = now;
        track.logged = !next;
        track.pace = pace;
    }

    private static void end(String when, ServerLevel level, LevelChunk chunk) {
        var tracks = CHUNKS.get(chunk);
        if (tracks == null) return;
        for (var engine : engines(chunk)) {
            var track = tracks.get(engine.getBlockPos());
            if (track == null) continue; // Without a start the ledger reports missing evidence.
            var now = read(level, engine);
            if (now.time != track.last.time || !now.sameFuel(track.last)) observe(engine.getBlockPos(), track, now);
            log(when, engine.getBlockPos(), now);
        }
    }

    private static List<BlockEntity> engines(LevelChunk chunk) {
        return chunk.getBlockEntities().values().stream()
                .filter(entity -> BOXES.stream().anyMatch(box -> box.isInside(entity.getBlockPos())))
                .filter(entity -> ENGINE.equals(String.valueOf(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()))))
                .toList();
    }

    private static Seen read(ServerLevel level, BlockEntity engine) {
        var data = engine.saveWithFullMetadata(level.registryAccess());
        var items = new TreeMap<String, Integer>();
        for (var key : data.getAllKeys()) {
            if (!key.equals("components")) count(data.get(key), items);
        }
        return new Seen(clock < 0 ? level.getGameTime() : clock,
                data.get("BurnTime") instanceof NumericTag number ? (Double) number.getAsDouble() : null,
                items, level.shouldTickBlocksAt(engine.getBlockPos()));
    }

    /** Finds stacks by the same rule as payloads in save_check.py, so that live and saved items can be compared. */
    private static void count(Tag tag, Map<String, Integer> items) {
        if (tag instanceof ListTag list) {
            for (var value : list) count(value, items);
        } else if (tag instanceof CompoundTag data) {
            if (data.contains("id", Tag.TAG_STRING) && !data.getString("id").equals("minecraft:air")) {
                int amount = data.contains("count", Tag.TAG_ANY_NUMERIC) ? data.getInt("count") : 1;
                if (amount > 0) items.merge(data.getString("id"), amount, Integer::sum);
            }
            for (var key : data.getAllKeys()) {
                if (!key.equals("components")) count(data.get(key), items); // Already part of its stack.
            }
        }
    }

    /** The world can only change an engine while "ticking" is true. The ledger does not read that last value. */
    private static void log(String when, BlockPos pos, Seen seen) {
        var items = seen.items.entrySet().stream().map(item -> item.getKey() + "*" + item.getValue()).collect(Collectors.joining(","));
        LogUtils.getLogger().info("AF_FUEL_LEDGER pass={} when={} time={} pos={},{},{} burn={} items={} ticking={}",
                pass, when, seen.time, pos.getX(), pos.getY(), pos.getZ(),
                seen.burn == null ? "absent" : seen.burn, items.isEmpty() ? "none" : items, seen.ticking);
    }
}
