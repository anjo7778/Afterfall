package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/**
 * Compiled only by tools/alpha3-explore-change.init.gradle, next to the unchanged exploration visits. The game announces a
 * changed block to its neighbours. For each place near Calvale this keeps the last such state and the code that caused it, and
 * writes the list when the server has stopped. explore_change_check.py compares it with the saves.
 *
 * <p>It only reads. A change made without an announcement, such as the finishing of a new chunk, is not in the list.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class BlockChangeWatch {
    private static final int PART = Integer.getInteger("afterfall.growthPart", 0);
    private static final int MAX_PLACES = 50_000;
    private static final int FRAMES = 4;
    /** All stops of the exploration check, in chunks. */
    private static final int WEST = 201 - 31;
    private static final int EAST = 201 + 31;
    private static final int NORTH = -122 - 4;
    private static final int SOUTH = -122 + 4;
    private static final String[] SKIPPED = {"java.", "jdk.", "dev.afterfall.", "net.neoforged.", "net.minecraft.server.",
            "net.minecraft.world.level.Level", "net.minecraft.world.level.chunk.LevelChunk"};

    private record Change(int count, long time, BlockState state, String from) {}

    // Server thread only. One process opens one world.
    private static final Map<BlockPos, Change> CHANGES = new HashMap<>();
    private static boolean full;

    private BlockChangeWatch() {}

    @SubscribeEvent
    public static void notified(BlockEvent.NeighborNotifyEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) return;
        var pos = event.getPos();
        int x = pos.getX() >> 4;
        int z = pos.getZ() >> 4;
        if (x < WEST || x > EAST || z < NORTH || z > SOUTH) return;
        var before = CHANGES.get(pos);
        if (before == null && CHANGES.size() == MAX_PLACES) {
            full = true;
            return;
        }
        CHANGES.put(pos.immutable(), new Change(before == null ? 1 : before.count + 1, level.getGameTime(), event.getState(), from()));
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        var lines = new ArrayList<String>();
        lines.add("closed\t" + PART + "\t" + CHANGES.size() + "\t" + full);
        CHANGES.forEach((pos, change) -> lines.add(pos.getX() + "\t" + pos.getY() + "\t" + pos.getZ() + "\t" + change.count + "\t"
                + change.time + "\t" + change.state + "\t" + change.from));
        try {
            var folder = event.getServer().getServerDirectory().resolve("live");
            Files.createDirectories(folder);
            Files.write(folder.resolve("blocks-part" + PART + ".tsv"), lines);
        } catch (IOException problem) {
            throw new UncheckedIOException(problem);
        }
        LogUtils.getLogger().info("AF_ZCT_BLOCKS closed part={} places={} full={}", PART, CHANGES.size(), full);
    }

    /** The game or mod code that led here, nearest first. */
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
