package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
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
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only by tools/alpha3-growth.init.gradle. Three game processes, one per part:
 * 1 generates the west of Calvale in a new world, 2 reopens that world and generates the rest next to it,
 * 3 generates all of it at once in another new world. growth_check.py compares the stopped saves.
 *
 * <p>The player stays a spectator at the spawn point. Each chunk has its own ticket at the lowest level that still
 * completes it, so nothing at the site ticks. A difference then comes from generation or saving, not from flowing
 * water or growing plants.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GrowthCheck {
    private static final int PART = Integer.getInteger("afterfall.growthPart", 0);
    private static final String WORLD = PART == 3 ? "zct-whole" : "zct-grown";
    private static final long SEED = 3770L;
    private static final ChunkPos CENTER = new ChunkPos(201, -122);
    private static final int RADIUS = 4;
    /** The last chunk column of the first visit. The shop is west of this border, the office east of it. */
    private static final int BORDER = 200;
    private static final int AWAY = 40;
    private static final int HOLD_TICKS = 40;
    private static final long LIMIT = 480_000_000_000L;
    private static final long MENU_LIMIT = 60_000_000_000L;
    private static final String PROFILE_SCREEN = "com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen";
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_growth", Comparator.comparingLong(ChunkPos::toLong));

    private enum Stage { TITLE, JOINING, GENERATING, HOLDING, LEAVE, DONE }
    private static volatile Stage stage = Stage.TITLE;
    private static long began;
    private static int heldFrom;

    private GrowthCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.getOverlay() != null || stage == Stage.DONE) return;
        if (began == 0) began = System.nanoTime();
        require(System.nanoTime() - began < (stage == Stage.TITLE ? MENU_LIMIT : LIMIT),
                "part " + PART + " timed out at " + stage + " on screen " + screenName(client));
        if (stage == Stage.TITLE && (client.screen instanceof TitleScreen || screenName(client).equals(PROFILE_SCREEN))) {
            require(PART >= 1 && PART <= 3, "unknown part " + PART);
            require(ModList.get().isLoaded("zct_cities"), "ZCT Cities is not loaded");
            require(!ModList.get().isLoaded("create") && !ModList.get().isLoaded("tacz"), "expected ZCT Cities alone");
            LogUtils.getLogger().info("AF_ZCT_SAVE start scope=zct screen={}", screenName(client));
            LogUtils.getLogger().info("AF_ZCT_SAVE process part={} pid={} started={}", PART,
                    ProcessHandle.current().pid(), ManagementFactory.getRuntimeMXBean().getStartTime());
            require(Files.exists(save(client).resolve("level.dat")) == (PART == 2), "wrong world state for part " + PART);
            began = System.nanoTime();
            stage = Stage.JOINING;
            if (PART == 2) {
                client.createWorldOpenFlows().openWorld(WORLD, () -> {
                    throw new IllegalStateException("AF_ZCT_GROWTH failed reopen cancelled");
                });
                return;
            }
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            var settings = new LevelSettings(WORLD, GameType.SPECTATOR, false, Difficulty.PEACEFUL, true,
                    rules, WorldDataConfiguration.DEFAULT);
            client.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(SEED, true, false),
                    registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.NORMAL).createWorldDimensions(), new TitleScreen());
        } else if (stage == Stage.LEAVE) {
            stage = Stage.DONE;
            client.level.disconnect();
            client.disconnect(new TitleScreen()); // Returns after the integrated server has saved and stopped.
            LogUtils.getLogger().info("AF_ZCT_SAVE DONE part={}", PART);
            client.stop();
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
            require(player.chunkPosition().getChessboardDistance(CENTER) > AWAY, "the player is too close to the site");
            if (PART != 2) recordDataPacks(server);
            // Same as accepting the experimental settings screen once, which would block the reopen.
            if (server.getWorldData() instanceof PrimaryLevelData data) data.withConfirmedWarning(true);
            for (var pos : wanted()) chunks.addRegionTicket(TICKET, pos, 0, pos); // Complete, but never ticking.
            stage = Stage.GENERATING;
        } else if (stage == Stage.GENERATING) {
            if (server.getTickCount() % 10 != 0) return;
            var wanted = wanted();
            if (wanted.stream().anyMatch(pos -> chunks.getChunkNow(pos.x, pos.z) == null)) return;
            LogUtils.getLogger().info("AF_ZCT_GROWTH ready part={} chunks={}", PART, wanted.size());
            heldFrom = server.getTickCount();
            stage = Stage.HOLDING;
        } else if (stage == Stage.HOLDING && server.getTickCount() - heldFrom >= HOLD_TICKS) {
            for (var pos : wanted()) chunks.removeRegionTicket(TICKET, pos, 0, pos);
            stage = Stage.LEAVE;
        }
    }

    /** West of the border in the first visit, all 81 chunks in the other two. */
    private static List<ChunkPos> wanted() {
        var result = new ArrayList<ChunkPos>();
        for (int x = CENTER.x - RADIUS; x <= (PART == 1 ? BORDER : CENTER.x + RADIUS); x++) {
            for (int z = CENTER.z - RADIUS; z <= CENTER.z + RADIUS; z++) result.add(new ChunkPos(x, z));
        }
        return result;
    }

    /** As in ReopenCheck: createFreshLevel does not write the loaded packs to level.dat by itself. */
    private static void recordDataPacks(MinecraftServer server) {
        var packs = server.getPackRepository();
        var enabled = List.copyOf(packs.getSelectedIds());
        require(enabled.contains("file/no-tacz"), "the no-tacz overlay is not enabled");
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

    private static void require(boolean result, String check) {
        if (!result) throw new IllegalStateException("AF_ZCT_GROWTH failed " + check);
    }
}
