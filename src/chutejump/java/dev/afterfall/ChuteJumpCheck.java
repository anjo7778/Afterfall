package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Comparator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.EnchantingTableBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only by tools/alpha3-chute-guard.init.gradle. Repeats a real long teleport away from a Create smart chute in a new
 * flat world, in the same tick in which the server sent the chute's chunk. Without the guard the client is expected to crash.
 *
 * <p>An enchanting table stands in the same chunk. It counts its client ticks, so it shows whether other block entities are
 * skipped. This class handles no exception and removes nothing. chute_guard_check.py judges both runs.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class ChuteJumpCheck {
    private static final String WORLD = "chute-jump";
    private static final int ATTEMPTS = 10;
    /** Far beyond the client's reach. The chunk's place in the client's ring of 15 is one that the view at home never reuses. */
    private static final int DISTANCE = 37;
    private static final int LATER = 20;
    private static final long LIMIT = 300_000_000_000L;
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_chute_jump", Comparator.comparingLong(ChunkPos::toLong));

    private enum Stage { TITLE, JOINING, PLACING, SETTLING, ARRIVING, AWAY, RETURNING, LOOKING, SAVED, LEAVING, DONE }
    private static volatile Stage stage = Stage.TITLE;
    private static volatile ChunkPos far;
    private static volatile BlockPos chute;
    private static volatile BlockPos table;
    private static volatile int attempt;
    // Server thread only.
    private static ChunkPos home;
    private static CompoundTag before;
    private static boolean sent;
    private static int since;
    // Client thread only.
    private static long began;
    private static LevelChunk chunk;
    private static boolean fresh;
    private static int seenFor;
    private static int tableTime;

    private ChuteJumpCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.getOverlay() != null || stage == Stage.DONE) return;
        if (began == 0) began = System.nanoTime();
        require(System.nanoTime() - began < LIMIT, "timed out at " + stage);
        if (stage == Stage.TITLE && client.screen instanceof TitleScreen) {
            stage = Stage.JOINING;
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            var settings = new LevelSettings(WORLD, GameType.CREATIVE, false, Difficulty.PEACEFUL, true, rules, WorldDataConfiguration.DEFAULT);
            client.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(7211L, false, false),
                    registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), new TitleScreen());
        } else if (stage == Stage.LOOKING) {
            var level = client.level;
            var entity = level.getBlockEntity(chute);
            LogUtils.getLogger().info("AF_CHUTE_JUMP returned reach={} block={} chute={} table={}", reach(level),
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(chute).getBlock()),
                    entity == null ? "none" : BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()),
                    level.getBlockEntity(table) instanceof EnchantingTableBlockEntity);
            stage = Stage.SAVED;
        } else if (stage == Stage.LEAVING) {
            stage = Stage.DONE;
            client.level.disconnect();
            client.disconnect(new TitleScreen());
            LogUtils.getLogger().info("AF_CHUTE_JUMP DONE attempts={}", attempt);
            client.stop();
        }
        if (chunk != null && seenFor >= 0 && client.level != null && ++seenFor == LATER) {
            seenFor = -1;
            LogUtils.getLogger().info("AF_CHUTE_JUMP later attempt={} reach={} chute={} table_ticks={}", attempt, reach(client.level),
                    chunk.getBlockEntities().containsKey(chute), tableTime() - tableTime);
        }
    }

    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ClientLevel && event.getChunk() instanceof LevelChunk loaded
                && chute != null && loaded.getPos().equals(far)) {
            chunk = loaded;
            fresh = true;
        }
    }

    /** Runs before the guard, and before the new chute's first tick. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void first(ClientTickEvent.Pre event) {
        var level = Minecraft.getInstance().level;
        if (!fresh || level == null) return;
        fresh = false;
        seenFor = 0;
        tableTime = tableTime();
        LogUtils.getLogger().info("AF_CHUTE_JUMP first attempt={} reach={} chute={}", attempt, reach(level),
                chunk.getBlockEntities().containsKey(chute));
    }

    @SubscribeEvent
    public static void sent(ChunkWatchEvent.Sent event) {
        if (stage == Stage.ARRIVING && event.getPos().equals(far)) sent = true;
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
                home = player.chunkPosition();
                far = new ChunkPos(home.x + DISTANCE, home.z);
                level.getChunkSource().addRegionTicket(TICKET, far, 3, far);
                next(Stage.PLACING, server.getTickCount());
            }
            case PLACING -> {
                if (level.getChunkSource().getChunkNow(far.x, far.z) == null || waited < 100) return;
                var ground = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, far.getMiddleBlockPosition(0));
                table = ground.east(3);
                var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:smart_chute"));
                require(block != Blocks.AIR, "Create is not loaded");
                level.setBlockAndUpdate(ground.above(2), block.defaultBlockState());
                level.setBlockAndUpdate(table, Blocks.ENCHANTING_TABLE.defaultBlockState());
                chute = ground.above(2);
                next(Stage.SETTLING, server.getTickCount());
            }
            case SETTLING -> {
                if (waited < 40) return;
                before = saved(level);
                LogUtils.getLogger().info("AF_CHUTE_JUMP placed pos={},{},{}", chute.getX(), chute.getY(), chute.getZ());
                arrive(player, level);
            }
            case ARRIVING -> {
                require(waited < 400, "the chute's chunk was not sent");
                if (!sent) return;
                go(player, level, home);
                next(Stage.AWAY, server.getTickCount());
            }
            case AWAY -> {
                if (waited < 3 * LATER) return;
                if (attempt < ATTEMPTS) arrive(player, level);
                else {
                    go(player, level, far);
                    next(Stage.RETURNING, server.getTickCount());
                }
            }
            case RETURNING -> {
                if (waited >= 100) stage = Stage.LOOKING;
            }
            case SAVED -> {
                LogUtils.getLogger().info("AF_CHUTE_JUMP server same={}", before.equals(saved(level)));
                stage = Stage.LEAVING;
            }
            default -> { }
        }
    }

    private static void next(Stage to, int tick) {
        since = tick;
        stage = to;
    }

    private static void arrive(ServerPlayer player, ServerLevel level) {
        attempt++;
        sent = false;
        next(Stage.ARRIVING, level.getServer().getTickCount());
        go(player, level, far);
    }

    /** An ordinary teleport. The second call is what the server does itself as soon as the client answers. */
    private static void go(ServerPlayer player, ServerLevel level, ChunkPos to) {
        var place = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, to.getMiddleBlockPosition(0)).west(5);
        player.teleportTo(level, place.getX() + 0.5, place.getY(), place.getZ() + 0.5, 0, 0);
        level.getChunkSource().move(player);
    }

    private static CompoundTag saved(ServerLevel level) {
        var data = new CompoundTag();
        data.putString("block", level.getBlockState(chute).toString());
        data.put("chute", level.getBlockEntity(chute).saveWithFullMetadata(level.registryAccess()));
        return data;
    }

    private static boolean reach(ClientLevel level) {
        return chunk != null && level.getChunkSource().getChunk(far.x, far.z, ChunkStatus.FULL, false) == chunk;
    }

    private static int tableTime() {
        return chunk.getBlockEntities().get(table) instanceof EnchantingTableBlockEntity entity ? entity.time : -1;
    }

    private static void require(boolean result, String check) {
        if (!result) throw new IllegalStateException("AF_CHUTE_JUMP failed " + check);
    }
}
