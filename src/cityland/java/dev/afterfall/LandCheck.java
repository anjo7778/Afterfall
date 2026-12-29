package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.PrimaryLevelData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only by tools/alpha3-city-land.init.gradle. Processes 2 and 3 of one disposable save, after the first process of the
 * exploration check opened loot in Calvale and took some of it.
 *
 * <p>Process 2 goes to land that did not exist before, opens ZCT containers there, stores a carried stack in each and takes one out,
 * drops a stack on the ground and puts a helmet on an armor stand. It leaves until that land is unloaded, and returns. Process 3
 * finds everything after a restart and takes it back. land_check.py judges.
 *
 * <p>Clicks use the server's normal handling. The stand and the helmet are the only supplied items, as from the creative menu. No
 * block is changed. Without a container or a free place nothing is touched and the game closes normally.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class LandCheck {
    private static final int PART = Integer.getInteger("afterfall.growthPart", 0);
    private static final String WORLD = "zct-guns";
    private static final long SEED = 3770L;
    private static final ChunkPos CENTER = new ChunkPos(201, -122);
    /** Chunks east of the site. The second one is used only if the first has no ZCT container or no free place. */
    private static final int[] LANDS = {9, -9};
    /** From the new land, away from the site. As in explore_far_check.py, the game keeps nothing over this distance. */
    private static final int FAR = 27;
    /** The first process may have finished chunks up to 6 away from the site's center. */
    private static final int NEW = 7;
    private static final int RADIUS = 4;
    private static final int CHUNKS = (2 * RADIUS + 1) * (2 * RADIUS + 1);
    private static final int CANDIDATES = 6;
    private static final int WANTED = 2;
    private static final long LIMIT = 1_200_000_000_000L;
    private static final String PROFILE_SCREEN = "com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen";
    /** What the player does, in order. The steps in HANDS happen on the spot, away is far off, the rest are records above the land. */
    private static final List<String> PLAN = PART == 2
            ? List.of("fresh", "trade", "leave", "left", "away", "back", "open", "returned")
            : List.of("loaded", "pick", "empty", "taken");
    private static final Set<String> HANDS = Set.of("trade", "leave", "open", "pick", "empty");

    private enum Stage { TITLE, JOINING, VISITING, LEAVE, LEAVING, DONE }

    private static volatile Stage stage = Stage.TITLE;
    private static long began;
    // Server thread only.
    private static final List<BlockPos> BOXES = new ArrayList<>();
    private static final Set<ChunkPos> UNLOADED = new HashSet<>();
    private static int land = LANDS[0];
    private static BlockPos spot;
    private static UUID item;
    private static UUID stand;
    private static boolean ready;
    private static int step;
    private static int phase;
    private static int index;
    private static int filled;
    private static int since;
    private static boolean moved;
    private static boolean arrived;

    private LandCheck() {}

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
                throw new IllegalStateException("AF_ZCT_LAND failed opening cancelled");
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
            if (PART == 3) readHeld(server.getServerDirectory().resolve("live/held.txt"));
            stage = Stage.VISITING;
        } else if (stage == Stage.VISITING) {
            if (step >= PLAN.size()) {
                stage = Stage.LEAVE;
            } else if (visit(PLAN.get(step), player, level)) {
                step++;
                phase = index = 0;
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

    private static ChunkPos land() {
        return new ChunkPos(CENTER.x + land, CENTER.z);
    }

    /** Called in each tick until it returns true. */
    private static boolean visit(String name, ServerPlayer player, ServerLevel level) {
        if (HANDS.contains(name)) {
            return switch (name) {
                case "leave" -> leave(player, level);
                case "pick" -> pick(player, level);
                default -> rounds(name, player, level);
            };
        }
        int now = level.getServer().getTickCount();
        boolean away = name.equals("away");
        var target = away ? new ChunkPos(land().x + Integer.signum(land) * FAR, land().z) : land();
        if (!moved) {
            moved = true;
            go(player, level, new Vec3(target.getMiddleBlockX() + 0.5, 200, target.getMiddleBlockZ() + 0.5));
            return false;
        }
        if (!arrived) {
            if (!complete(level, target) || away && !gone(level)) return false;
            arrived = true;
            since = now;
        }
        if (now - since < (away ? 200 : 40)) return false;
        if (away) {
            LogUtils.getLogger().info("AF_ZCT_LAND away chunks={} land={} unloaded={}", loaded(level, target), loaded(level, land()),
                    ChunkPos.rangeClosed(land(), RADIUS).filter(UNLOADED::contains).count());
            return true;
        }
        if (!ready) {
            ready = true;
            LogUtils.getLogger().info("AF_ZCT_SAVE ready pass={} chunks={}", PART, loaded(level, target));
        }
        if (name.equals("fresh") && !choose(player, level)) return false;
        record(name, player, level);
        return true;
    }

    /** Finds containers and a free place in the new land. If there are none, it moves on to the other side, or ends the visit. */
    private static boolean choose(ServerPlayer player, ServerLevel level) {
        var middle = land().getMiddleBlockPosition(0);
        ChunkPos.rangeClosed(land(), RADIUS).filter(LandCheck::isNew).forEach(at -> {
            var chunk = level.getChunkSource().getChunkNow(at.x, at.z);
            for (var pos : chunk.getBlockEntitiesPos()) {
                var data = chunk.getBlockEntityNbtForSaving(pos, level.registryAccess());
                if (data == null || !data.getString("LootTable").startsWith("zct")) continue;
                // One click on a double chest would roll the loot of two containers.
                var state = level.getBlockState(pos);
                if (state.hasProperty(ChestBlock.TYPE) && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) continue;
                BOXES.add(pos.immutable());
            }
        });
        int found = BOXES.size();
        BOXES.sort(Comparator.<BlockPos>comparingInt(pos -> flat(pos, middle)).thenComparing(Comparator.naturalOrder()));
        if (found > CANDIDATES) BOXES.subList(CANDIDATES, found).clear();
        spot = BlockPos.betweenClosedStream(middle.offset(-40, 0, -40), middle.offset(40, 0, 40))
                .map(pos -> pos.atY(level.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ())))
                .filter(pos -> free(level, pos) && free(level, pos.east(2)))
                .min(Comparator.comparingInt(pos -> flat(pos, middle))).orElse(null);
        boolean good = found > 0 && spot != null && !player.getInventory().isEmpty() && player.getOffhandItem().isEmpty();
        LogUtils.getLogger().info("AF_ZCT_LAND {} east={} containers={} first={} place={} inventory empty={}", good ? "chosen" : "inadequate", land,
                found, BOXES, spot, player.getInventory().isEmpty());
        if (good) return true;
        BOXES.clear();
        if (land == LANDS[0]) {
            land = LANDS[1];
            moved = arrived = false;
        } else {
            step = PLAN.size(); // Saves and closes as usual.
        }
        return false;
    }

    private static boolean isNew(ChunkPos pos) {
        return Math.abs(pos.x - CENTER.x) >= NEW;
    }

    /** Solid ground under open sky, with room for a player or a stand. */
    private static boolean free(ServerLevel level, BlockPos pos) {
        return isNew(new ChunkPos(pos)) && level.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ()) == pos.getY()
                && level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir() && level.canSeeSky(pos)
                && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP);
    }

    private static int flat(BlockPos pos, BlockPos from) {
        return Math.abs(pos.getX() - from.getX()) + Math.abs(pos.getZ() - from.getZ());
    }

    /** Opens the containers one after the other. trade stores and takes one stack in each until enough had loot, empty takes everything. */
    private static boolean rounds(String name, ServerPlayer player, ServerLevel level) {
        if (name.equals("trade") && phase == 0 && filled == WANTED) BOXES.subList(index, BOXES.size()).clear();
        if (index == BOXES.size()) return true;
        var pos = BOXES.get(index);
        if (phase == 5 && level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) return false; // The time limit applies.
        switch (phase++) {
            case 0 -> go(player, level, Vec3.atBottomCenterOf(pos.above()));
            case 5 -> {
                var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
                var result = player.gameMode.useItemOn(player, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit);
                boolean open = player.containerMenu != player.inventoryMenu;
                LogUtils.getLogger().info("AF_ZCT_LAND {} {} open={} stacks={} block={}", name, pos.toShortString(), open,
                        open ? stacks(player, false).size() : 0, level.getBlockState(pos));
                if (open) {
                    if (name.equals("trade")) recordBox("opened", level, pos);
                } else { // For example a chest below a solid block. It must then stay as it is.
                    require(name.equals("trade"), "a container no longer opens at " + pos.toShortString() + ", result " + result);
                    BOXES.remove(index);
                    phase = 0;
                }
            }
            case 8 -> {
                require(player.containerMenu != player.inventoryMenu, "the container closed early at " + pos.toShortString());
                var loot = stacks(player, false);
                if (name.equals("empty")) loot.forEach(slot -> quickMove(player, slot));
                if (name.equals("trade") && !loot.isEmpty()) {
                    var own = stacks(player, true);
                    if (!own.isEmpty()) quickMove(player, own.getLast()); // The first one that was picked up. The game fills from the end.
                    quickMove(player, loot.getFirst());
                    filled++;
                }
            }
            case 11 -> {
                player.closeContainer();
                index++;
                phase = 0;
            }
            default -> { }
        }
        return false;
    }

    /** The filled slots of the open menu that belong to the player, or to the container. */
    private static List<Slot> stacks(ServerPlayer player, boolean own) {
        return player.containerMenu.slots.stream().filter(slot -> slot.container == player.getInventory() == own && slot.hasItem()).toList();
    }

    private static void quickMove(ServerPlayer player, Slot slot) {
        player.containerMenu.clicked(slot.index, 0, ClickType.QUICK_MOVE, player);
    }

    /** Uses the other hand for the supplied things, so that the looted stacks stay where they are. */
    private static boolean leave(ServerPlayer player, ServerLevel level) {
        var place = spot.east(2);
        if (phase == 5 && level.getChunkSource().getChunkNow(place.getX() >> 4, place.getZ() >> 4) == null) return false;
        switch (phase++) {
            case 0 -> go(player, level, Vec3.atBottomCenterOf(spot)); // Looks down, so the dropped stack lands here.
            case 5 -> {
                player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.ARMOR_STAND));
                var hit = new BlockHitResult(Vec3.atBottomCenterOf(place), Direction.UP, place.below(), false);
                var result = player.gameMode.useItemOn(player, level, player.getOffhandItem(), InteractionHand.OFF_HAND, hit);
                var found = level.getEntitiesOfClass(ArmorStand.class, new AABB(place));
                require(found.size() == 1, "no single stand at " + place.toShortString() + ", result " + result);
                var helmet = new ItemStack(Items.IRON_HELMET);
                helmet.setDamageValue(7);
                helmet.set(DataComponents.CUSTOM_NAME, Component.literal("Afterfall land check"));
                player.setItemInHand(InteractionHand.OFF_HAND, helmet);
                found.getFirst().interactAt(player, new Vec3(0, 1.7, 0), InteractionHand.OFF_HAND); // In creative mode the hand keeps it.
                player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
                require(found.getFirst().getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET), "the stand has no helmet");
                stand = found.getFirst().getUUID();
            }
            case 7 -> {
                require(player.containerMenu == player.inventoryMenu, "a container is still open");
                var own = stacks(player, true).stream().filter(slot -> slot.getContainerSlot() < 36).toList();
                require(!own.isEmpty(), "there is nothing to drop");
                player.inventoryMenu.clicked(own.getLast().index, 1, ClickType.THROW, player);
                var found = level.getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(2), entity -> entity.getOwner() == player);
                require(found.size() == 1, "no single dropped stack, found " + found.size());
                item = found.getFirst().getUUID();
                writeHeld(level.getServer().getServerDirectory().resolve("live/held.txt"));
                LogUtils.getLogger().info("AF_ZCT_LAND left item={} at {} stand={} at {} on {}", item, spot.toShortString(), stand,
                        place.toShortString(), level.getBlockState(place.below()));
            }
            default -> { }
        }
        return phase == 9; // Leaves before the stack can be picked up again.
    }

    /** Walks over the dropped stack, as far as the server is concerned, and takes the helmet with an empty hand. */
    private static boolean pick(ServerPlayer player, ServerLevel level) {
        var dropped = level.getEntity(item);
        if (phase++ == 0) {
            LogUtils.getLogger().info("AF_ZCT_LAND picking item={} stand={}", dropped, level.getEntity(stand));
            if (dropped != null) go(player, level, dropped.position());
            return false;
        }
        if (phase < 5 || dropped != null && phase < 100) return false;
        if (level.getEntity(stand) instanceof ArmorStand found) {
            var result = found.interactAt(player, new Vec3(0, 1.7, 0), InteractionHand.OFF_HAND);
            LogUtils.getLogger().info("AF_ZCT_LAND picked item gone={} helmet={} result={}", dropped == null, player.getOffhandItem(), result);
        }
        return true;
    }

    private static void go(ServerPlayer player, ServerLevel level, Vec3 to) {
        player.teleportTo(level, to.x, to.y, to.z, 0, 90);
        player.getAbilities().flying = true; // A fall could trample something.
        player.onUpdateAbilities();
    }

    private static int loaded(ServerLevel level, ChunkPos center) {
        return (int) ChunkPos.rangeClosed(center, RADIUS).filter(pos -> level.getChunkSource().getChunkNow(pos.x, pos.z) != null).count();
    }

    private static boolean complete(ServerLevel level, ChunkPos center) {
        return loaded(level, center) == CHUNKS && ChunkPos.rangeClosed(center, RADIUS).allMatch(pos -> level.areEntitiesLoaded(pos.toLong()));
    }

    /** As in explore_check.py: every chunk of the land was unloaded, and neither its blocks nor its entities are loaded now. */
    private static boolean gone(ServerLevel level) {
        return loaded(level, land()) == 0 && ChunkPos.rangeClosed(land(), RADIUS)
                .allMatch(pos -> UNLOADED.contains(pos) && !level.areEntitiesLoaded(pos.toLong()));
    }

    /** Writes what the game would save now for the containers, the inventory, the dropped stack and the stand. */
    private static void record(String moment, ServerPlayer player, ServerLevel level) {
        for (var pos : BOXES) recordBox(moment, level, pos);
        var data = new CompoundTag();
        data.put("Inventory", player.getInventory().save(new ListTag()));
        write(data, folder(level, moment).resolve("player.nbt"));
        if (item == null) return;
        for (var uuid : List.of(item, stand)) { // The judge reports a missing one.
            var entity = level.getEntity(uuid);
            var saved = new CompoundTag();
            if (entity != null && entity.save(saved)) {
                write(saved, folder(level, moment + "-held").resolve(uuid.equals(item) ? "item.nbt" : "stand.nbt"));
            }
        }
    }

    private static void recordBox(String moment, ServerLevel level, BlockPos pos) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        var data = chunk == null ? null : chunk.getBlockEntityNbtForSaving(pos, level.registryAccess());
        if (data == null) { // The judge reports it as missing.
            LogUtils.getLogger().info("AF_ZCT_LAND no container at {} when {}", pos.toShortString(), moment);
            return;
        }
        write(data, folder(level, moment).resolve(pos.getX() + "_" + pos.getY() + "_" + pos.getZ() + ".nbt"));
    }

    private static Path folder(ServerLevel level, String moment) {
        return level.getServer().getServerDirectory().resolve("live").resolve(PART + "-" + moment);
    }

    private static void writeHeld(Path path) {
        var lines = new ArrayList<>(List.of("land " + land, "item " + item, "stand " + stand));
        for (var pos : BOXES) lines.add("box " + pos.getX() + " " + pos.getY() + " " + pos.getZ());
        try {
            Files.write(path, lines);
        } catch (IOException problem) {
            throw new UncheckedIOException(problem);
        }
    }

    private static void readHeld(Path path) {
        try {
            for (var line : Files.readAllLines(path)) {
                var words = line.split(" ");
                switch (words[0]) {
                    case "land" -> land = Integer.parseInt(words[1]);
                    case "item" -> item = UUID.fromString(words[1]);
                    case "stand" -> stand = UUID.fromString(words[1]);
                    default -> BOXES.add(new BlockPos(Integer.parseInt(words[1]), Integer.parseInt(words[2]), Integer.parseInt(words[3])));
                }
            }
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
        if (!result) throw new IllegalStateException("AF_ZCT_LAND failed " + check);
    }
}
