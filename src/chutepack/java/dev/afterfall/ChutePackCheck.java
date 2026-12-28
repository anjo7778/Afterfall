package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Comparator;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.EnchantingTableBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Only for the test JAR of tools/alpha3-chute-pack.sh. Shows whether the packaged guard ever removes a chute from a chunk that
 * has just replaced an old one at the same place.
 *
 * <p>The client is held still between two ticks, like a long hitch. Meanwhile the server sends the chute's chunk, lowers the
 * render distance, raises it and sends the chunk again. Released, the client handles all of it before its next tick, so the
 * guard then sees the unreachable old chunk and its replacement at once. Afterwards one trip to the Nether replaces the world.
 *
 * <p>Records only. It handles no exception and removes nothing. chute_pack_check.py judges the log.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class ChutePackCheck {
    private static final String WORLD = "chute-pack";
    /** Replacements within one world. The return from the Nether is one more. */
    private static final int ATTEMPTS = 3;
    /** The start value in options.txt. */
    private static final int HIGH = 8;
    private static final int LOW = 2;
    /** Sent at 8, but beyond the client's reach at 2, which is five chunks. */
    private static final int DISTANCE = 7;
    private static final int LATER = 20;
    private static final long LIMIT = 480_000_000_000L;
    private static final long HOLD_LIMIT = 90_000_000_000L;
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_chute_pack", Comparator.comparingLong(ChunkPos::toLong));

    private enum Stage {
        TITLE, JOINING, PLACING, SETTLING, READY, HELD, RAISED, LOWERED, REPLACING, ARRIVED, RELEASED, SETTLED, LOWERING,
        NETHER, LOOKING, BACK, RETURNING, CHECKED, LEAVING, DONE
    }
    private static volatile Stage stage = Stage.TITLE;
    private static volatile ChunkPos far;
    private static volatile BlockPos chute;
    private static volatile BlockPos table;
    private static volatile int attempt;
    // Server thread only.
    private static Vec3 home;
    private static CompoundTag before;
    private static boolean sent;
    private static int since;
    // Client thread only.
    private static long began;
    private static LevelChunk old;
    private static LevelChunk fresh;
    private static BlockEntity kept;
    private static int loads;
    private static int seenFor = -1;
    private static int tableTime;

    private ChutePackCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.getOverlay() != null || stage == Stage.DONE) return;
        if (began == 0) began = System.nanoTime();
        require(System.nanoTime() - began < LIMIT, "timed out at " + stage);
        if (seenFor >= 0 && ++seenFor == LATER) {
            seenFor = -1;
            LogUtils.getLogger().info("AF_CHUTE_PACK later attempt={} reach={} new_same={} table_ticks={}", attempt,
                    reach(client.level), same(), tableTime() - tableTime);
            stage = stage == Stage.RELEASED ? Stage.SETTLED : Stage.CHECKED;
        }
        if (stage == Stage.TITLE && client.screen instanceof TitleScreen) {
            require(client.options.renderDistance().get() == HIGH, "unexpected render distance at the start");
            stage = Stage.JOINING;
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            var settings = new LevelSettings(WORLD, GameType.CREATIVE, false, Difficulty.PEACEFUL, true, rules, WorldDataConfiguration.DEFAULT);
            client.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(7211L, false, false),
                    registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), new TitleScreen());
        } else if (stage == Stage.READY) {
            old = null;
            fresh = null;
            loads = 0;
            stage = Stage.HELD;
            long held = System.nanoTime();
            while (stage != Stage.RELEASED) { // Packets wait in the client's queue until its next frame.
                require(System.nanoTime() - held < HOLD_LIMIT, "held too long at " + stage);
                LockSupport.parkNanos(5_000_000L);
            }
        } else if (stage == Stage.LOOKING) {
            LogUtils.getLogger().info("AF_CHUTE_PACK away dimension={} old_chute={}", client.level.dimension().location(), holds(fresh));
            stage = Stage.BACK;
        } else if (stage == Stage.LEAVING) {
            stage = Stage.DONE;
            client.level.disconnect();
            client.disconnect(new TitleScreen());
            LogUtils.getLogger().info("AF_CHUTE_PACK DONE attempts={}", attempt);
            client.stop();
        }
    }

    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ClientLevel level && level.dimension() == Level.OVERWORLD
                && event.getChunk() instanceof LevelChunk loaded && chute != null && loaded.getPos().equals(far)) {
            old = fresh;
            fresh = loaded;
            loads++;
        }
    }

    /** Runs before the guard, and before the first tick of either chute. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void beforeGuard(ClientTickEvent.Pre event) {
        if (loads == 0) return;
        kept = fresh.getBlockEntities().get(chute);
        seenFor = 0;
        tableTime = tableTime();
        LogUtils.getLogger().info("AF_CHUTE_PACK before attempt={} loads={} distinct={} old_chute={} new_chute={} reach={}", attempt,
                loads, old != null && old != fresh, holds(old), same(), reach(Minecraft.getInstance().level));
    }

    /** Runs after the guard in the same tick. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void afterGuard(ClientTickEvent.Pre event) {
        if (loads == 0) return;
        loads = 0;
        LogUtils.getLogger().info("AF_CHUTE_PACK after attempt={} old_chute={} new_same={}", attempt, holds(old), same());
    }

    @SubscribeEvent
    public static void sent(ChunkWatchEvent.Sent event) {
        if (event.getLevel().dimension() == Level.OVERWORLD && event.getPos().equals(far)) sent = true;
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        var level = server.overworld();
        int waited = server.getTickCount() - since;
        switch (stage) {
            case JOINING -> {
                home = player.position();
                far = new ChunkPos(player.chunkPosition().x + DISTANCE, player.chunkPosition().z);
                level.getChunkSource().addRegionTicket(TICKET, far, 3, far); // The chute's chunk is always there to be sent.
                render(LOW); // Before the chute exists, so the client never holds an older copy of it.
                next(Stage.PLACING, server.getTickCount());
            }
            case PLACING -> {
                if (level.getChunkSource().getChunkNow(far.x, far.z) == null || waited < 100) return;
                var ground = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, far.getMiddleBlockPosition(0));
                var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:smart_chute"));
                require(block != Blocks.AIR, "Create is not loaded");
                table = ground.east(3);
                level.setBlockAndUpdate(ground.above(2), block.defaultBlockState());
                level.setBlockAndUpdate(table, Blocks.ENCHANTING_TABLE.defaultBlockState());
                chute = ground.above(2);
                next(Stage.SETTLING, server.getTickCount());
            }
            case SETTLING -> {
                if (waited < 40) return;
                before = saved(level);
                LogUtils.getLogger().info("AF_CHUTE_PACK placed pos={},{},{}", chute.getX(), chute.getY(), chute.getZ());
                next(Stage.READY, server.getTickCount());
            }
            case HELD -> { // The client now stands still.
                attempt++;
                sent = false;
                render(HIGH);
                next(Stage.RAISED, server.getTickCount());
            }
            case RAISED -> {
                require(waited < 1200, "the chute's chunk was not sent");
                if (!sent) return;
                render(LOW); // Applied at the end of this tick.
                next(Stage.LOWERED, server.getTickCount());
            }
            case LOWERED -> {
                require(server.getPlayerList().getViewDistance() == LOW, "the lower distance was not applied");
                sent = false;
                render(HIGH);
                next(Stage.REPLACING, server.getTickCount());
            }
            case REPLACING -> {
                require(waited < 1200, "the chute's chunk was not sent again");
                if (sent) next(Stage.ARRIVED, server.getTickCount());
            }
            case ARRIVED -> {
                if (waited >= 10) next(Stage.RELEASED, server.getTickCount()); // Everything has reached the client's queue.
            }
            case SETTLED -> {
                if (attempt < ATTEMPTS) {
                    render(LOW);
                    next(Stage.LOWERING, server.getTickCount());
                } else {
                    var nether = server.getLevel(Level.NETHER);
                    require(nether != null, "there is no Nether");
                    player.teleportTo(nether, 0.5, 130, 0.5, 0, 0);
                    next(Stage.NETHER, server.getTickCount());
                }
            }
            case LOWERING -> {
                if (waited >= 40) next(Stage.READY, server.getTickCount());
            }
            case NETHER -> {
                if (waited >= 100) next(Stage.LOOKING, server.getTickCount());
            }
            case BACK -> {
                attempt++;
                next(Stage.RETURNING, server.getTickCount());
                player.teleportTo(level, home.x, home.y, home.z, 0, 0);
            }
            case CHECKED -> {
                LogUtils.getLogger().info("AF_CHUTE_PACK server same={}", before.equals(saved(level)));
                stage = Stage.LEAVING;
            }
            default -> { }
        }
    }

    private static void next(Stage to, int tick) {
        since = tick;
        stage = to;
    }

    /** The value that the video settings change, as in ChuteViewCheck. The single-player server reads it after this event. */
    private static void render(int distance) {
        Minecraft.getInstance().options.renderDistance().set(distance);
    }

    private static CompoundTag saved(ServerLevel level) {
        var data = new CompoundTag();
        data.putString("block", level.getBlockState(chute).toString());
        data.put("chute", level.getBlockEntity(chute).saveWithFullMetadata(level.registryAccess()));
        return data;
    }

    private static boolean holds(LevelChunk chunk) {
        return chunk != null && chunk.getBlockEntities().containsKey(chute);
    }

    /** The replacement still has the very chute that it arrived with. */
    private static boolean same() {
        return kept != null && fresh.getBlockEntities().get(chute) == kept && !kept.isRemoved();
    }

    private static boolean reach(ClientLevel level) {
        return level != null && level.getChunkSource().getChunk(far.x, far.z, ChunkStatus.FULL, false) == fresh;
    }

    private static int tableTime() {
        return fresh.getBlockEntities().get(table) instanceof EnchantingTableBlockEntity entity ? entity.time : -1;
    }

    private static void require(boolean result, String check) {
        if (!result) throw new IllegalStateException("AF_CHUTE_PACK failed " + check);
    }
}
