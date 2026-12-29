package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Container;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** A remote test chunk in a disposable flat world. No client input, travel or simulated menu use. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class CacheRestart {
    private enum Phase { TITLE, READY, LOAD, DROP, EXIT, CLOSED, DONE }
    private static final int PASS = Integer.getInteger("afterfall.cachePass", 0);
    private static final Path CHECKPOINT = Path.of("cache.expected");
    private static final String WORLD = "Caches";
    private static final String MARK = "AfterfallCacheRun";
    private static final long START = System.nanoTime();
    private static final ChunkPos CELL = new ChunkPos(400, 400);
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_cache_probe", Comparator.comparingLong(ChunkPos::toLong));
    private static final List<String> TABLES = List.of("village/village_plains_house", "village/village_savanna_house",
            "village/village_desert_house", "village/village_snowy_house", "village/village_taiga_house",
            "shipwreck_supply", "abandoned_mineshaft");
    private static final int CART = 6, DRAIN = 7, SEALED = 8;
    private static volatile Phase phase = Phase.TITLE;
    private static CompoundTag expected = new CompoundTag();
    private static final ChestBlockEntity[] old = new ChestBlockEntity[9];
    private static MinecartChest cart;
    private static int stage, ticks, arrivals;

    private CacheRestart() {}

    private static void require(boolean ok, String why) {
        if (!ok) throw new IllegalStateException("AF_CACHE ERROR " + PASS + "/" + stage + " " + phase + " " + why);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) throws IOException {
        var mc = Minecraft.getInstance();
        require(System.nanoTime() - START < 420_000_000_000L, "deadline");
        if (mc.getOverlay() != null) return;
        if (phase == Phase.TITLE && mc.screen instanceof TitleScreen title) {
            require(mc.level == null && mc.getSingleplayerServer() == null && (PASS == 1 || PASS == 2), "profile");
            phase = Phase.READY;
            if (PASS == 2) {
                expected = NbtIo.readCompressed(CHECKPOINT, NbtAccounter.create(4_194_304L));
                stage = 3;
                mc.createWorldOpenFlows().openWorld(WORLD, () -> require(false, "reopen cancelled"));
                return;
            }
            require(!Files.exists(CHECKPOINT) && !Files.exists(Path.of("saves", WORLD)), "stale inputs");
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                    rules, WorldDataConfiguration.DEFAULT);
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(7227L, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
        } else if (phase == Phase.EXIT && mc.player != null && mc.screen == null) {
            phase = Phase.CLOSED;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            mc.setScreen(new TitleScreen());
        } else if (phase == Phase.CLOSED && mc.screen instanceof TitleScreen && mc.getSingleplayerServer() == null) {
            var owner = expected.getUUID("owner");
            var data = NbtIo.readCompressed(Path.of("saves", WORLD, "playerdata", owner + ".dat"),
                    NbtAccounter.create(8_388_608L));
            require(owner.equals(data.getUUID("UUID")), "wrong disk owner");
            phase = Phase.DONE;
            LogUtils.getLogger().info("AF_CACHE PASS process={} joins={} partial=7 empty=1 sealed=1 bandages=8", PASS, arrivals);
            mc.stop();
        }
    }

    private static BlockPos pos(int i) {
        return CELL.getBlockAt(3 + 4 * (i % 3), expected.getInt("y"), 3 + 4 * (i / 3));
    }

    private static ResourceKey<LootTable> key(int i) {
        return ResourceKey.create(Registries.LOOT_TABLE,
                ResourceLocation.withDefaultNamespace("chests/" + TABLES.get(i < DRAIN ? i : 0)));
    }

    @SubscribeEvent
    public static void joined(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel) || !(event.getEntity() instanceof MinecartChest vehicle)
                || !vehicle.chunkPosition().equals(CELL)) return;
        require(phase == Phase.LOAD && vehicle.getUUID().equals(expected.getUUID("cart"))
                && event.loadedFromDisk() == (stage != 0) && vehicle != cart && ++arrivals == (PASS == 1 ? stage + 1 : 1),
                "cart replacement, duplicate or wrong origin");
        cart = vehicle;
    }

    private static void load(ServerLevel level) {
        ticks = 0;
        phase = Phase.LOAD;
        level.getChunkSource().addRegionTicket(TICKET, CELL, 2, CELL);
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) throws IOException {
        if (phase != Phase.READY && phase != Phase.LOAD && phase != Phase.DROP) return;
        var level = event.getServer().overworld();
        if (level.players().isEmpty()) return;
        var owner = level.players().getFirst();
        require(!event.getServer().isDedicatedServer() && level.players().size() == 1
                && level.getSeed() == 7227L && owner.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && AfterfallConfig.ALPHA1_OUTBREAK.get() && ++ticks < 1200, "wrong session or timeout");
        if (phase == Phase.READY) {
            if (owner.tickCount < 60 || !owner.onGround()) return;
            if (PASS == 1) {
                require(owner.getInventory().isEmpty() && !owner.getPersistentData().contains(MARK), "fresh survivor");
                expected.putUUID("owner", owner.getUUID());
                expected.putUUID(MARK, UUID.randomUUID());
                expected.putInt("y", owner.getBlockY());
                owner.getPersistentData().putUUID(MARK, expected.getUUID(MARK));
            }
            require(owner.getUUID().equals(expected.getUUID("owner"))
                    && owner.getPersistentData().getUUID(MARK).equals(expected.getUUID(MARK))
                    && !level.hasChunkAt(pos(0)), "stale owner or chunk already loaded");
            load(level);
            return;
        }
        if (phase == Phase.DROP) {
            if (level.hasChunkAt(pos(0)) || level.areEntitiesLoaded(CELL.toLong()) || !cart.isRemoved()) return;
            require(cart.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK
                    && level.getEntity(cart.getUUID()) == null, "cart only hidden");
            for (var box : old) if (box != null && !box.isRemoved()) return;
            LogUtils.getLogger().info("AF_CACHE UNLOAD stage={} blocks=8 cart=1", stage);
            stage++;
            load(level);
            return;
        }
        if (!level.areEntitiesLoaded(CELL.toLong()) || !level.isPositionEntityTicking(pos(0))) return;
        if (stage == 0) create(level);
        if (cart == null || cart.isRemoved()) return;
        var carts = level.getEntitiesOfClass(MinecartChest.class, new AABB(pos(CART)).inflate(7));
        require(carts.size() == 1 && carts.getFirst() == cart && level.getEntity(cart.getUUID()) == cart
                && cart.blockPosition().equals(pos(CART)), "missing or extra chest cart");
        for (int i = 0; i <= SEALED; i++) {
            if (i == CART) continue;
            var box = (ChestBlockEntity) level.getBlockEntity(pos(i));
            require(box != null && box != old[i] && !box.isRemoved(), "chest was not reloaded " + i);
            old[i] = box;
        }
        if (stage <= 1) {
            for (int i = 0; i <= SEALED; i++) checkPending(i);
            if (stage == 0) {
                LogUtils.getLogger().info("AF_CACHE SEEDED pending=9");
            } else {
                require(owner.getInventory().isEmpty(), "unexpected inventory before withdrawal");
                for (int i = 0; i <= DRAIN; i++) withdraw(owner, i);
                expected.put("inventory", contents(owner, owner.getInventory()));
                LogUtils.getLogger().info("AF_CACHE TAKEN remaining={} bandages=8", expected.getInt("units"));
            }
        }
        if (stage >= 1) verify(owner);
        if (stage <= 1) {
            phase = Phase.DROP;
            ticks = 0;
            level.getChunkSource().removeRegionTicket(TICKET, CELL, 2, CELL);
        } else {
            if (PASS == 1) NbtIo.writeCompressed(expected, CHECKPOINT);
            level.getChunkSource().removeRegionTicket(TICKET, CELL, 2, CELL);
            phase = Phase.EXIT;
        }
    }

    // Pick deterministic positive controls on detached probes only. Each live table is assigned once.
    private static long select(ServerLevel level, int i) {
        for (long seed = 1; seed <= 64; seed++) {
            var probe = new ChestBlockEntity(pos(i), Blocks.CHEST.defaultBlockState());
            probe.setLevel(level);
            probe.setLootTable(key(i), seed);
            probe.unpackLootTable(null);
            if (probe.countItem(Afterfall.BANDAGE.get()) == 1 && units(probe) > 1) return seed;
        }
        throw new IllegalStateException("AF_CACHE ERROR no positive control for " + key(i));
    }

    private static void create(ServerLevel level) {
        require(PASS == 1 && !expected.hasUUID("cart"), "only initial setup can create containers");
        for (int i = 0; i <= SEALED; i++) {
            var at = pos(i);
            long seed = i >= DRAIN ? expected.getLong("seed0") : select(level, i);
            expected.putLong("seed" + i, seed);
            require(level.isEmptyBlock(at) && !level.isEmptyBlock(at.below()), "invalid flat site");
            if (i == CART) {
                var vehicle = new MinecartChest(level, at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
                vehicle.setLootTable(key(i), seed);
                expected.putUUID("cart", vehicle.getUUID());
                require(level.addFreshEntity(vehicle) && cart == vehicle, "cart creation");
            } else {
                level.setBlockAndUpdate(at, Blocks.CHEST.defaultBlockState());
                var box = (ChestBlockEntity) level.getBlockEntity(at);
                box.setLootTable(key(i), seed);
                box.setChanged();
            }
        }
    }

    // Never call getItem on an unopened control. That would generate the very inventory being checked.
    private static void checkPending(int i) {
        require(key(i).equals(i == CART ? cart.getLootTable() : old[i].getLootTable())
                && expected.getLong("seed" + i) == (i == CART ? cart.getLootTableSeed() : old[i].getLootTableSeed()),
                "missing pending table or changed seed " + i);
    }

    private static Container container(int i) {
        return i == CART ? cart : old[i];
    }

    private static int units(Container box) {
        int total = 0;
        for (int k = 0; k < box.getContainerSize(); k++) total += box.getItem(k).getCount();
        return total;
    }

    private static CompoundTag contents(ServerPlayer owner, Container box) {
        var result = new CompoundTag();
        for (int k = 0; k < box.getContainerSize(); k++) {
            result.put(Integer.toString(k), box.getItem(k).saveOptional(owner.registryAccess()));
        }
        return result;
    }

    private static int matching(Container box, ItemStack example) {
        int count = 0;
        for (int k = 0; k < box.getContainerSize(); k++) {
            var stack = box.getItem(k);
            if (ItemStack.isSameItemSameComponents(stack, example)) count += stack.getCount();
        }
        return count;
    }

    private static void withdraw(ServerPlayer owner, int i) {
        if (i == CART) cart.unpackChestVehicleLootTable(null);
        else old[i].unpackLootTable(null);
        var box = container(i);
        var bandage = Afterfall.BANDAGE.get();
        int count = units(box);
        require(count > 1 && box.countItem(bandage) == 1, "missing supplies " + i);
        var before = contents(owner, box);
        for (int k = 0; k < box.getContainerSize(); k++) {
            var item = box.getItem(k);
            if (item.isEmpty() || (i != DRAIN && !item.is(bandage))) continue;
            var sample = item.copy();
            int carried = matching(owner.getInventory(), sample);
            var take = box.removeItem(k, item.getCount());
            require(ItemStack.matches(sample, take) && owner.getInventory().add(take) && take.isEmpty()
                    && matching(owner.getInventory(), sample) == carried + sample.getCount(), "incomplete transfer");
            before.put(Integer.toString(k), new CompoundTag());
        }
        require(before.equals(contents(owner, box)) && units(box) == (i == DRAIN ? 0 : count - 1)
                && box.countItem(bandage) == 0, "wrong remaining contents " + i);
        expected.put("box" + i, before);
        expected.putInt("units", expected.getInt("units") + units(box));
        expected.putInt("original", expected.getInt("original") + count);
    }

    private static void verify(ServerPlayer owner) {
        int left = 0;
        for (int i = 0; i <= DRAIN; i++) {
            require((i == CART ? cart.getLootTable() : old[i].getLootTable()) == null, "table restored " + i);
            if (i == CART) cart.unpackChestVehicleLootTable(null);
            else old[i].unpackLootTable(null);
            var box = container(i);
            require(contents(owner, box).equals(expected.getCompound("box" + i))
                    && box.isEmpty() == (i == DRAIN), "slot or components changed " + i);
            left += units(box);
        }
        checkPending(SEALED);
        var inventory = owner.getInventory();
        require(expected.getCompound("inventory").equals(contents(owner, inventory))
                && inventory.countItem(Afterfall.BANDAGE.get()) == 8 && left == expected.getInt("units")
                && left + units(inventory) == expected.getInt("original"), "missing or extra supplies");
        LogUtils.getLogger().info("AF_CACHE VERIFIED stage={} original={} retained={} carried={}",
                stage, expected.getInt("original"), left, units(inventory));
    }
}
