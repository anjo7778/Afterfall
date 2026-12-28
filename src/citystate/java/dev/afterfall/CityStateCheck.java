package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.state.BlockState;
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
 * Compiled only by tools/alpha3-state.init.gradle. Checks that Afterfall and the full ZCT vehicle profile keep each
 * other's data. The outbreak and infection switches are on and the player is in survival mode. The first visit gives the
 * player an infection, one dose, one hospital call and one use of district aid, then opens half of the loot containers
 * at the vehicle base and stores bandages in one of them. The world is saved and reopened twice.
 * state_check.py judges the live data written here and the stopped saves.
 *
 * <p>Infection, aid and the call go through Afterfall's own methods, opening and moving items through the server's
 * normal click handling. No key or mouse input is made up. The steps around it repeat LootCheck, which stays unchanged.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class CityStateCheck {
    private static final String WORLD = "zct-state";
    private static final int PASSES = 3;
    private static final int RADIUS = 4;
    private static final int SETTLE_TICKS = 40;
    private static final int MAX_EMPTIED = 2;
    private static final int MAX_STACKS = 25;
    private static final long LIMIT = 480_000_000_000L;
    private static final long MENU_LIMIT = 60_000_000_000L;
    private static final String PROFILE_SCREEN = "com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen";
    private static final long SEED = 7211L;
    /** The same 81 chunks as ReopenCheck. */
    private static final ChunkPos CENTER = new ChunkPos(114, 432);
    /** The 25 chunks that compare.py samples, all in one Afterfall district. */
    private static final ChunkPos SITE = new ChunkPos(114, 430);
    private static final int SITE_RADIUS = 2;
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_state", Comparator.comparingLong(ChunkPos::toLong));

    private enum Stage { TITLE, JOINING, GENERATING, SETTLING, OPENING, CLOSING, LEAVE, LEAVING, REOPEN, DONE }
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int pass = 1;
    private static long began;
    // Server thread only. The first visit chooses the containers, the later ones reuse them.
    private static final List<BlockPos> ALL = new ArrayList<>();
    private static final List<BlockPos> TARGETS = new ArrayList<>();
    private static final Map<BlockPos, BlockState> BLOCKS = new HashMap<>();
    private static int since;
    private static int index;
    private static int step;
    private static int emptied;
    private static int stacks;
    private static boolean stored;

    private CityStateCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.getOverlay() != null || stage == Stage.DONE) return;
        if (began == 0) began = System.nanoTime();
        require(System.nanoTime() - began < (stage == Stage.TITLE ? MENU_LIMIT : LIMIT),
                "pass " + pass + " timed out at " + stage + " on screen " + screenName(client));
        if (stage == Stage.TITLE && atMenu(client)) {
            for (var mod : List.of("zct_cities", "create", "railways", "createbigcannons", "simulated", "sable")) {
                require(ModList.get().isLoaded(mod), mod + " is not loaded");
            }
            require(!ModList.get().isLoaded("tacz"), "TaCZ is not part of this profile");
            require(Infection.enabled() && !AfterfallConfig.PERSONNEL.get(), "unexpected Afterfall switches");
            LogUtils.getLogger().info("AF_ZCT_SAVE start scope=full screen={}", screenName(client));
            require(!Files.exists(save(client).resolve("level.dat")), "world already exists");
            began = System.nanoTime();
            stage = Stage.JOINING;
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            // Grass spreads and dies by random ticks. Without them, every changed block has another cause and must fail.
            rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, null);
            // Survival, because Afterfall ignores invulnerable players. Peaceful, so nothing else can hurt this one.
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.PEACEFUL, true,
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
                throw new IllegalStateException("AF_ZCT_STATE failed reopen cancelled");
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
                require(level.getSeed() == SEED && player.gameMode.isSurvival(), "unexpected world or game mode");
                require(level.getGameRules().getInt(GameRules.RULE_RANDOMTICKING) == 0, "random ticks are on");
                if (pass == 1) recordDataPacks(server);
                else recordState("loaded", player, level); // Before the timers run on.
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
                if (pass == 1) {
                    choose(level);
                    prepare(player, level);
                    recordState("given", player, level);
                }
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
                require(player.isAlive(), "the player died");
                record("left", player, level, ALL);
                recordState("left", player, level);
                level.getChunkSource().removeRegionTicket(TICKET, CENTER, RADIUS, CENTER);
                stage = Stage.LEAVE;
            }
            default -> { }
        }
    }

    /** Every second container of each loot table. At least one of each table stays closed as a control. */
    private static void choose(ServerLevel level) {
        var tables = new TreeMap<String, List<BlockPos>>();
        for (int dx = -SITE_RADIUS; dx <= SITE_RADIUS; dx++) {
            for (int dz = -SITE_RADIUS; dz <= SITE_RADIUS; dz++) {
                var chunk = level.getChunkSource().getChunkNow(SITE.x + dx, SITE.z + dz);
                for (var pos : chunk.getBlockEntitiesPos()) {
                    var data = chunk.getBlockEntityNbtForSaving(pos, level.registryAccess());
                    if (data != null && data.contains("LootTable")) {
                        tables.computeIfAbsent(data.getString("LootTable"), table -> new ArrayList<>()).add(pos.immutable());
                    }
                }
            }
        }
        for (var places : tables.values()) {
            places.sort(null);
            ALL.addAll(places);
            for (int i = 0; i + 1 < places.size(); i += 2) TARGETS.add(places.get(i));
        }
        LogUtils.getLogger().info("AF_ZCT_STATE containers={} to open={}", ALL.size(), TARGETS.size());
        require(!TARGETS.isEmpty(), "no containers to open");
    }

    /** Two spare bandages and two doses are supplied. The rest is Afterfall's own state. */
    private static void prepare(ServerPlayer player, ServerLevel level) {
        var hand = InteractionHand.MAIN_HAND;
        require(player.getItemInHand(hand).isEmpty(), "the player already holds something");
        player.setItemInHand(hand, new ItemStack(Afterfall.SUPPRESSANT.get(), 2));
        require(player.getInventory().add(new ItemStack(Afterfall.BANDAGE.get(), 2)), "no room for bandages");
        require(Infection.expose(player, Exposure.BITE, EquipmentSlot.CHEST, 0), "no infection");
        player.gameMode.useItem(player, level, player.getItemInHand(hand), hand);
        require(Infection.reserve(player) == Infection.DOSE && player.getItemInHand(hand).getCount() == 1, "dose not used");
        var data = RegionalOutbreak.get(level);
        var district = District.at(SITE.getMiddleBlockX(), SITE.getMiddleBlockZ());
        require(data.useAid(SEED, district), "no aid");
        require(data.dispatch(SEED, district, DistrictService.HOSPITAL,
                () -> player.getInventory().add(new ItemStack(Afterfall.BANDAGE.get()))), "no hospital call");
    }

    /** One step per tick: stand at the container, right-click it, move items on the first visit, close it. */
    private static void open(ServerPlayer player, ServerLevel level, BlockPos pos) {
        switch (step++) {
            case 0 -> player.teleportTo(level, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, 0, 90);
            case 2 -> {
                var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
                var result = player.gameMode.useItemOn(player, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit);
                require(player.containerMenu != player.inventoryMenu,
                        "no menu from " + level.getBlockState(pos) + " at " + pos.toShortString() + ", result " + result);
                record("opened", null, level, List.of(pos));
            }
            case 6 -> {
                require(player.containerMenu != player.inventoryMenu, "menu closed early at " + pos.toShortString());
                if (pass == 1 && !empty(player, pos) && !stored) storeBandages(player, pos);
            }
            case 8 -> {
                player.closeContainer();
                index++;
                step = 0;
            }
            default -> { }
        }
    }

    /** Takes everything out of up to two containers. */
    private static boolean empty(ServerPlayer player, BlockPos pos) {
        var menu = player.containerMenu;
        var filled = menu.slots.stream().filter(slot -> slot.container != player.getInventory() && slot.hasItem()).toList();
        if (filled.isEmpty() || emptied == MAX_EMPTIED || stacks + filled.size() > MAX_STACKS) return false;
        for (var slot : filled) menu.clicked(slot.index, 0, ClickType.QUICK_MOVE, player);
        emptied++;
        stacks += filled.size();
        LogUtils.getLogger().info("AF_ZCT_STATE took {} stacks at {}", filled.size(), pos.toShortString());
        return true;
    }

    /** Puts the bandages into the first container that is not emptied. The remaining dose stays with the player. */
    private static void storeBandages(ServerPlayer player, BlockPos pos) {
        var menu = player.containerMenu;
        var carried = menu.slots.stream().filter(slot -> slot.container == player.getInventory()
                && slot.getItem().is(Afterfall.BANDAGE.get())).toList();
        for (var slot : carried) menu.clicked(slot.index, 0, ClickType.QUICK_MOVE, player);
        stored = true;
        LogUtils.getLogger().info("AF_ZCT_STATE stored bandages at {}", pos.toShortString());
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

    /** Afterfall's timers on the player and its district ledger, as they would be saved now. */
    private static void recordState(String moment, ServerPlayer player, ServerLevel level) {
        var data = new CompoundTag();
        data.putLong("Time", level.getGameTime());
        data.put("Player", player.getPersistentData().copy());
        data.put("Ledger", RegionalOutbreak.get(level).save(new CompoundTag(), level.registryAccess()));
        write(data, level.getServer().getServerDirectory().resolve("state").resolve(pass + "-" + moment + ".nbt"));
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
        require(enabled.contains("file/no-tacz"), "the no-tacz overlay is not enabled");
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
        if (!result) throw new IllegalStateException("AF_ZCT_STATE failed " + check);
    }
}
