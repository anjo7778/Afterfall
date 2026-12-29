package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.PrimaryLevelData;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only by tools/alpha3-city-death.init.gradle. Processes 2 and 3 of one disposable save, after the first process of the
 * exploration check opened loot in Calvale and took some of it.
 *
 * <p>Process 2: the player stands on a street in survival mode with that loot. One zombie is added 24 to 32 blocks away, as in
 * CityEncounter.java, and acts by itself until the player is dead. The player respawns at the world spawn, and the world is saved.
 * Process 3: after a restart the player returns, looks from above as a spectator, and then walks over what they lost.
 *
 * <p>No damage, health, wound, infection, drop, block or target is set here. If the player survives, the game closes normally.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class DeathCheck {
    private static final int PART = Integer.getInteger("afterfall.growthPart", 0);
    private static final String WORLD = "zct-guns";
    private static final long SEED = 3770L;
    private static final int RADIUS = 4;
    private static final int CHUNKS = (2 * RADIUS + 1) * (2 * RADIUS + 1);
    /** Street 1 of runs 52515643372 and 52547810627, where a zombie reached the player. */
    private static final BlockPos STREET = new BlockPos(3182, 77, -1944);
    private static final ChunkPos AROUND = new ChunkPos(STREET);
    private static final int CLOSE = 24;
    private static final int OUTER = 32;
    private static final int HEIGHT = 4;
    private static final int SETTLE_TICKS = 200;
    private static final int FIGHT_TICKS = 3600;
    private static final int PICK_TICKS = 1200;
    private static final long LIMIT = 1_200_000_000_000L;
    private static final String PROFILE_SCREEN = "com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen";

    private enum Stage { TITLE, JOINING, LOADING, SETTLING, FIGHTING, DEAD, RESPAWNING, BACK, PICKING, LEAVE, LEAVING, DONE }

    private static volatile Stage stage = Stage.TITLE;
    private static long began;
    // Server thread only.
    private static final List<UUID> DROPS = new ArrayList<>();
    private static Zombie zombie;
    private static int since;

    private DeathCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.getOverlay() != null || stage == Stage.DONE) return;
        if (began == 0) began = System.nanoTime();
        require(System.nanoTime() - began < LIMIT, "timed out at " + stage + " on screen " + screenName(client));
        if (stage == Stage.TITLE && (client.screen instanceof TitleScreen || screenName(client).equals(PROFILE_SCREEN))) {
            var root = client.gameDirectory.toPath();
            require((PART == 2 || PART == 3) && Files.exists(save(client).resolve("level.dat"))
                    && Files.exists(root.resolve("copies/" + (PART - 1) + "/level.dat")) && !Files.exists(root.resolve("copies/" + PART)),
                    "this is not the save of the process before");
            require(Infection.enabled(), "Afterfall's outbreak and infection are not on");
            LogUtils.getLogger().info("AF_ZCT_SAVE start scope=zct screen={}", screenName(client));
            stage = Stage.JOINING;
            client.createWorldOpenFlows().openWorld(WORLD, () -> {
                throw new IllegalStateException("AF_ZCT_DEATH failed opening cancelled");
            });
        } else if (stage == Stage.DEAD && client.screen instanceof DeathScreen && client.player != null) {
            stage = Stage.RESPAWNING;
            client.player.respawn(); // What the button on the death screen does.
            client.setScreen(null);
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

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        var level = server.overworld();
        int now = server.getTickCount();
        int waited = now - since;
        switch (stage) {
            case JOINING -> {
                require(level.getSeed() == SEED && player.isCreative() == (PART == 2), "unexpected world or game mode");
                require(!level.getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY), "the inventory would be kept");
                if (server.getWorldData() instanceof PrimaryLevelData data) data.withConfirmedWarning(true);
                record(PART == 2 ? "fresh" : "loaded", player, level);
                if (PART == 3) readDrops(server.getServerDirectory().resolve("live/dropped.txt"));
                // A spectator loads the land, but picks nothing up.
                player.setGameMode(GameType.SPECTATOR);
                player.teleportTo(level, STREET.getX() + 0.5, STREET.getY() + 40, STREET.getZ() + 0.5, 0, 90);
                since = now;
                stage = Stage.LOADING;
            }
            case LOADING -> {
                if (!complete(level)) {
                    since = now;
                    return;
                }
                if (waited < 40) return;
                LogUtils.getLogger().info("AF_ZCT_SAVE ready pass={} chunks={}", PART, CHUNKS);
                since = now;
                if (PART == 2) {
                    level.setDayTime(18_000); // Midnight, as with the time command. A zombie burns by day.
                    player.teleportTo(level, STREET.getX() + 0.5, STREET.getY(), STREET.getZ() + 0.5, 0, 0);
                    player.setGameMode(GameType.SURVIVAL);
                    stage = Stage.SETTLING;
                } else {
                    record("found", player, level);
                    stage = Stage.PICKING;
                }
            }
            case SETTLING -> {
                if (waited < SETTLE_TICKS) return;
                since = now;
                stage = start(server, level, player) ? Stage.FIGHTING : Stage.LEAVE;
            }
            case FIGHTING -> {
                if (!player.isAlive()) {
                    server.setDifficulty(Difficulty.PEACEFUL, true); // Removes the zombie.
                    record("dropped", player, level);
                    writeDrops(server.getServerDirectory().resolve("live/dropped.txt"));
                    LogUtils.getLogger().info("AF_ZCT_DEATH dropped entities={} x={} y={} z={}", DROPS.size(), player.getBlockX(), player.getBlockY(),
                            player.getBlockZ());
                    stage = Stage.DEAD;
                } else if (waited >= FIGHT_TICKS || !zombie.isAlive()) {
                    LogUtils.getLogger().info("AF_ZCT_DEATH stop reason={} health={}", zombie.isAlive() ? "survived" : "zombie_gone", player.getHealth());
                    server.setDifficulty(Difficulty.PEACEFUL, true);
                    stage = Stage.LEAVE;
                } else if (waited % 100 == 0) {
                    LogUtils.getLogger().info("AF_ZCT_DEATH fight ticks={} distance={} health={}", waited, Math.round(zombie.distanceTo(player)),
                            player.getHealth());
                }
            }
            case RESPAWNING -> {
                if (!player.isAlive()) return; // Still the old one.
                since = now;
                stage = Stage.BACK;
            }
            case BACK -> {
                if (waited < 100) return;
                LogUtils.getLogger().info("AF_ZCT_DEATH respawned alive={} health={} bleeding={} infection={} mode={} distance={}", player.isAlive(),
                        player.getHealth(), Wounds.remaining(player), Infection.remaining(player), player.gameMode.getGameModeForPlayer().getName(),
                        Math.round(Math.sqrt(player.blockPosition().distSqr(STREET))));
                record("respawned", player, level);
                stage = Stage.LEAVE;
            }
            case PICKING -> {
                var left = DROPS.stream().map(level::getEntity).filter(entity -> entity != null).toList();
                if (left.isEmpty() || waited >= PICK_TICKS) {
                    if (waited % 20 != 19) return; // The last stack has arrived by then.
                    LogUtils.getLogger().info("AF_ZCT_DEATH picked left={} ticks={}", left.size(), waited);
                    record("taken", player, level);
                    stage = Stage.LEAVE;
                } else if (waited % 20 == 0) {
                    var to = left.getFirst().position();
                    player.teleportTo(level, to.x, to.y, to.z, 0, 0);
                    if (player.isSpectator()) player.setGameMode(GameType.SURVIVAL);
                }
            }
            default -> { }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void died(LivingDeathEvent event) {
        if (stage != Stage.FIGHTING || !(event.getEntity() instanceof ServerPlayer player)) return;
        LogUtils.getLogger().info("AF_ZCT_DEATH died own={} bleeding={} infection={} cause={}", event.getSource().getDirectEntity() == zombie,
                Wounds.remaining(player), Infection.remaining(player), event.getSource().getMsgId());
    }

    /** What the game is about to drop. Only the names are kept. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void drops(LivingDropsEvent event) {
        if (stage != Stage.FIGHTING || !(event.getEntity() instanceof ServerPlayer)) return;
        for (var entity : event.getDrops()) DROPS.add(entity.getUUID());
    }

    /** As in CityEncounter.java: the nearest place on the street that sees the player and has a way there. */
    private static boolean start(MinecraftServer server, ServerLevel level, ServerPlayer player) {
        var at = player.blockPosition();
        if (!at.equals(STREET) || !player.onGround() || player.getInventory().isEmpty()) {
            LogUtils.getLogger().info("AF_ZCT_DEATH stop reason=not_ready x={} y={} z={} empty={}", at.getX(), at.getY(), at.getZ(),
                    player.getInventory().isEmpty());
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
        for (var pos : places) {
            var probe = new Zombie(level); // Joins the world only if this place fits.
            probe.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
            probe.setOnGround(true);
            if (!probe.hasLineOfSight(player)) continue;
            var path = probe.getNavigation().createPath(player, 1);
            if (path == null || !path.canReach()) continue;
            server.setDifficulty(Difficulty.NORMAL, true);
            zombie = probe;
            require(level.addFreshEntity(zombie), "the zombie was refused");
            LogUtils.getLogger().info("AF_ZCT_DEATH place x={} y={} z={} distance={}", pos.getX(), pos.getY(), pos.getZ(),
                    Math.round(Math.sqrt(pos.distSqr(at))));
            return true;
        }
        LogUtils.getLogger().info("AF_ZCT_DEATH stop reason=no_place places={}", places.size());
        return false;
    }

    private static boolean complete(ServerLevel level) {
        return ChunkPos.rangeClosed(AROUND, RADIUS).allMatch(pos -> level.getChunkSource().getChunkNow(pos.x, pos.z) != null
                && level.areEntitiesLoaded(pos.toLong()));
    }

    /** Writes what the game would save now for the inventory and for each dropped stack that still exists. */
    private static void record(String moment, ServerPlayer player, ServerLevel level) {
        var folder = level.getServer().getServerDirectory().resolve("live").resolve(PART + "-" + moment);
        var data = new CompoundTag();
        data.put("Inventory", player.getInventory().save(new ListTag()));
        write(data, folder.resolve("player.nbt"));
        for (var uuid : DROPS) {
            var entity = level.getEntity(uuid);
            var saved = new CompoundTag();
            if (entity != null && entity.save(saved)) write(saved, folder.resolveSibling(PART + "-" + moment + "-items").resolve(uuid + ".nbt"));
        }
    }

    private static void writeDrops(Path path) {
        try {
            Files.write(path, DROPS.stream().map(UUID::toString).toList());
        } catch (IOException problem) {
            throw new UncheckedIOException(problem);
        }
    }

    private static void readDrops(Path path) {
        try {
            for (var line : Files.readAllLines(path)) DROPS.add(UUID.fromString(line));
        } catch (IOException problem) {
            throw new UncheckedIOException(problem);
        }
    }

    private static void write(CompoundTag data, Path path) {
        try {
            Files.createDirectories(path.getParent());
            NbtIo.writeCompressed(data, path);
        } catch (IOException problem) {
            throw new UncheckedIOException(problem);
        }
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
        if (!result) throw new IllegalStateException("AF_ZCT_DEATH failed " + check);
    }
}
