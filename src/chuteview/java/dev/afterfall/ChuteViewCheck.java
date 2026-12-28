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
 * Compiled only by tools/alpha3-chute-view.init.gradle. Lowers the render distance in the same tick in which the server sent
 * the chunk of a Create smart chute, in a new flat world. The player never moves. Without the guard a crash is expected.
 *
 * <p>Only the client's own setting is changed. The single-player server reads it at the end of each tick, right after this
 * class, and does the rest itself. The client then builds a smaller chunk list and leaves the chute's chunk out of it.
 *
 * <p>An enchanting table in the same chunk counts its client ticks, as in ChuteJumpCheck. This class handles no exception and
 * removes nothing. chute_view_check.py judges both runs.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class ChuteViewCheck {
    private static final String WORLD = "chute-view";
    private static final int ATTEMPTS = 10;
    /** The start value in options.txt. The client tells the server this once, when it joins. */
    private static final int HIGH = 8;
    private static final int LOW = 2;
    /** Sent at 8, but beyond the client's reach at 2, which is five chunks. */
    private static final int DISTANCE = 7;
    private static final int LATER = 20;
    private static final long LIMIT = 300_000_000_000L;
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_chute_view", Comparator.comparingLong(ChunkPos::toLong));

    private enum Stage { TITLE, JOINING, PLACING, SETTLING, RAISED, LOWERED, RETURNING, LOOKING, SAVED, LEAVING, DONE }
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

    private ChuteViewCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.getOverlay() != null || stage == Stage.DONE) return;
        if (began == 0) began = System.nanoTime();
        require(System.nanoTime() - began < LIMIT, "timed out at " + stage);
        if (stage == Stage.TITLE && client.screen instanceof TitleScreen) {
            require(client.options.renderDistance().get() == HIGH, "unexpected render distance at the start");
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
            LogUtils.getLogger().info("AF_CHUTE_VIEW returned reach={} block={} chute={} table={}", reach(level),
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(chute).getBlock()),
                    entity == null ? "none" : BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()),
                    level.getBlockEntity(table) instanceof EnchantingTableBlockEntity);
            stage = Stage.SAVED;
        } else if (stage == Stage.LEAVING) {
            stage = Stage.DONE;
            client.level.disconnect();
            client.disconnect(new TitleScreen());
            LogUtils.getLogger().info("AF_CHUTE_VIEW DONE attempts={}", attempt);
            client.stop();
        }
        if (chunk != null && seenFor >= 0 && client.level != null && ++seenFor == LATER) {
            seenFor = -1;
            LogUtils.getLogger().info("AF_CHUTE_VIEW later attempt={} reach={} chute={} table_ticks={}", attempt, reach(client.level),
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
        LogUtils.getLogger().info("AF_CHUTE_VIEW first attempt={} reach={} chute={}", attempt, reach(level),
                chunk.getBlockEntities().containsKey(chute));
    }

    @SubscribeEvent
    public static void sent(ChunkWatchEvent.Sent event) {
        if (stage == Stage.RAISED && event.getPos().equals(far)) sent = true;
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
                LogUtils.getLogger().info("AF_CHUTE_VIEW placed pos={},{},{}", chute.getX(), chute.getY(), chute.getZ());
                raise(server.getTickCount());
            }
            case RAISED -> {
                require(waited < 400, "the chute's chunk was not sent, " + state(player));
                if (!sent) return;
                LogUtils.getLogger().info("AF_CHUTE_VIEW lowering attempt={} {}", attempt, state(player));
                render(LOW);
                next(Stage.LOWERED, server.getTickCount());
            }
            case LOWERED -> {
                if (waited < 3 * LATER) return;
                if (attempt < ATTEMPTS) raise(server.getTickCount());
                else {
                    render(HIGH);
                    next(Stage.RETURNING, server.getTickCount());
                }
            }
            case RETURNING -> {
                if (waited >= 100) stage = Stage.LOOKING;
            }
            case SAVED -> {
                LogUtils.getLogger().info("AF_CHUTE_VIEW server same={}", before.equals(saved(level)));
                stage = Stage.LEAVING;
            }
            default -> { }
        }
    }

    private static void next(Stage to, int tick) {
        since = tick;
        stage = to;
    }

    private static void raise(int tick) {
        attempt++;
        sent = false;
        next(Stage.RAISED, tick);
        render(HIGH);
    }

    /**
     * The value that the video settings change. Called on the server thread, because only there is it known that the chunk was
     * just sent. The setting's own reaction is to mark the view for a new calculation.
     */
    private static void render(int distance) {
        Minecraft.getInstance().options.renderDistance().set(distance);
    }

    private static String state(ServerPlayer player) {
        return "view=" + player.getServer().getPlayerList().getViewDistance() + " requested=" + player.requestedViewDistance()
                + " moved=" + !player.chunkPosition().equals(home);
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
        if (!result) throw new IllegalStateException("AF_CHUTE_VIEW failed " + check);
    }
}
