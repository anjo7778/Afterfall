package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only by tools/alpha3-explore-places.init.gradle, next to the unchanged exploration visits. Keeps every state that a
 * place near Calvale went through, in order, with the code that caused it. explore_places.py checks each step against the saves.
 *
 * <p>The game announces most changes to the neighbours. Two kinds are silent and are found by comparing states at the end of the
 * tick: a block that adapts to a changed neighbour, and the finishing of a chunk that generation had marked. Any other silent
 * change is missing here and stays unresolved. It only reads, and never loads a chunk.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class BlockTrace {
    private static final int PART = Integer.getInteger("afterfall.growthPart", 0);
    private static final int MAX_STEPS = 400_000;
    private static final int FRAMES = 5;
    /** All stops of the exploration check, in chunks. */
    private static final int WEST = 201 - 31;
    private static final int EAST = 201 + 31;
    private static final int NORTH = -122 - 4;
    private static final int SOUTH = -122 + 4;
    private static final String[] SKIPPED = {"java.", "jdk.", "dev.afterfall.", "net.neoforged.", "net.minecraft.server.",
            "net.minecraft.world.level.Level", "net.minecraft.world.level.chunk.LevelChunk"};

    private record Step(long time, BlockState state, String from) {}
    private record Before(BlockState state, String from) {}

    // Server thread only. One process opens one world.
    private static final Map<BlockPos, List<Step>> STEPS = new HashMap<>();
    /** Neighbours of the places announced in this tick, as they were at that moment. */
    private static final Map<BlockPos, Before> NEAR = new HashMap<>();
    /** Places that generation marked for finishing, as they were when their chunk was loaded. */
    private static final Map<ChunkPos, Map<BlockPos, BlockState>> MARKED = new HashMap<>();
    private static int count;
    private static boolean full;

    private BlockTrace() {}

    @SubscribeEvent
    public static void notified(BlockEvent.NeighborNotifyEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD || outside(event.getPos())) return;
        var pos = event.getPos().immutable();
        var from = from();
        add(level, pos, event.getState(), from);
        for (var direction : Direction.values()) {
            var near = pos.relative(direction);
            var state = loaded(level, near);
            if (state != null) NEAR.putIfAbsent(near, new Before(state, from));
        }
    }

    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) return;
        var chunk = event.getChunk();
        var lists = chunk.getPostProcessing();
        var places = new HashMap<BlockPos, BlockState>();
        for (int i = 0; i < lists.length; i++) {
            if (lists[i] == null) continue;
            for (short packed : lists[i]) {
                var pos = ProtoChunk.unpackOffsetCoordinates(packed, chunk.getSectionYFromSectionIndex(i), chunk.getPos());
                if (!outside(pos)) places.put(pos, chunk.getBlockState(pos));
            }
        }
        if (!places.isEmpty()) MARKED.put(chunk.getPos(), places);
    }

    @SubscribeEvent
    public static void unloaded(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD) MARKED.remove(event.getChunk().getPos());
    }

    @SubscribeEvent
    public static void ticked(ServerTickEvent.Post event) {
        compare(event.getServer().overworld());
    }

    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        compare(event.getServer().overworld());
    }

    private static void compare(ServerLevel level) {
        MARKED.entrySet().removeIf(entry -> {
            var chunk = level.getChunkSource().getChunkNow(entry.getKey().x, entry.getKey().z);
            // The game empties the lists when it has finished the chunk.
            if (chunk == null || Stream.of(chunk.getPostProcessing()).anyMatch(list -> list != null && !list.isEmpty())) return false;
            entry.getValue().forEach((pos, old) -> silent(level, pos, old, "LevelChunk.postProcessGeneration"));
            return true;
        });
        NEAR.forEach((pos, before) -> silent(level, pos, before.state, "silent after " + before.from));
        NEAR.clear();
    }

    private static void silent(ServerLevel level, BlockPos pos, BlockState old, String from) {
        var now = loaded(level, pos);
        if (now != null && now != old) add(level, pos, now, from);
    }

    private static void add(ServerLevel level, BlockPos pos, BlockState state, String from) {
        var steps = STEPS.computeIfAbsent(pos, key -> new ArrayList<>());
        if (!steps.isEmpty() && steps.getLast().state == state) return;
        if (count == MAX_STEPS) {
            full = true;
            return;
        }
        count++;
        steps.add(new Step(level.getGameTime(), state, from));
    }

    private static boolean outside(BlockPos pos) {
        int x = pos.getX() >> 4;
        int z = pos.getZ() >> 4;
        return x < WEST || x > EAST || z < NORTH || z > SOUTH;
    }

    private static BlockState loaded(ServerLevel level, BlockPos pos) {
        if (outside(pos) || level.isOutsideBuildHeight(pos)) return null;
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk == null ? null : chunk.getBlockState(pos);
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        var lines = new ArrayList<String>();
        lines.add("closed\t" + PART + "\t" + count + "\t" + full);
        STEPS.forEach((pos, steps) -> steps.forEach(step -> lines.add(pos.getX() + "\t" + pos.getY() + "\t" + pos.getZ() + "\t"
                + step.time + "\t" + step.state + "\t" + step.from)));
        try {
            var folder = event.getServer().getServerDirectory().resolve("live");
            Files.createDirectories(folder);
            Files.write(folder.resolve("trace-part" + PART + ".tsv"), lines);
        } catch (IOException problem) {
            throw new UncheckedIOException(problem);
        }
        LogUtils.getLogger().info("AF_ZCT_TRACE closed part={} places={} steps={} full={}", PART, STEPS.size(), count, full);
    }

    /** As in BlockChangeWatch: the game or mod code that led here, nearest first. */
    private static String from() {
        var names = StackWalker.getInstance().walk(frames -> frames
                .filter(frame -> Stream.of(SKIPPED).noneMatch(prefix -> prefix.endsWith(".")
                        ? frame.getClassName().startsWith(prefix) : frame.getClassName().equals(prefix)))
                .limit(FRAMES)
                .map(frame -> frame.getClassName().substring(frame.getClassName().lastIndexOf('.') + 1) + "." + frame.getMethodName())
                .collect(Collectors.joining(">")));
        return names.isEmpty() ? "-" : names;
    }
}
