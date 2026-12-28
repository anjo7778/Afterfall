package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.PrimaryLevelData;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only by tools/alpha3-gun.init.gradle. Opens loot containers at the ZCT vehicle base with TaCZ and LesRaisins
 * installed, in one fresh world that is saved and reopened twice. Next to half of the containers at the base center, it
 * opens military ones from all loaded chunks, because only those hold guns. The first visit takes the contents of one
 * container with a gun and of one with ammunition but no gun. gun_city_check.py judges the result.
 *
 * <p>Opening and moving items use the server's normal click handling. No item is supplied, no gun is fired and no key or
 * mouse input is made up. The steps around it repeat CityStateCheck, which refuses TaCZ and stays unchanged.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GunCityCheck {
    private static final String WORLD = "zct-guns";
    private static final int PASSES = 3;
    private static final int RADIUS = 4;
    private static final int SETTLE_TICKS = 40;
    private static final int MAX_STACKS = 27;
    /** For each military loot table. */
    private static final int MAX_MILITARY = 8;
    private static final long LIMIT = 480_000_000_000L;
    private static final long MENU_LIMIT = 60_000_000_000L;
    private static final String PROFILE_SCREEN = "com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen";
    private static final long SEED = 7211L;
    /** The same 81 chunks as CityStateCheck. */
    private static final ChunkPos CENTER = new ChunkPos(114, 432);
    /** The 25 chunks that compare.py samples. */
    private static final ChunkPos SITE = new ChunkPos(114, 430);
    private static final int SITE_RADIUS = 2;
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guns", Comparator.comparingLong(ChunkPos::toLong));

    private enum Stage { TITLE, JOINING, GENERATING, SETTLING, OPENING, CLOSING, LEAVE, LEAVING, REOPEN, DONE }
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int pass = 1;
    private static long began;
    // Server thread only. The first visit chooses the containers, the later ones reuse them.
    private static final List<BlockPos> ALL = new ArrayList<>();
    private static final List<BlockPos> TARGETS = new ArrayList<>();
    private static final Set<BlockPos> MILITARY = new HashSet<>();
    private static final Map<BlockPos, BlockState> BLOCKS = new HashMap<>();
    private static int since;
    private static int index;
    private static int step;
    private static int stacks;
    private static boolean tookGun;
    private static boolean tookAmmo;

    private GunCityCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.getOverlay() != null || stage == Stage.DONE) return;
        if (began == 0) began = System.nanoTime();
        require(System.nanoTime() - began < (stage == Stage.TITLE ? MENU_LIMIT : LIMIT),
                "pass " + pass + " timed out at " + stage + " on screen " + screenName(client));
        if (stage == Stage.TITLE && atMenu(client)) {
            for (var mod : List.of("zct_cities", "create", "railways", "createbigcannons", "simulated", "sable",
                    "tacz", "lrtactical")) {
                require(ModList.get().isLoaded(mod), mod + " is not loaded");
            }
            for (var mod : List.of("zct_lights", "pointblank")) {
                require(!ModList.get().isLoaded(mod), mod + " is not part of this profile");
            }
            LogUtils.getLogger().info("AF_ZCT_SAVE start scope=full screen={}", screenName(client));
            require(!Files.exists(save(client).resolve("level.dat")), "world already exists");
            began = System.nanoTime();
            stage = Stage.JOINING;
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, null); // As in CityStateCheck, grass must not change.
            // Creative, because a spectator cannot roll loot and a survival player could be hurt while moving around.
            var settings = new LevelSettings(WORLD, GameType.CREATIVE, false, Difficulty.PEACEFUL, true,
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
            if (pass == PASSES) {
                stage = Stage.DONE;
                LogUtils.getLogger().info("AF_ZCT_SAVE DONE passes={}", PASSES);
                client.stop();
            } else {
                pass++;
                began = System.nanoTime();
                stage = Stage.REOPEN;
            }
        } else if (stage == Stage.REOPEN && atMenu(client) && client.getSingleplayerServer() == null) {
            stage = Stage.JOINING;
            client.createWorldOpenFlows().openWorld(WORLD, () -> {
                throw new IllegalStateException("AF_ZCT_GUNS failed reopen cancelled");
            });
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
                if (pass == 1) recordDataPacks(server);
                if (server.getWorldData() instanceof PrimaryLevelData data) data.withConfirmedWarning(true);
                level.getChunkSource().addRegionTicket(TICKET, CENTER, RADIUS, CENTER);
                stage = Stage.GENERATING;
            }
            case GENERATING -> {
                int ready = 0;
                for (int dx = -RADIUS; dx <= RADIUS; dx++) {
                    for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                        if (level.getChunkSource().getChunkNow(CENTER.x + dx, CENTER.z + dz) != null) ready++;
                    }
                }
                if (ready < (2 * RADIUS + 1) * (2 * RADIUS + 1)) return;
                LogUtils.getLogger().info("AF_ZCT_SAVE ready pass={} chunks={}", pass, ready);
                if (pass == 1) choose(level);
                BLOCKS.clear();
                for (var pos : ALL) BLOCKS.put(pos, level.getBlockState(pos));
                record(pass == 1 ? "fresh" : "loaded", player, level, ALL);
                since = server.getTickCount();
                index = step = 0;
                stage = Stage.SETTLING;
            }
            case SETTLING -> {
                if (server.getTickCount() - since >= SETTLE_TICKS) stage = Stage.OPENING;
            }
            case OPENING -> {
                if (index < TARGETS.size()) open(player, level, TARGETS.get(index));
                else {
                    since = server.getTickCount();
                    stage = Stage.CLOSING;
                }
            }
            case CLOSING -> {
                if (server.getTickCount() - since < SETTLE_TICKS) return; // Barrels close a few ticks later.
                for (var pos : ALL) {
                    require(level.getBlockState(pos) == BLOCKS.get(pos), "block changed at " + pos.toShortString());
                }
                record("left", player, level, ALL);
                level.getChunkSource().removeRegionTicket(TICKET, CENTER, RADIUS, CENTER);
                stage = Stage.LEAVE;
            }
            default -> { }
        }
    }

    /**
     * At the base center every second container of each table, as in CityStateCheck. In all loaded chunks up to eight
     * containers of each military table. At least one of each table stays closed as a control.
     */
    private static void choose(ServerLevel level) {
        var site = new TreeMap<String, List<BlockPos>>();
        var military = new TreeMap<String, List<BlockPos>>();
        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                var chunk = level.getChunkSource().getChunkNow(CENTER.x + dx, CENTER.z + dz);
                boolean center = Math.abs(chunk.getPos().x - SITE.x) <= SITE_RADIUS
                        && Math.abs(chunk.getPos().z - SITE.z) <= SITE_RADIUS;
                for (var pos : chunk.getBlockEntitiesPos()) {
                    var data = chunk.getBlockEntityNbtForSaving(pos, level.registryAccess());
                    if (data == null || !data.contains("LootTable")) continue;
                    var table = data.getString("LootTable");
                    var group = table.endsWith("/military") ? military : center ? site : null;
                    if (group != null) group.computeIfAbsent(table, name -> new ArrayList<>()).add(pos.immutable());
                }
            }
        }
        for (var entry : military.entrySet()) {
            var places = entry.getValue();
            places.sort(null);
            ALL.addAll(places);
            MILITARY.addAll(places);
            // Opening one half of a double chest also rolls the other half, so those stay closed.
            var single = places.stream().filter(pos -> level.getBlockState(pos).getOptionalValue(ChestBlock.TYPE)
                    .orElse(ChestType.SINGLE) == ChestType.SINGLE).toList();
            var chosen = single.subList(0, Math.max(0, Math.min(MAX_MILITARY, Math.min(single.size(), places.size() - 1))));
            TARGETS.addAll(chosen);
            LogUtils.getLogger().info("AF_ZCT_GUNS table={} containers={} single={} to open={}",
                    entry.getKey(), places.size(), single.size(), chosen.size());
        }
        for (var places : site.values()) {
            places.sort(null);
            ALL.addAll(places);
            for (int i = 0; i + 1 < places.size(); i += 2) TARGETS.add(places.get(i));
        }
        LogUtils.getLogger().info("AF_ZCT_GUNS containers={} military={} to open={}",
                ALL.size(), MILITARY.size(), TARGETS.size());
        require(!TARGETS.isEmpty(), "no containers to open");
    }

    /** One step per tick: stand at the container, right-click it, take items on the first visit, close it. */
    private static void open(ServerPlayer player, ServerLevel level, BlockPos pos) {
        switch (step++) {
            case 0 -> player.teleportTo(level, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, 0, 90);
            case 2 -> {
                var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
                var result = player.gameMode.useItemOn(player, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit);
                if (player.containerMenu == player.inventoryMenu && pass == 1 && MILITARY.contains(pos)) {
                    // For example a chest below a solid block. It must then stay exactly as closed as the controls.
                    LogUtils.getLogger().info("AF_ZCT_GUNS cannot open {} at {}, result {}",
                            level.getBlockState(pos), pos.toShortString(), result);
                    TARGETS.remove(index);
                    step = 0;
                    return;
                }
                require(player.containerMenu != player.inventoryMenu,
                        "no menu from " + level.getBlockState(pos) + " at " + pos.toShortString() + ", result " + result);
                record("opened", null, level, List.of(pos));
            }
            case 6 -> {
                require(player.containerMenu != player.inventoryMenu, "menu closed early at " + pos.toShortString());
                if (pass == 1 && MILITARY.contains(pos)) take(player, pos);
            }
            case 8 -> {
                player.closeContainer();
                index++;
                step = 0;
            }
            default -> { }
        }
    }

    /** Takes everything out of the first container with a gun, and out of the first with ammunition but no gun. */
    private static void take(ServerPlayer player, BlockPos pos) {
        var menu = player.containerMenu;
        var filled = menu.slots.stream().filter(slot -> slot.container != player.getInventory() && slot.hasItem()).toList();
        boolean gun = filled.stream().anyMatch(slot -> is(slot.getItem(), "tacz:modern_kinetic_gun"));
        boolean ammo = !gun && filled.stream().anyMatch(slot -> is(slot.getItem(), "tacz:ammo"));
        if (!(gun && !tookGun || ammo && !tookAmmo) || stacks + filled.size() > MAX_STACKS) return;
        for (var slot : filled) menu.clicked(slot.index, 0, ClickType.QUICK_MOVE, player);
        tookGun |= gun;
        tookAmmo |= ammo;
        stacks += filled.size();
        LogUtils.getLogger().info("AF_ZCT_GUNS took {} stacks at {}, gun={}", filled.size(), pos.toShortString(), gun);
    }

    private static boolean is(ItemStack stack, String id) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(id);
    }

    /** Writes what the game would save now for these containers and, if given, for the player's inventory. */
    private static void record(String moment, ServerPlayer player, ServerLevel level, List<BlockPos> places) {
        var folder = level.getServer().getServerDirectory().resolve("live").resolve(pass + "-" + moment);
        for (var pos : places) {
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            var data = chunk == null ? null : chunk.getBlockEntityNbtForSaving(pos, level.registryAccess());
            require(data != null, "no container data at " + pos.toShortString());
            write(data, folder.resolve(pos.getX() + "_" + pos.getY() + "_" + pos.getZ() + ".nbt"));
        }
        if (player != null) {
            var data = new CompoundTag();
            data.put("Inventory", player.getInventory().save(new ListTag()));
            write(data, folder.resolve("player.nbt"));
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

    /** See ReopenCheck. A fresh level would otherwise be saved without its list of data packs. */
    private static void recordDataPacks(MinecraftServer server) {
        var packs = server.getPackRepository();
        var enabled = List.copyOf(packs.getSelectedIds());
        require(enabled.stream().noneMatch(id -> id.startsWith("file/")), "unexpected data packs " + enabled);
        var disabled = packs.getAvailableIds().stream().filter(id -> !enabled.contains(id)).toList();
        var data = server.getWorldData();
        data.setDataConfiguration(new WorldDataConfiguration(new DataPackConfig(enabled, disabled), data.enabledFeatures()));
    }

    private static boolean atMenu(Minecraft client) {
        return client.screen instanceof TitleScreen || screenName(client).equals(PROFILE_SCREEN);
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
        if (!result) throw new IllegalStateException("AF_ZCT_GUNS failed " + check);
    }
}
