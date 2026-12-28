package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;

/**
 * Compiled only by tools/alpha3-zct-chute-guard.init.gradle. Before the first container of each visit it repeats the long
 * teleport that crashed run 52273398339, at the same generated smart chute. After that GunCityCheck makes its own long
 * teleports as it always did.
 *
 * <p>It moves the player, reads and logs. It places no block, handles no exception and does not touch what the guard does.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class LongTravel {
    private static final BlockPos CHUTE = new BlockPos(1911, 70, 6925);
    private static final ChunkPos HOME = new ChunkPos(CHUTE);
    /** The chute's chunk is three chunks away from here and is sent. Both places are inside the visited area. */
    private static final ChunkPos NEAR = new ChunkPos(116, 432);
    /** The player's chunk in the crash. The chute's chunk is nine chunks away, and the client reaches seven. */
    private static final ChunkPos AWAY = new ChunkPos(110, 434);
    private static final int OUTBOUND = 3;
    private static final int LATER = 20;
    private static final int LIMIT = 600;
    private static final Set<String> CHUTES = Set.of("create:chute", "create:smart_chute");

    private enum Step { START, SETTLING, BASELINE, OUT, SENDING, WATCHING, RETURNED }
    // Written on the server thread, read on both.
    private static volatile int pass;
    /** Every trip has its own number, also the return. */
    private static volatile int trip;
    private static volatile String kind = "approach";
    // Set by the server and cleared by the client, or the other way round.
    private static volatile String ask;
    private static volatile int answered;
    // Server thread only.
    private static Step step = Step.START;
    private static int since;
    private static boolean sent;
    private static boolean finished;
    // Client thread only.
    private static LevelChunk chunk;
    private static boolean fresh;
    private static int ticks = -1;
    private static int firstTrip;
    private static String firstKind;

    private LongTravel() {}

    @SubscribeEvent
    public static void opening(ServerAboutToStartEvent event) {
        pass++;
        trip = answered = 0;
        kind = "approach";
        ask = null;
        step = Step.START;
        sent = finished = false;
    }

    /** Called in each server tick by the derived GunCityCheck before a container. True once this visit's trips are done. */
    static boolean ready(ServerPlayer player, ServerLevel level) {
        if (finished) return true;
        int now = level.getServer().getTickCount();
        if (step == Step.START) since = now;
        int waited = now - since;
        require(waited < LIMIT, "no progress at " + step + " of trip " + trip);
        switch (step) {
            case START -> {
                go(player, level, NEAR);
                next(Step.SETTLING, now);
            }
            case SETTLING -> {
                if (waited < 60) return false;
                look(level, "baseline");
                next(Step.BASELINE, now);
            }
            case BASELINE -> {
                if (ask != null) return false;
                go(player, level, AWAY);
                next(Step.OUT, now);
            }
            case OUT -> {
                if (waited < 30) return false;
                kind = trip < OUTBOUND ? "outbound" : "return";
                trip++;
                sent = false;
                go(player, level, NEAR);
                next(trip <= OUTBOUND ? Step.SENDING : Step.WATCHING, now);
            }
            case SENDING -> {
                if (!sent) return false;
                go(player, level, AWAY); // In the tick in which the chute's chunk was sent.
                next(Step.WATCHING, now);
            }
            case WATCHING -> {
                if (answered != trip) return false;
                if (trip <= OUTBOUND) next(Step.OUT, now);
                else {
                    look(level, "returned");
                    next(Step.RETURNED, now);
                }
            }
            case RETURNED -> {
                if (ask != null) return false;
                kind = "visit";
                finished = true;
                return true;
            }
        }
        return false;
    }

    @SubscribeEvent
    public static void sent(ChunkWatchEvent.Sent event) {
        if (event.getLevel().dimension() == ServerLevel.OVERWORLD && event.getPos().equals(HOME)) sent = true;
    }

    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ClientLevel && event.getChunk() instanceof LevelChunk loaded && loaded.getPos().equals(HOME)) {
            chunk = loaded;
            fresh = true;
        }
    }

    /** Runs before the guard, and before the first tick of a new chute. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void first(ClientTickEvent.Pre event) {
        var level = Minecraft.getInstance().level;
        if (level == null) {
            chunk = null;
            fresh = false;
            ticks = -1;
        }
        if (!fresh) return;
        fresh = false;
        firstTrip = trip;
        firstKind = kind;
        ticks = 0;
        log("first", level);
    }

    @SubscribeEvent
    public static void after(ClientTickEvent.Post event) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        if (chunk != null && ticks >= 0 && ++ticks == LATER) {
            ticks = -1;
            if (firstKind.equals("outbound") || firstKind.equals("return")) {
                log("later", level);
                answered = firstTrip;
            }
        }
        var moment = ask;
        if (moment != null) {
            describe("client", moment, level.getChunkSource().getChunk(HOME.x, HOME.z, ChunkStatus.FULL, false), "none");
            ask = null;
        }
    }

    private static void next(Step to, int now) {
        since = now;
        step = to;
    }

    /** An ordinary teleport. The second call is what the server does itself as soon as the client answers. */
    private static void go(ServerPlayer player, ServerLevel level, ChunkPos to) {
        int x = to.getMiddleBlockX();
        int z = to.getMiddleBlockZ();
        player.teleportTo(level, x + 0.5, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z), z + 0.5, 0, 90);
        level.getChunkSource().move(player);
    }

    /** Describes the chute's chunk on the server now, and lets the client describe its own in its next tick. */
    private static void look(ServerLevel level, String moment) {
        var here = level.getChunkSource().getChunkNow(HOME.x, HOME.z);
        var entity = here == null ? null : here.getBlockEntities().get(CHUTE);
        describe("server", moment, here, entity == null ? "none"
                : Integer.toHexString(entity.saveWithFullMetadata(level.registryAccess()).toString().hashCode()));
        ask = moment;
    }

    private static void describe(String side, String moment, LevelChunk here, String data) {
        if (here == null) {
            LogUtils.getLogger().info("AF_LONG_TRAVEL {} pass={} moment={} chunk=none", side, pass, moment);
            return;
        }
        long blocks = 0;
        var pos = new BlockPos.MutableBlockPos();
        for (int y = here.getMinBuildHeight(); y < here.getMaxBuildHeight(); y++) {
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    blocks = blocks * 31 + Block.getId(here.getBlockState(pos.set(HOME.getMinBlockX() + x, y, HOME.getMinBlockZ() + z)));
                }
            }
        }
        var entities = new TreeMap<String, String>();
        for (var entity : here.getBlockEntities().values()) entities.put(entity.getBlockPos().toShortString(), type(entity));
        LogUtils.getLogger().info("AF_LONG_TRAVEL {} pass={} moment={} chunk=found chute={} entity={} blocks={} entities={}:{} data={}",
                side, pass, moment, here.getBlockState(CHUTE), entities.getOrDefault(CHUTE.toShortString(), "none"),
                Long.toHexString(blocks), entities.size(), Integer.toHexString(entities.toString().hashCode()), data);
    }

    private static void log(String when, ClientLevel level) {
        long chutes = chunk.getBlockEntities().values().stream().filter(entity -> CHUTES.contains(type(entity))).count();
        LogUtils.getLogger().info("AF_LONG_TRAVEL {} pass={} trip={} kind={} reach={} chutes={} others={}", when, pass, firstTrip, firstKind,
                level.getChunkSource().getChunk(HOME.x, HOME.z, ChunkStatus.FULL, false) == chunk, chutes,
                chunk.getBlockEntities().size() - chutes);
    }

    private static String type(BlockEntity entity) {
        return String.valueOf(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()));
    }

    private static void require(boolean result, String check) {
        if (!result) throw new IllegalStateException("AF_LONG_TRAVEL failed " + check);
    }
}
