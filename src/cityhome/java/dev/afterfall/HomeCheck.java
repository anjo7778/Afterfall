package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.PrimaryLevelData;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only by tools/alpha3-city-home.init.gradle. Processes 2 and 3 of one disposable save, after the first process of the
 * exploration check opened loot in Calvale and took some of it.
 *
 * <p>Process 2 places a marker and a chest on a street, puts the loot into the chest, goes so far away that the whole site is
 * unloaded, returns and opens the chest. Process 3 opens it after a restart and takes everything back. home_check.py judges.
 *
 * <p>Placing, opening and moving items use the server's normal click handling. The marker and the chest are the only supplied
 * items, as from the creative menu. No generated block is changed. Without a good place it builds nothing and closes normally.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class HomeCheck {
    private static final int PART = Integer.getInteger("afterfall.growthPart", 0);
    private static final String WORLD = "zct-guns";
    private static final long SEED = 3770L;
    private static final ChunkPos CENTER = new ChunkPos(201, -122);
    /** 27 chunks away, as in explore_far_check.py. The game keeps nothing of the site for a player there. */
    private static final ChunkPos FAR = new ChunkPos(201 + 27, -122);
    private static final int RADIUS = 4;
    private static final int CHUNKS = (2 * RADIUS + 1) * (2 * RADIUS + 1);
    /** A street of light gray concrete, chosen and visited in run 52515643372. Only x and z are used. */
    private static final BlockPos STREET = new BlockPos(3182, 77, -1944);
    private static final Block MARKER = Blocks.GOLD_BLOCK;
    private static final long LIMIT = 1_200_000_000_000L;
    private static final String PROFILE_SCREEN = "com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen";
    /**
     * What the player does, in order. build, open and take happen at the street, away is far off, the rest are records above the center.
     * Each record waits for the whole site, so the street is loaded when the player goes there.
     */
    private static final List<String> PLAN = PART == 2 ? List.of("loaded", "build", "stored", "away", "back", "open", "returned")
            : List.of("loaded", "take", "taken");
    private static final Set<String> HANDS = Set.of("build", "open", "take");

    private enum Stage { TITLE, JOINING, VISITING, LEAVE, LEAVING, DONE }

    private static volatile Stage stage = Stage.TITLE;
    private static long began;
    // Server thread only.
    private static final List<BlockPos> ALL = new ArrayList<>();
    private static final Set<ChunkPos> UNLOADED = new HashSet<>();
    private static BlockPos marker;
    private static BlockPos chest;
    private static int step;
    private static int phase;
    private static int since;
    private static boolean moved;
    private static boolean arrived;

    private HomeCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.getOverlay() != null || stage == Stage.DONE) return;
        if (began == 0) began = System.nanoTime();
        require(System.nanoTime() - began < LIMIT, "timed out at " + stage + ", step " + step + " on screen " + screenName(client));
        if (stage == Stage.TITLE && (client.screen instanceof TitleScreen || screenName(client).equals(PROFILE_SCREEN))) {
            var root = client.gameDirectory.toPath();
            require((PART == 2 || PART == 3) && Files.exists(save(client).resolve("level.dat"))
                    && Files.exists(root.resolve("copies/" + (PART - 1) + "/level.dat")) && !Files.exists(root.resolve("copies/" + PART)),
                    "this is not the save of the process before");
            LogUtils.getLogger().info("AF_ZCT_SAVE start scope=zct screen={}", screenName(client));
            stage = Stage.JOINING;
            client.createWorldOpenFlows().openWorld(WORLD, () -> {
                throw new IllegalStateException("AF_ZCT_HOME failed opening cancelled");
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
        if (stage == Stage.JOINING) {
            require(level.getSeed() == SEED && player.isCreative(), "unexpected world or game mode");
            if (server.getWorldData() instanceof PrimaryLevelData data) data.withConfirmedWarning(true);
            prepare(server.getServerDirectory().resolve("live"));
            stage = Stage.VISITING;
        } else if (stage == Stage.VISITING) {
            if (step == PLAN.size()) {
                stage = Stage.LEAVE;
            } else if (visit(PLAN.get(step), player, level)) {
                step++;
                phase = 0;
                moved = arrived = false;
            }
        }
    }

    @SubscribeEvent
    public static void unloaded(ChunkEvent.Unload event) {
        if (stage == Stage.VISITING && step < PLAN.size() && PLAN.get(step).equals("away")
                && event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD) {
            UNLOADED.add(event.getChunk().getPos());
        }
    }

    /** The containers of the city come from the record of the first process, the home from that of the second. */
    private static void prepare(Path live) {
        try (var files = Files.list(live.resolve("1-fresh"))) {
            files.map(file -> file.getFileName().toString()).filter(name -> !name.equals("player.nbt"))
                    .map(name -> name.replace(".nbt", "").split("_"))
                    .map(at -> new BlockPos(Integer.parseInt(at[0]), Integer.parseInt(at[1]), Integer.parseInt(at[2])))
                    .sorted().forEach(ALL::add);
            if (PART == 3) {
                var at = Arrays.stream(Files.readString(live.resolve("home.txt")).trim().split(" ")).mapToInt(Integer::parseInt).toArray();
                marker = new BlockPos(at[0], at[1], at[2]);
                chest = new BlockPos(at[3], at[4], at[5]);
            }
        } catch (IOException problem) {
            throw new UncheckedIOException(problem);
        }
    }

    /** Called in each tick until it returns true. */
    private static boolean visit(String name, ServerPlayer player, ServerLevel level) {
        int now = level.getServer().getTickCount();
        boolean away = name.equals("away");
        var target = away ? FAR : CENTER;
        if (!moved) {
            moved = true;
            since = now;
            if (HANDS.contains(name)) {
                go(player, level, stand(level), false);
            } else {
                go(player, level, new BlockPos(target.getMiddleBlockX(), 200, target.getMiddleBlockZ()), true); // As in the exploration.
            }
            return false;
        }
        if (HANDS.contains(name)) return now - since >= 20 && work(name, player, level);
        if (!arrived) {
            if (loaded(level, target) < CHUNKS || away && !gone(level)) return false;
            arrived = true;
            since = now;
        }
        if (now - since < (away ? 200 : 40)) return false;
        if (away) {
            LogUtils.getLogger().info("AF_ZCT_HOME away chunks={} site={} unloaded={}", loaded(level, FAR), loaded(level, CENTER),
                    ChunkPos.rangeClosed(CENTER, RADIUS).filter(UNLOADED::contains).count());
            return true;
        }
        if (step == 0) LogUtils.getLogger().info("AF_ZCT_SAVE ready pass={} chunks={}", PART, loaded(level, CENTER));
        record(name, player, level);
        return true;
    }

    /** One phase per tick. */
    private static boolean work(String name, ServerPlayer player, ServerLevel level) {
        int now = phase++;
        if (name.equals("build")) {
            switch (now) {
                case 0 -> {
                    var spots = spots(level);
                    if (spots.size() < 2 || player.getInventory().isEmpty() || !player.getOffhandItem().isEmpty()) {
                        LogUtils.getLogger().info("AF_ZCT_HOME inadequate places={} at {} inventory empty={}, nothing is built", spots,
                                stand(level).toShortString(), player.getInventory().isEmpty());
                        step = PLAN.size() - 1; // Saves and closes as usual.
                        return true;
                    }
                    marker = spots.get(0);
                    chest = spots.get(1);
                }
                case 2 -> place(player, level, MARKER, marker);
                case 4 -> place(player, level, Blocks.CHEST, chest);
                case 6 -> {
                    writeHome(level);
                    LogUtils.getLogger().info("AF_ZCT_HOME built marker={} on={} chest={} on={}", marker.toShortString(),
                            level.getBlockState(marker.below()), chest.toShortString(), level.getBlockState(chest.below()));
                }
                case 8 -> open(player, level);
                case 14 -> move(player, true);
                case 18 -> player.closeContainer();
                default -> { }
            }
            return now == 18;
        }
        switch (now) {
            case 0 -> open(player, level);
            case 6 -> {
                if (name.equals("take")) move(player, false);
            }
            case 10 -> player.closeContainer();
            default -> { }
        }
        return now == 10;
    }

    /** Two free places on solid ground under open sky, near the player but not next to each other. */
    private static List<BlockPos> spots(ServerLevel level) {
        var at = stand(level);
        var found = new ArrayList<BlockPos>();
        for (var near : BlockPos.betweenClosed(at.offset(-2, 0, -2), at.offset(2, 0, 2))) {
            var pos = near.atY(level.getHeight(Heightmap.Types.MOTION_BLOCKING, near.getX(), near.getZ()));
            if (pos.equals(at) || Math.abs(pos.getY() - at.getY()) > 1 || !level.getBlockState(pos).isAir() || !level.getBlockState(pos.above()).isAir()
                    || !level.canSeeSky(pos) || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) continue;
            if (found.isEmpty() || found.getFirst().distManhattan(pos) >= 3) found.add(pos);
            if (found.size() == 2) break;
        }
        return found;
    }

    private static BlockPos stand(ServerLevel level) {
        return STREET.atY(level.getHeight(Heightmap.Types.MOTION_BLOCKING, STREET.getX(), STREET.getZ()));
    }

    /** Uses the other hand, so that the looted stacks stay where they are. */
    private static void place(ServerPlayer player, ServerLevel level, Block block, BlockPos pos) {
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(block));
        var hit = new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false);
        var result = player.gameMode.useItemOn(player, level, player.getOffhandItem(), InteractionHand.OFF_HAND, hit);
        player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        require(level.getBlockState(pos).is(block), "cannot place " + block + " at " + pos.toShortString() + ", result " + result);
    }

    private static void open(ServerPlayer player, ServerLevel level) {
        var hit = new BlockHitResult(Vec3.atCenterOf(chest), Direction.UP, chest, false);
        var result = player.gameMode.useItemOn(player, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit);
        require(player.containerMenu != player.inventoryMenu, "the chest at " + chest.toShortString() + " does not open, block "
                + level.getBlockState(chest) + ", result " + result);
        LogUtils.getLogger().info("AF_ZCT_HOME opened stacks={}", player.containerMenu.slots.stream()
                .filter(slot -> slot.container != player.getInventory() && slot.hasItem()).count());
    }

    private static void move(ServerPlayer player, boolean store) {
        var menu = player.containerMenu;
        require(menu != player.inventoryMenu, "the chest closed early");
        var filled = menu.slots.stream().filter(slot -> slot.container == player.getInventory() == store && slot.hasItem()).toList();
        for (var slot : filled) menu.clicked(slot.index, 0, ClickType.QUICK_MOVE, player);
        LogUtils.getLogger().info("AF_ZCT_HOME {} stacks={}", store ? "stored" : "took", filled.size());
    }

    private static void go(ServerPlayer player, ServerLevel level, BlockPos pos, boolean flying) {
        player.teleportTo(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, flying ? 90 : 0);
        player.getAbilities().flying = flying;
        player.onUpdateAbilities();
    }

    private static int loaded(ServerLevel level, ChunkPos center) {
        return (int) ChunkPos.rangeClosed(center, RADIUS).filter(pos -> level.getChunkSource().getChunkNow(pos.x, pos.z) != null).count();
    }

    /** As in explore_check.py: every chunk of the site was unloaded, and neither its blocks nor its entities are loaded now. */
    private static boolean gone(ServerLevel level) {
        return loaded(level, CENTER) == 0 && ChunkPos.rangeClosed(CENTER, RADIUS)
                .allMatch(pos -> UNLOADED.contains(pos) && !level.areEntitiesLoaded(pos.toLong()));
    }

    /** Writes what the game would save now for the city's containers, the chest and the player's inventory. */
    private static void record(String moment, ServerPlayer player, ServerLevel level) {
        var folder = level.getServer().getServerDirectory().resolve("live").resolve(PART + "-" + moment);
        var places = new ArrayList<>(ALL);
        if (chest != null) places.add(chest);
        for (var pos : places) {
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            var data = chunk == null ? null : chunk.getBlockEntityNbtForSaving(pos, level.registryAccess());
            if (data == null) { // The judge reports it as missing.
                LogUtils.getLogger().info("AF_ZCT_HOME no container at {} when {}", pos.toShortString(), moment);
                continue;
            }
            write(data, folder.resolve(pos.getX() + "_" + pos.getY() + "_" + pos.getZ() + ".nbt"));
        }
        var data = new CompoundTag();
        data.put("Inventory", player.getInventory().save(new ListTag()));
        write(data, folder.resolve("player.nbt"));
    }

    private static void writeHome(ServerLevel level) {
        try {
            Files.writeString(level.getServer().getServerDirectory().resolve("live/home.txt"), marker.getX() + " " + marker.getY() + " " + marker.getZ()
                    + " " + chest.getX() + " " + chest.getY() + " " + chest.getZ());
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
        if (!result) throw new IllegalStateException("AF_ZCT_HOME failed " + check);
    }
}
