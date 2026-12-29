package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.PrimaryLevelData;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only by tools/alpha3-city-encounter.init.gradle. The first real encounter in a ZCT city, with the gun mods and Afterfall's
 * outbreak and infection on. One disposable save, two processes.
 *
 * <p>Part 1: a survival player stands on a street of Calvale. One zombie is added 24 to 32 blocks away, as with a summon command, at a
 * place that sees the player and has a way there. It then acts by itself. After its first hit the world becomes peaceful, which removes
 * it, and the world is saved with the open wound. Part 2 opens that save and waits until the wound has closed.
 *
 * <p>The player is placed once and never moves or attacks. No block, path, target, damage, wound or infection is set here.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class CityEncounter {
    private static final int PART = Integer.getInteger("afterfall.encounterPart", 0);
    private static final String WORLD = "zct-encounter";
    private static final long SEED = 3770L;
    private static final ChunkPos CENTER = new ChunkPos(201, -122);
    private static final int RADIUS = 4;
    private static final int CHUNKS = (2 * RADIUS + 1) * (2 * RADIUS + 1);
    /** Street 1 of runs 52515643372 and 52541978132. */
    private static final BlockPos STREET = new BlockPos(3182, 77, -1944);
    private static final int CLOSE = 24;
    private static final int OUTER = 32;
    private static final int HEIGHT = 4;
    private static final int SETTLE_TICKS = 200;
    private static final int CHASE_TICKS = 1200;
    private static final int AFTER_TICKS = 40;
    /** A wound bleeds for 60 seconds. */
    private static final int HEAL_TICKS = 1800;
    private static final long LIMIT = 900_000_000_000L;
    private static final String PROFILE_SCREEN = "com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen";
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_encounter", Comparator.comparingLong(ChunkPos::toLong));

    private enum Stage { TITLE, JOINING, LOADING, SETTLING, CHASING, AFTER, HEALING, LEAVE, LEAVING, DONE }

    private static volatile Stage stage = Stage.TITLE;
    private static long began;
    // Server thread only.
    private static int since;
    private static Zombie zombie;
    private static float damage;
    private static boolean own;
    private static long closed = -1;

    private CityEncounter() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.getOverlay() != null || stage == Stage.DONE) return;
        if (began == 0) began = System.nanoTime();
        require(System.nanoTime() - began < LIMIT, "timed out at " + stage + " on screen " + screenName(client));
        if (stage == Stage.TITLE && (client.screen instanceof TitleScreen || screenName(client).equals(PROFILE_SCREEN))) {
            for (var mod : List.of("zct_cities", "tacz", "lrtactical")) require(ModList.get().isLoaded(mod), mod + " is not loaded");
            require(Infection.enabled() && !AfterfallConfig.PERSONNEL.get(), "unexpected Afterfall switches");
            boolean exists = Files.exists(save(client).resolve("level.dat"));
            require(PART == 1 && !exists || PART == 2 && exists, "wrong save for part " + PART);
            LogUtils.getLogger().info("AF_ZCT_SAVE start scope=zct screen={}", screenName(client));
            stage = Stage.JOINING;
            if (PART == 1) create(client);
            else client.createWorldOpenFlows().openWorld(WORLD, () -> {
                throw new IllegalStateException("AF_ZCT_ENCOUNTER failed opening cancelled");
            });
        } else if (stage == Stage.LEAVE) {
            stage = Stage.LEAVING;
            client.level.disconnect();
            client.disconnect(new TitleScreen()); // Returns after the integrated server has saved and stopped.
            copy(save(client), client.gameDirectory.toPath().resolve("copies").resolve(Integer.toString(PART)));
            LogUtils.getLogger().info("AF_ZCT_SAVE copied pass={}", PART);
            stage = Stage.DONE;
            LogUtils.getLogger().info("AF_ZCT_SAVE DONE pass={}", PART);
            client.stop();
        }
    }

    private static void create(Minecraft client) {
        var rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null); // Only the one zombie may hurt the player.
        var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.PEACEFUL, true, rules, WorldDataConfiguration.DEFAULT);
        client.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(SEED, true, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                        .getOrThrow(WorldPresets.NORMAL).createWorldDimensions(), new TitleScreen());
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        var level = server.overworld();
        int waited = server.getTickCount() - since;
        if (PART == 2 && closed < 0 && stage != Stage.JOINING && Wounds.remaining(player) == 0) closed = level.getGameTime();
        switch (stage) {
            case JOINING -> {
                require(level.getSeed() == SEED && player.gameMode.isSurvival(), "unexpected world or game mode");
                if (PART == 1) recordDataPacks(server);
                else state("loaded", player, level); // Before the wound runs on.
                if (server.getWorldData() instanceof PrimaryLevelData data) data.withConfirmedWarning(true);
                level.getChunkSource().addRegionTicket(TICKET, CENTER, RADIUS, CENTER);
                stage = Stage.LOADING;
            }
            case LOADING -> {
                long ready = ChunkPos.rangeClosed(CENTER, RADIUS).filter(pos -> level.getChunkSource().getChunkNow(pos.x, pos.z) != null).count();
                if (ready < CHUNKS) return;
                LogUtils.getLogger().info("AF_ZCT_SAVE ready pass={} chunks={}", PART, ready);
                since = server.getTickCount();
                if (PART == 1) {
                    level.setDayTime(18_000); // Midnight, as with the time command. A zombie burns by day.
                    player.teleportTo(level, STREET.getX() + 0.5, STREET.getY(), STREET.getZ() + 0.5, 0, 0);
                    stage = Stage.SETTLING;
                } else {
                    stage = Stage.HEALING;
                }
            }
            case SETTLING -> {
                if (waited < SETTLE_TICKS) return;
                since = server.getTickCount();
                stage = Stage.CHASING;
                if (!start(server, level, player)) leave(level);
            }
            case CHASING -> {
                if (damage > 0) {
                    LogUtils.getLogger().info("AF_ZCT_ENCOUNTER hit ticks={} damage={} own={} health={} bleeding={} infection={}", waited, damage, own,
                            player.getHealth(), Wounds.remaining(player), Infection.remaining(player));
                    server.setDifficulty(Difficulty.PEACEFUL, true);
                    since = server.getTickCount();
                    stage = Stage.AFTER;
                } else if (waited >= CHASE_TICKS || !zombie.isAlive() || !player.isAlive()) {
                    LogUtils.getLogger().info("AF_ZCT_ENCOUNTER stop reason={}",
                            !player.isAlive() ? "player_died" : !zombie.isAlive() ? "zombie_gone" : "no_hit");
                    leave(level);
                } else if (waited % 20 == 0) {
                    LogUtils.getLogger().info("AF_ZCT_ENCOUNTER chase ticks={} distance={} target={} x={} y={} z={}", waited,
                            Math.round(zombie.distanceTo(player)), zombie.getTarget() == player, zombie.getBlockX(), zombie.getBlockY(), zombie.getBlockZ());
                }
            }
            case AFTER -> {
                if (waited < AFTER_TICKS) return;
                state("left", player, level);
                leave(level);
            }
            case HEALING -> {
                if (closed < 0 && waited < HEAL_TICKS && player.isAlive()) return;
                LogUtils.getLogger().info("AF_ZCT_ENCOUNTER closed time={}", closed);
                state("end", player, level);
                leave(level);
            }
            default -> { }
        }
    }

    @SubscribeEvent
    public static void hurt(LivingDamageEvent.Post event) {
        if (stage != Stage.CHASING || damage > 0 || !(event.getEntity() instanceof ServerPlayer)) return;
        damage = event.getNewDamage();
        own = event.getSource().getDirectEntity() == zombie;
    }

    /** Adds the zombie at the nearest place on the street that sees the player and has a way there. Otherwise the log says why not. */
    private static boolean start(MinecraftServer server, ServerLevel level, ServerPlayer player) {
        var at = player.blockPosition();
        if (!at.equals(STREET) || !player.onGround() || !level.canSeeSky(at)) {
            LogUtils.getLogger().info("AF_ZCT_ENCOUNTER stop reason=player_not_on_street x={} y={} z={}", at.getX(), at.getY(), at.getZ());
            return false;
        }
        var places = new ArrayList<BlockPos>();
        for (var pos : BlockPos.betweenClosed(at.offset(-OUTER, -HEIGHT, -OUTER), at.offset(OUTER, HEIGHT, OUTER))) {
            double distance = pos.distSqr(at);
            if (distance > CLOSE * CLOSE && distance <= OUTER * OUTER && level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null
                    && SpawnPlacements.isSpawnPositionOk(EntityType.ZOMBIE, level, pos) && level.canSeeSky(pos)
                    && level.noCollision(EntityType.ZOMBIE.getSpawnAABB(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5))) places.add(pos.immutable());
        }
        places.sort(Comparator.<BlockPos>comparingDouble(pos -> pos.distSqr(at)).thenComparing(Comparator.naturalOrder()));
        int seen = 0;
        for (var pos : places) {
            var probe = new Zombie(level); // Joins the world only if this place fits.
            probe.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
            probe.setOnGround(true);
            if (!probe.hasLineOfSight(player)) continue;
            seen++;
            var path = probe.getNavigation().createPath(player, 1);
            if (path == null || !path.canReach()) continue;
            server.setDifficulty(Difficulty.NORMAL, true);
            zombie = probe;
            require(level.addFreshEntity(zombie), "the zombie was refused");
            LogUtils.getLogger().info("AF_ZCT_ENCOUNTER place x={} y={} z={} distance={} steps={} places={} seen={}", pos.getX(), pos.getY(), pos.getZ(),
                    Math.round(Math.sqrt(pos.distSqr(at))), path.getNodeCount(), places.size(), seen);
            return true;
        }
        LogUtils.getLogger().info("AF_ZCT_ENCOUNTER stop reason=no_place places={} seen={}", places.size(), seen);
        return false;
    }

    private static void state(String moment, ServerPlayer player, ServerLevel level) {
        LogUtils.getLogger().info("AF_ZCT_ENCOUNTER {} time={} alive={} health={} bleeding={} infection={}", moment, level.getGameTime(), player.isAlive(),
                String.format(Locale.ROOT, "%.1f", player.getHealth()), Wounds.remaining(player), Infection.remaining(player));
    }

    private static void leave(ServerLevel level) {
        level.getChunkSource().removeRegionTicket(TICKET, CENTER, RADIUS, CENTER);
        stage = Stage.LEAVE;
    }

    /** See ReopenCheck. A fresh level would otherwise be saved without its list of data packs. */
    private static void recordDataPacks(MinecraftServer server) {
        var packs = server.getPackRepository();
        var enabled = List.copyOf(packs.getSelectedIds());
        require(enabled.stream().noneMatch(id -> id.startsWith("file/")), "unexpected data packs " + enabled);
        var disabled = packs.getAvailableIds().stream().filter(id -> !enabled.contains(id)).toList();
        var data = server.getWorldData();
        data.setDataConfiguration(new WorldDataConfiguration(new DataPackConfig(enabled, disabled), data.enabledFeatures()));
    }

    private static String screenName(Minecraft client) {
        return client.screen == null ? "none" : client.screen.getClass().getName();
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
        if (!result) throw new IllegalStateException("AF_ZCT_ENCOUNTER failed " + check);
    }
}
