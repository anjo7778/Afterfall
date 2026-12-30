package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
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
 * Compiled only by tools/alpha3-service-loot.init.gradle. Two processes, one world with seed 3770. Part 1 generates the places that the
 * building survey found and lets every unopened container there roll its loot, by the call the game makes at the first opening.
 * Part 2 opens the save again and loads the same places. service_loot_check.py compares the two stopped saves.
 *
 * <p>The player stays a spectator at the world spawn. Nothing at the places ticks, and no block is changed.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class ServiceLoot {
    private record Site(String name, BlockPos from, BlockPos to) {
        List<ChunkPos> chunks() {
            return ChunkPos.rangeClosed(new ChunkPos(from), new ChunkPos(to)).toList();
        }

        boolean holds(BlockPos pos) {
            return pos.getX() >= from.getX() && pos.getX() <= to.getX() && pos.getY() >= from.getY() && pos.getY() <= to.getY()
                    && pos.getZ() >= from.getZ() && pos.getZ() <= to.getZ();
        }
    }

    /** From run 52653606251. The judge has the same boxes. */
    private static final List<Site> SITES = List.of(
            new Site("hospital", new BlockPos(3291, 88, -1935), new BlockPos(3333, 96, -1916)),
            new Site("police", new BlockPos(3344, 72, -1797), new BlockPos(3358, 84, -1776)),
            new Site("gun_store", new BlockPos(3087, 68, -1936), new BlockPos(3097, 74, -1919)),
            new Site("home", new BlockPos(2943, 68, -1757), new BlockPos(2952, 72, -1743)),
            new Site("shop", new BlockPos(2890, 88, -2058), new BlockPos(2899, 94, -1987)),
            new Site("office", new BlockPos(3244, 88, -1924), new BlockPos(3260, 96, -1907)),
            new Site("industry", new BlockPos(3581, 84, -1782), new BlockPos(3599, 88, -1721)));
    private static final int PART = Integer.getInteger("afterfall.servicePart", 0);
    private static final String WORLD = "zct-service";
    private static final long SEED = 3770L;
    private static final int HOLD_TICKS = 40;
    private static final long LIMIT = 900_000_000_000L;
    private static final long MENU_LIMIT = 60_000_000_000L;
    private static final String PROFILE_SCREEN = "com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen";
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_service", Comparator.comparingLong(ChunkPos::toLong));

    private enum Stage { TITLE, JOINING, GENERATING, HOLDING, LEAVE, DONE }

    private static volatile Stage stage = Stage.TITLE;
    private static long began;
    private static int heldFrom;

    private ServiceLoot() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.getOverlay() != null || stage == Stage.DONE) return;
        if (began == 0) began = System.nanoTime();
        var screen = client.screen == null ? "none" : client.screen.getClass().getName();
        require(System.nanoTime() - began < (stage == Stage.TITLE ? MENU_LIMIT : LIMIT), "timed out at " + stage + " on " + screen);
        if (stage == Stage.TITLE && (client.screen instanceof TitleScreen || screen.equals(PROFILE_SCREEN))) {
            for (var mod : List.of("zct_cities", "tacz", "lrtactical")) require(ModList.get().isLoaded(mod), mod + " is not loaded");
            require(AfterfallConfig.ALPHA3_WORLDGEN.get(), "alpha3Worldgen is off");
            began = System.nanoTime();
            stage = Stage.JOINING;
            if (PART == 2) {
                client.createWorldOpenFlows().openWorld(WORLD, () -> {
                    throw new IllegalStateException("AF_SERVICE failed reopen cancelled");
                });
                return;
            }
            require(PART == 1, "unknown part " + PART);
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
            LogUtils.getLogger().info("AF_SERVICE DONE part={}", PART);
            client.stop();
        }
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || server.getPlayerList().getPlayers().isEmpty()) return;
        var level = server.overworld();
        var chunks = level.getChunkSource();
        if (stage == Stage.JOINING) {
            require(level.getSeed() == SEED && server.getPlayerList().getPlayers().getFirst().isSpectator(), "unexpected world");
            if (server.getWorldData() instanceof PrimaryLevelData data) data.withConfirmedWarning(true);
            if (PART == 1) { // As in ReopenCheck: a fresh level does not write its loaded packs by itself.
                var packs = server.getPackRepository();
                var enabled = List.copyOf(packs.getSelectedIds());
                var disabled = packs.getAvailableIds().stream().filter(id -> !enabled.contains(id)).toList();
                var data = server.getWorldData();
                data.setDataConfiguration(new WorldDataConfiguration(new DataPackConfig(enabled, disabled), data.enabledFeatures()));
            }
            for (var site : SITES) for (var pos : site.chunks()) chunks.addRegionTicket(TICKET, pos, 0, pos);
            stage = Stage.GENERATING;
        } else if (stage == Stage.GENERATING && server.getTickCount() % 10 == 0) {
            if (SITES.stream().flatMap(site -> site.chunks().stream()).anyMatch(pos -> chunks.getChunkNow(pos.x, pos.z) == null)) return;
            for (var site : SITES) {
                int unopened = 0, filled = 0, other = 0;
                for (var pos : site.chunks()) {
                    for (var entity : new ArrayList<>(chunks.getChunkNow(pos.x, pos.z).getBlockEntities().values())) {
                        if (!site.holds(entity.getBlockPos())) continue;
                        if (!(entity instanceof RandomizableContainerBlockEntity container)) continue;
                        if (container.getLootTable() == null) {
                            other++;
                            continue;
                        }
                        unopened++;
                        if (PART != 1) continue;
                        var table = container.getLootTable().location();
                        container.unpackLootTable(null);
                        if (!container.isEmpty()) filled++;
                        for (int slot = 0; slot < container.getContainerSize(); slot++) {
                            var stack = container.getItem(slot);
                            if (!BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals("lrtactical")
                                    || stack.getComponentsPatch().get(DataComponents.MAX_STACK_SIZE) != null) continue;
                            LogUtils.getLogger().info("AF_SERVICE unlimited pos={} slot={} count={} limit={} data={}",
                                    entity.getBlockPos().toShortString().replace(" ", ""), slot, stack.getCount(),
                                    stack.getMaxStackSize(), stack.save(level.registryAccess()));
                        }
                        LogUtils.getLogger().info("AF_SERVICE roll site={} pos={} block={} table={}", site.name,
                                entity.getBlockPos().toShortString().replace(" ", ""),
                                BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()), table);
                    }
                }
                LogUtils.getLogger().info("AF_SERVICE site={} part={} unopened={} filled={} other={}", site.name, PART, unopened, filled, other);
            }
            heldFrom = server.getTickCount();
            stage = Stage.HOLDING;
        } else if (stage == Stage.HOLDING && server.getTickCount() - heldFrom >= HOLD_TICKS) {
            for (var site : SITES) for (var pos : site.chunks()) chunks.removeRegionTicket(TICKET, pos, 0, pos);
            stage = Stage.LEAVE;
        }
    }

    private static void require(boolean result, String check) {
        if (!result) throw new IllegalStateException("AF_SERVICE failed " + check);
    }
}
