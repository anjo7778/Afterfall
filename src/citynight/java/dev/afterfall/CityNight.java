package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.PrimaryLevelData;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only by tools/alpha3-city-night.init.gradle. The fourth process of one disposable save: Calvale was explored in three
 * processes before, and now has its first night with natural spawning. The player stands at three places, one after the other:
 * the shop, the highest opened container, and the land that was explored later. CityPopulationWatch counts the monsters.
 *
 * <p>It switches natural spawning and normal difficulty on and sets the clock once, as commands would. It spawns nothing, opens
 * no container, changes no block and makes up no input. The steps around it are those of GunCityCheck.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class CityNight {
    private static final String WORLD = "zct-guns";
    private static final int PART = 4;
    private static final long SEED = 3770L;
    private static final ChunkPos CENTER = new ChunkPos(201, -122);
    private static final int RADIUS = 4;
    private static final int CHUNKS = (2 * RADIUS + 1) * (2 * RADIUS + 1);
    /** Chunks east of the center, the first stop of the exploration check outside the site. */
    private static final int EAST = 9;
    private static final int STAY_TICKS = 1900;
    private static final long NIGHTFALL = 13_000;
    private static final long LIMIT = 1_200_000_000_000L;
    private static final String PROFILE_SCREEN = "com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen";
    /** The known shop, both corners inclusive. */
    private static final BlockPos SHOP_LOW = new BlockPos(3184, 68, -1937);
    private static final BlockPos SHOP_HIGH = new BlockPos(3193, 71, -1929);

    private enum Stage { TITLE, JOINING, LOADING, STAYING, LEAVE, LEAVING, DONE }
    private record Stop(String name, BlockPos pos) {}

    private static volatile Stage stage = Stage.TITLE;
    private static long began;
    // Server thread only.
    private static final List<Stop> STOPS = new ArrayList<>();
    private static int number;
    private static int since;

    private CityNight() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.getOverlay() != null || stage == Stage.DONE) return;
        if (began == 0) began = System.nanoTime();
        require(System.nanoTime() - began < LIMIT, "timed out at " + stage + " on screen " + screenName(client));
        if (stage == Stage.TITLE && (client.screen instanceof TitleScreen || screenName(client).equals(PROFILE_SCREEN))) {
            var root = client.gameDirectory.toPath();
            require(Files.exists(save(client).resolve("level.dat")) && Files.exists(root.resolve("copies/3/level.dat"))
                    && !Files.exists(root.resolve("copies/" + PART)), "this is not the save of the three processes before");
            LogUtils.getLogger().info("AF_ZCT_SAVE start scope=zct screen={}", screenName(client));
            stage = Stage.JOINING;
            client.createWorldOpenFlows().openWorld(WORLD, () -> {
                throw new IllegalStateException("AF_ZCT_NIGHT failed opening cancelled");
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

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        var level = server.overworld();
        switch (stage) {
            case JOINING -> {
                require(level.getSeed() == SEED && player.isCreative(), "unexpected world or game mode");
                if (server.getWorldData() instanceof PrimaryLevelData data) data.withConfirmedWarning(true);
                server.setDifficulty(Difficulty.NORMAL, true);
                server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(true, server);
                level.setDayTime(NIGHTFALL);
                stage = Stage.LOADING;
            }
            case LOADING -> {
                // The last process left the player above the center.
                long ready = ChunkPos.rangeClosed(CENTER, RADIUS).filter(pos -> level.getChunkSource().getChunkNow(pos.x, pos.z) != null).count();
                if (ready < CHUNKS) return;
                LogUtils.getLogger().info("AF_ZCT_SAVE ready pass={} chunks={}", PART, ready);
                choose(server.getServerDirectory().resolve("live/1-opened"));
                go(player, level);
                since = server.getTickCount();
                stage = Stage.STAYING;
            }
            case STAYING -> {
                if (server.getTickCount() - since < STAY_TICKS) return;
                if (++number == STOPS.size()) {
                    LogUtils.getLogger().info("AF_ZCT_NIGHT end stops={}", number);
                    stage = Stage.LEAVE;
                    return;
                }
                go(player, level);
                since = server.getTickCount();
            }
            default -> { }
        }
    }

    /** The first process recorded the containers that it opened. The player stands on them, as it did there. */
    private static void choose(Path folder) {
        List<BlockPos> opened;
        try (var files = Files.list(folder)) {
            opened = files.map(file -> file.getFileName().toString()).filter(name -> !name.equals("player.nbt"))
                    .map(name -> name.replace(".nbt", "").split("_"))
                    .map(at -> new BlockPos(Integer.parseInt(at[0]), Integer.parseInt(at[1]), Integer.parseInt(at[2]))).sorted().toList();
        } catch (IOException problem) {
            throw new UncheckedIOException(problem);
        }
        var shop = opened.stream().filter(CityNight::inShop).findFirst();
        var high = opened.stream().max(Comparator.comparingInt(BlockPos::getY));
        require(shop.isPresent() && high.isPresent(), "no opened container in the shop");
        STOPS.add(new Stop("shop", shop.get().above()));
        STOPS.add(new Stop("upper", high.get().above()));
        STOPS.add(new Stop("land", null)); // Its ground is only known once it is loaded.
    }

    private static boolean inShop(BlockPos pos) {
        return pos.getX() >= SHOP_LOW.getX() && pos.getX() <= SHOP_HIGH.getX() && pos.getY() >= SHOP_LOW.getY()
                && pos.getY() <= SHOP_HIGH.getY() && pos.getZ() >= SHOP_LOW.getZ() && pos.getZ() <= SHOP_HIGH.getZ();
    }

    private static void go(ServerPlayer player, ServerLevel level) {
        var stop = STOPS.get(number);
        var pos = stop.pos;
        if (pos == null) {
            var chunk = new ChunkPos(CENTER.x + EAST, CENTER.z);
            level.getChunk(chunk.x, chunk.z); // Explored before, so it is loaded from the save.
            pos = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, chunk.getMiddleBlockPosition(0));
        }
        player.getAbilities().flying = false;
        player.onUpdateAbilities();
        player.teleportTo(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
        LogUtils.getLogger().info("AF_ZCT_NIGHT stop={} x={} y={} z={} on={}", stop.name, pos.getX(), pos.getY(), pos.getZ(),
                level.getBlockState(pos.below()).getBlock());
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
        if (!result) throw new IllegalStateException("AF_ZCT_NIGHT failed " + check);
    }
}
