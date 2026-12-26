package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Dedicated, opt-in preparation before players connect. Never force a synchronous chunk read. */
@EventBusSubscriber(modid = "afterfall", value = Dist.DEDICATED_SERVER)
public final class ArrivalPreparation {
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_arrival", Comparator.comparingLong(ChunkPos::toLong));
    private static final int LIMIT = 8;
    private static final int VIEW_RADIUS = 4;
    private static final long SECOND = 1_000_000_000L;
    private static final List<ChunkPos> order = new ArrayList<>();
    private static final List<ChunkPos> pending = new ArrayList<>();
    private static int issued;
    private static long start, ready, previous, peakGap, joined;
    private static boolean done;

    private static boolean configure(long seed) {
        String target = System.getProperty("afterfall.prepareArrival");
        if (target == null) return false;
        String[] fields = target.split(",", -1);
        try {
            if ((fields.length != 3 && fields.length != 4) || Long.parseLong(fields[0]) != seed
                    || !ModList.get().isLoaded("zct_cities")) {
                LogUtils.getLogger().error("STAGE requires seed,x,z[,radius] matching this ZCT overworld");
                return false;
            }
            int x = Integer.parseInt(fields[1]), z = Integer.parseInt(fields[2]);
            int radius = fields.length == 4 ? Integer.parseInt(fields[3]) : VIEW_RADIUS;
            if (radius < 1 || radius > 7 || Math.abs((long) x) > 29_999_000 || Math.abs((long) z) > 29_999_000) {
                LogUtils.getLogger().error("STAGE requires valid coordinates and radius 1 through 7");
                return false;
            }
            ChunkPos center = new ChunkPos(x >> 4, z >> 4);
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    order.add(new ChunkPos(center.x + dx, center.z + dz));
                }
            }
            order.sort(Comparator.comparingInt(center::distanceSquared));
            LogUtils.getLogger().info("STAGE preparing {} chunks around {}", order.size(), center);
            return true;
        } catch (NumberFormatException invalid) {
            LogUtils.getLogger().error("STAGE expected numeric seed,x,z[,radius]");
            return false;
        }
    }

    private static void release(ServerChunkCache cache, String reason) {
        for (int i = 0; i < issued; i++) {
            ChunkPos pos = order.get(i);
            cache.removeRegionTicket(TICKET, pos, 0, pos);
        }
        done = true;
        LogUtils.getLogger().info("STAGE released {} tickets ({})", issued, reason);
        order.clear();
        pending.clear();
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (done) return;
        var server = event.getServer();
        var level = server.overworld();
        long now = System.nanoTime();
        if (start == 0) {
            if (!"127.0.0.1".equals(server.getLocalIp()) || !configure(level.getSeed())) {
                done = true;
                return;
            }
            start = previous = now;
        }
        var cache = level.getChunkSource();
        boolean occupied = server.getPlayerCount() > 0;
        if (ready != 0) {
            if (occupied && joined == 0) joined = now;
            if (joined != 0 && now - joined >= 5 * SECOND) release(cache, "player handoff");
            else if (now - ready >= 300 * SECOND) release(cache, "idle timeout");
            return;
        }
        if (occupied || now - start >= 240 * SECOND) {
            release(cache, occupied ? "early login" : "generation timeout");
            return;
        }
        long gap = now - previous;
        peakGap = Math.max(peakGap, gap);
        previous = now;
        pending.removeIf(pos -> cache.getChunkNow(pos.x, pos.z) != null);
        if (issued == order.size() && pending.isEmpty()) {
            ready = now;
            LogUtils.getLogger().info("STAGE READY chunks={} ms={} peakTickGapMs={}",
                    issued, (now - start) / 1_000_000, peakGap / 1_000_000);
            return;
        }
        // Avoid dispatching more work immediately after a long tick.
        if (gap > 100_000_000L) return;
        for (int i = 0; i < 2 && pending.size() < LIMIT && issued < order.size(); i++) {
            ChunkPos pos = order.get(issued++);
            cache.addRegionTicket(TICKET, pos, 0, pos);
            pending.add(pos);
        }
    }
}
