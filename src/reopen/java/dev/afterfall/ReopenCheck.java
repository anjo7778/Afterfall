package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.PrimaryLevelData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkDataEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only with -Palpha3ReopenCheck. Creates one single-player ZCT world, visits a known site,
 * Calvale with ZCT alone or the vehicle base with the full profile, then saves and reopens it twice.
 * Each stopped save is copied for reopen_check.py and fuel_continuity.py, which judge the result.
 * The player is a spectator and nothing is built, opened or changed.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class ReopenCheck {
    private static final String WORLD = "zct-reopen";
    private static final int PASSES = 3;
    private static final int RADIUS = 4;
    private static final int HOLD_TICKS = 200;
    private static final long LIMIT = 480_000_000_000L;
    private static final long MENU_LIMIT = 60_000_000_000L;
    /** ZCT 0.58.0 shows this before the title on a first run. The choice is left unset, never guessed. */
    private static final String PROFILE_SCREEN = "com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen";
    private static final String SCOPE = System.getProperty("afterfall.reopenScope", "full");
    private static final boolean ZCT_ONLY = SCOPE.equals("zct");
    /** The full profile adds one visit that ends with explicit normal saves. The first three stay as they were. */
    private static final int VISITS = ZCT_ONLY ? PASSES : PASSES + 1;
    /**
     * 0 for all visits in one game process. In the restart check, process 1 makes the first visit and quits, then
     * process 2 opens the same world from disk for the second visit.
     */
    private static final int PART = Integer.getInteger("afterfall.restartPart", 0);
    private static final int LAST = PART == 0 ? VISITS : PART;
    private static final String ENGINE = "simulated:portable_engine";
    private static final long SEED = ZCT_ONLY ? 3770L : 7211L;
    private static final ChunkPos CENTER = ZCT_ONLY ? new ChunkPos(201, -122) : new ChunkPos(114, 432);
    private static final Vec3 VIEW = ZCT_ONLY ? new Vec3(3224.5, 100, -1943.5) : new Vec3(1835.5, 77, 6912.5);
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_reopen", Comparator.comparingLong(ChunkPos::toLong));

    private enum Stage { TITLE, JOINING, GENERATING, HOLDING, LEAVE, LEAVING, REOPEN, DONE }
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int pass = Math.max(1, PART);
    private static long began;
    private static int heldFrom;

    private ReopenCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.getOverlay() != null || stage == Stage.DONE) return;
        if (began == 0) began = System.nanoTime();
        // An unexpected question screen would otherwise wait for a click forever.
        require(System.nanoTime() - began < (stage == Stage.TITLE ? MENU_LIMIT : LIMIT),
                "pass " + pass + " timed out at " + stage + " on screen " + screenName(client));
        if (stage == Stage.TITLE && atMenu(client)) {
            require(ModList.get().isLoaded("zct_cities"), "ZCT Cities is not loaded");
            require(ModList.get().isLoaded("create") != ZCT_ONLY, "installed mods do not match scope " + SCOPE);
            LogUtils.getLogger().info("AF_ZCT_SAVE start scope={} screen={}", SCOPE, screenName(client));
            if (PART > 0) {
                LogUtils.getLogger().info("AF_ZCT_SAVE process part={} pid={} started={}", PART,
                        ProcessHandle.current().pid(), ManagementFactory.getRuntimeMXBean().getStartTime());
            }
            if (PART == 2) {
                require(Files.exists(save(client).resolve("level.dat")), "no world from the first process");
                began = System.nanoTime();
                stage = Stage.REOPEN;
                return;
            }
            require(!Files.exists(save(client).resolve("level.dat")), "world already exists");
            began = System.nanoTime();
            stage = Stage.JOINING;
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            // World packs already in the save folder, here the no-TaCZ overlay, are enabled automatically.
            var settings = new LevelSettings(WORLD, GameType.SPECTATOR, false, Difficulty.PEACEFUL, true,
                    rules, WorldDataConfiguration.DEFAULT);
            client.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(SEED, true, false),
                    registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.NORMAL).createWorldDimensions(), new TitleScreen());
        } else if (stage == Stage.LEAVE) {
            stage = Stage.LEAVING;
            client.level.disconnect();
            client.disconnect(new TitleScreen()); // Returns after the integrated server has saved and stopped.
            copy(save(client), client.gameDirectory.toPath().resolve("copies").resolve(Integer.toString(pass)));
            LogUtils.getLogger().info("AF_ZCT_SAVE copied pass={}", pass);
            if (pass == PASSES) LogUtils.getLogger().info("AF_ZCT_SAVE DONE passes={}", PASSES);
            if (pass == LAST) {
                if (PART > 0) LogUtils.getLogger().info("AF_ZCT_SAVE DONE part={}", PART);
                stage = Stage.DONE;
                client.stop();
            } else {
                pass++;
                began = System.nanoTime();
                stage = Stage.REOPEN;
            }
        } else if (stage == Stage.REOPEN && atMenu(client) && client.getSingleplayerServer() == null) {
            stage = Stage.JOINING;
            client.createWorldOpenFlows().openWorld(WORLD, () -> {
                throw new IllegalStateException("AF_ZCT_SAVE failed reopen cancelled");
            });
        }
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        var chunks = server.overworld().getChunkSource();
        if (stage == Stage.JOINING) {
            require(server.overworld().getSeed() == SEED && player.isSpectator(), "unexpected world or game mode");
            if (pass > 1) requireAtSite(player);
            else recordDataPacks(server);
            // Same as accepting the experimental settings screen once, which would block the reopen.
            if (server.getWorldData() instanceof PrimaryLevelData data) data.withConfirmedWarning(true);
            chunks.addRegionTicket(TICKET, CENTER, RADIUS, CENTER); // Never request terrain synchronously.
            stage = Stage.GENERATING;
        } else if (stage == Stage.GENERATING) {
            if (server.getTickCount() % 10 != 0) return;
            int ready = 0;
            for (int dx = -RADIUS; dx <= RADIUS; dx++) {
                for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                    if (chunks.getChunkNow(CENTER.x + dx, CENTER.z + dz) != null) ready++;
                }
            }
            if (ready < (2 * RADIUS + 1) * (2 * RADIUS + 1)) return;
            if (pass == 1) player.teleportTo(server.overworld(), VIEW.x, VIEW.y, VIEW.z, 0, 29);
            LogUtils.getLogger().info("AF_ZCT_SAVE ready pass={} chunks={}", pass, ready);
            siteFuel("ready", server.overworld());
            heldFrom = server.getTickCount();
            stage = Stage.HOLDING;
        } else if (stage == Stage.HOLDING && server.getTickCount() - heldFrom >= HOLD_TICKS) {
            requireAtSite(player);
            siteFuel("held", server.overworld());
            siteState("held", server.overworld());
            if (pass > PASSES) normalSaves(server);
            chunks.removeRegionTicket(TICKET, CENTER, RADIUS, CENTER);
            stage = Stage.LEAVE;
        }
    }

    /** The game posts this after it restored the block entities of a chunk and before they tick again. */
    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD
                && event.getChunk() instanceof LevelChunk chunk) fuel("loaded", level, chunk);
    }

    private static void siteFuel(String when, ServerLevel level) {
        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                var chunk = level.getChunkSource().getChunkNow(CENTER.x + dx, CENTER.z + dz);
                if (chunk != null) fuel(when, level, chunk);
            }
        }
    }

    /** Logs the value that each portable engine would save now. Read only, for the fuel check of reopen_check.py. */
    private static void fuel(String when, ServerLevel level, LevelChunk chunk) {
        for (var engine : engines(level, chunk)) {
            LogUtils.getLogger().info("AF_ZCT_SAVE fuel pass={} when={} time={} pos={},{},{} burn={}",
                    pass, when, level.getGameTime(), engine.getInt("x"), engine.getInt("y"), engine.getInt("z"), burn(engine));
        }
    }

    /** The last look at a chunk that unloads before or while the server stops. The game saves it right after this. */
    @SubscribeEvent
    public static void unloading(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD
                && event.getChunk() instanceof LevelChunk chunk) {
            for (var engine : engines(level, chunk)) state("unloading", level.getGameTime(), engine, chunk.isUnsaved());
        }
    }

    /** The world no longer ticks here, and nothing has been saved for the exit yet. */
    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        siteState("stopping", event.getServer().overworld());
    }

    /** Logs what the game itself writes for a chunk, taken from the data it is about to store. */
    @SubscribeEvent
    public static void written(ChunkDataEvent.Save event) {
        if (ZCT_ONLY || !(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) return;
        for (var tag : event.getData().getList("block_entities", Tag.TAG_COMPOUND)) {
            if (tag instanceof CompoundTag engine && engine.getString("id").equals(ENGINE)) {
                state("written", event.getData().getLong("LastUpdate"), engine, event.getChunk().isUnsaved());
            }
        }
    }

    /**
     * Two saves that a player can cause: opening the pause menu, then the stronger "save-all flush". Neither marks a
     * chunk as changed, so this shows whether a normal save would have kept the fuel.
     */
    private static void normalSaves(MinecraftServer server) {
        server.saveEverything(false, false, false);
        siteState("paused_save", server.overworld());
        server.saveEverything(false, true, true);
        siteState("flushed_save", server.overworld());
    }

    private static void siteState(String when, ServerLevel level) {
        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                var chunk = level.getChunkSource().getChunkNow(CENTER.x + dx, CENTER.z + dz);
                if (chunk == null) continue;
                for (var engine : engines(level, chunk)) state(when, level.getGameTime(), engine, chunk.isUnsaved());
            }
        }
    }

    /** For fuel_continuity.py. "unsaved" is Minecraft's own mark that a chunk has changed. It is only read. */
    private static void state(String when, long time, CompoundTag engine, boolean unsaved) {
        LogUtils.getLogger().info("AF_ZCT_SAVE state pass={} when={} time={} pos={},{},{} burn={} unsaved={}",
                pass, when, time, engine.getInt("x"), engine.getInt("y"), engine.getInt("z"), burn(engine), unsaved);
    }

    /** The data that each portable engine in a chunk would save now, with its position. */
    private static List<CompoundTag> engines(ServerLevel level, LevelChunk chunk) {
        if (ZCT_ONLY) return List.of();
        return List.copyOf(chunk.getBlockEntities().values()).stream()
                .filter(entity -> ENGINE.equals(String.valueOf(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()))))
                .map(entity -> entity.saveWithFullMetadata(level.registryAccess())).toList();
    }

    private static String burn(CompoundTag engine) {
        return engine.get("BurnTime") instanceof NumericTag number ? Double.toString(number.getAsDouble()) : "absent";
    }

    /**
     * createFreshLevel loads the packs but leaves the default configuration in the world data, and a default is
     * not written to level.dat. Record the loaded packs once, as the Create World screen and a dedicated server do.
     * The reopened worlds then save whatever Minecraft itself reads and keeps.
     */
    private static void recordDataPacks(MinecraftServer server) {
        var packs = server.getPackRepository();
        var enabled = List.copyOf(packs.getSelectedIds());
        require(enabled.contains("file/no-tacz"), "the no-tacz overlay is not enabled");
        var disabled = packs.getAvailableIds().stream().filter(id -> !enabled.contains(id)).toList();
        var data = server.getWorldData();
        data.setDataConfiguration(new WorldDataConfiguration(new DataPackConfig(enabled, disabled), data.enabledFeatures()));
        LogUtils.getLogger().info("AF_ZCT_SAVE recorded packs={}", enabled.size());
    }

    /** World calls replace the current menu, so neither screen needs a click. Any other screen times out by name. */
    private static boolean atMenu(Minecraft client) {
        return client.screen instanceof TitleScreen || screenName(client).equals(PROFILE_SCREEN);
    }

    private static String screenName(Minecraft client) {
        return client.screen == null ? "none" : client.screen.getClass().getName();
    }

    private static void requireAtSite(ServerPlayer player) {
        require(player.position().distanceTo(VIEW) < 0.01, "player at " + player.position() + " on pass " + pass);
    }

    private static Path save(Minecraft client) {
        return client.gameDirectory.toPath().resolve("saves").resolve(WORLD);
    }

    private static void copy(Path source, Path target) {
        try (var files = Files.walk(source)) {
            Files.createDirectories(target.getParent());
            for (var file : files.toList()) {
                if (!file.endsWith("session.lock")) Files.copy(file, target.resolve(source.relativize(file).toString()));
            }
        } catch (IOException problem) {
            throw new UncheckedIOException(problem);
        }
    }

    private static void require(boolean result, String check) {
        if (!result) throw new IllegalStateException("AF_ZCT_SAVE failed " + check);
    }
}
