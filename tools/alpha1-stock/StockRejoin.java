package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import static dev.afterfall.DistrictService.*;

/** Three integrated server lifetimes, one set of providers and deliveries. No input or player route. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class StockRejoin {
    private enum Phase { TITLE, RUN, LEAVE, CLOSED, DONE }
    private static final long SEED = 7211L;
    private static final long START = System.nanoTime();
    private static final String WORLD = "stock-" + UUID.randomUUID();
    private static final String KEY = "AfterfallStockCheck";
    private static final UUID STAMP = UUID.randomUUID();
    private static final Set<UUID> arrivals = new HashSet<>();
    private static volatile Phase phase = Phase.TITLE;
    private static int session, diskVillagers;
    private static UUID owner, cleric, relief;
    private static BlockPos bell;
    private static District home, neighbor;
    private static ServerLevel previous;

    private StockRejoin() {}

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_STOCK ERROR " + session + " " + phase + " " + reason);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        require(System.nanoTime() - START < 480_000_000_000L, "timeout");
        if (mc.getOverlay() != null) return;
        if (phase == Phase.TITLE && mc.screen instanceof TitleScreen title) {
            require(mc.level == null && mc.getSingleplayerServer() == null, "unexpected session");
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            rules.getRule(GameRules.RULE_NATURAL_REGENERATION).set(false, null);
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                    rules, WorldDataConfiguration.DEFAULT);
            session = 1;
            phase = Phase.RUN;
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(SEED, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
        } else if (phase == Phase.LEAVE && mc.player != null && mc.screen == null) {
            phase = Phase.CLOSED;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            mc.setScreen(new TitleScreen());
        } else if (phase == Phase.CLOSED && mc.screen instanceof TitleScreen && mc.getSingleplayerServer() == null) {
            checkFiles(mc);
            if (session == 3) {
                require(diskVillagers == 4, "missing original staff");
                phase = Phase.DONE;
                LogUtils.getLogger().info("AF_STOCK PASS sessions=3 checks=3 diskVillagers={}", diskVillagers);
                mc.stop();
                return;
            }
            arrivals.clear();
            session++;
            phase = Phase.RUN;
            mc.createWorldOpenFlows().openWorld(WORLD, () -> require(false, "reopen cancelled"));
        }
    }

    @SubscribeEvent
    public static void join(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel) || !(event.getEntity() instanceof Villager v)) return;
        require(phase == Phase.RUN && arrivals.add(v.getUUID()) && event.loadedFromDisk() == (session > 1),
                "duplicate or unexpected provider");
        if (session > 1) {
            require(v.getUUID().equals(cleric) || v.getUUID().equals(relief), "new provider on reopen");
            diskVillagers++;
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (phase != Phase.RUN) return;
        var server = event.getServer();
        var players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        require(!server.isDedicatedServer() && players.size() == 1, "expected one integrated owner");
        var p = players.getFirst();
        if (p.tickCount < 40 || (session > 1 && arrivals.size() < 2)) return;
        var level = p.serverLevel();
        require(level == server.overworld() && level != previous && level.getSeed() == SEED
                && p.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && AfterfallConfig.ALPHA1_OUTBREAK.get() && !Responder.enabled(), "wrong world or flags");
        previous = level;
        var data = RegionalOutbreak.get(level);
        require(data.readable() && data.day() == 1, "unexpected calendar or record");
        if (session == 1) issue(p, data);
        verify(p, data, session == 3);
        if (session == 2) {
            LogUtils.getLogger().info("AF_STOCK RESTORED kits=3 hospital=1 military=1 staff=2");
            // A local collapse on Day 1 leaves the adjacent district open. No changes to world time.
            closeDuringCare(p, data);
            require(data.useAid(SEED, neighbor), "unrelated district lost service");
            verify(p, data, true);
        }
        if (session >= 2) {
            require(EmergencyCare.treat(p, data, SEED, home).equals("closed"), "closed treatment");
            for (var service : DistrictService.values()) {
                require(EmergencyDispatch.request(p, level, bell, data, service).equals("empty"),
                        "closed request " + service);
                require(!data.dispatch(SEED, home, service, () -> {
                    throw new AssertionError("closed callback " + service);
                }), "charged closed service");
            }
            require(!data.useAid(SEED, home), "spent closed kit");
            verify(p, data, true);
            LogUtils.getLogger().info("AF_STOCK {} blocked=care,police,hospital,military staff=2 neighborKits=2",
                    session == 2 ? "CLOSED" : "DENIED");
        }
        phase = Phase.LEAVE;
    }

    // Use the real synchronous heal callback, without replacing the game's event handler.
    private static void closeDuringCare(ServerPlayer p, RegionalOutbreak data) {
        int[] attempts = {0};
        Consumer<LivingHealEvent> during = event -> {
            if (event.getEntity() != p) return;
            require(event.getAmount() == 4 && p.getHealth() == 14 && ++attempts[0] <= 2, "unexpected heal");
            if (attempts[0] == 1) {
                event.setCanceled(true);
                return;
            }
            require(!data.useAid(SEED, home), "second debit inside one district's treatment");
            for (int n = 0; n < District.MAX_LOSSES; n++) data.recordLoss(home);
            require(data.report(SEED, home).stage() == District.Stage.OFFLINE, "still accepting new patients");
        };
        NeoForge.EVENT_BUS.addListener(LivingHealEvent.class, during);
        try {
            require(EmergencyCare.treat(p, data, SEED, home).equals("failed") && attempts[0] == 1
                    && p.getHealth() == 14 && data.report(SEED, home).aid() == 3, "charged cancelled heal");
            require(EmergencyCare.treat(p, data, SEED, home).equals("treated") && attempts[0] == 2
                    && p.getHealth() == 18, "interrupted approved treatment");
        } finally {
            NeoForge.EVENT_BUS.unregister(during);
        }
        LogUtils.getLogger().info("AF_STOCK HEAL vetoSpent=0 nestedDebit=0 closedInside=true health=18");
    }

    private static UUID place(ServerLevel level, BlockPos at, VillagerProfession profession) {
        var staff = EntityType.VILLAGER.create(level);
        require(staff != null, "provider creation failed");
        staff.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0, 0);
        staff.setNoAi(true);
        staff.setPersistenceRequired();
        staff.setVillagerData(staff.getVillagerData().setProfession(profession));
        require(level.addFreshEntity(staff), "provider admission");
        return staff.getUUID();
    }

    private static void issue(ServerPlayer p, RegionalOutbreak data) {
        var level = p.serverLevel();
        require(owner == null && p.getInventory().isEmpty() && arrivals.isEmpty(), "expected fresh profile");
        owner = p.getUUID();
        p.getPersistentData().putUUID(KEY, STAMP);
        // Keep both fallback providers and the stationary survivor in the bell's district at a border.
        int dx = Math.floorMod(p.getBlockX(), District.SIZE) < District.SIZE / 2 ? 2 : -2;
        int dz = Math.floorMod(p.getBlockZ(), District.SIZE) < District.SIZE / 2 ? 2 : -2;
        bell = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.blockPosition().offset(dx, 0, dz));
        home = District.at(bell.getX(), bell.getZ());
        neighbor = new District(home.x() + 1, home.z());
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        cleric = place(level, bell.north(), VillagerProfession.CLERIC);
        relief = place(level, bell.south(), VillagerProfession.NONE);
        p.setHealth(10);
        require(data.report(SEED, home).aid() == 4 && data.useAid(SEED, neighbor)
                && EmergencyCare.treat(p, data, SEED, home).equals("treated")
                && EmergencyDispatch.request(p, level, bell, data, HOSPITAL).equals("hospital")
                && EmergencyDispatch.request(p, level, bell, data, MILITARY).equals("military"), "initial supplies");
        LogUtils.getLogger().info("AF_STOCK ISSUED health=10->14 bandage=1 ration=1");
    }

    private static void verify(ServerPlayer p, RegionalOutbreak data, boolean closed) {
        var level = p.serverLevel();
        var inv = p.getInventory();
        require(owner.equals(p.getUUID()) && p.getPersistentData().hasUUID(KEY)
                && STAMP.equals(p.getPersistentData().getUUID(KEY))
                && p.getHealth() == (closed ? 18 : 14) && inv.countItem(Afterfall.BANDAGE.get()) == 1
                && inv.countItem(Items.COOKED_BEEF) == 1, "lost, duplicated or restored supplies");
        require(level.getBlockState(bell).is(Blocks.BELL) && arrivals.equals(Set.of(cleric, relief))
                && level.getEntity(cleric) instanceof Villager medic && level.getEntity(relief) instanceof Villager worker
                && LocalResponders.staff(level, bell, true) == medic && LocalResponders.staff(level, bell, false) == worker,
                "staff or site unavailable independently of stock");
        require(data.report(SEED, home).equals(closed ? new District.Report(District.Stage.OFFLINE, 0)
                : new District.Report(District.Stage.OPEN, 3)) && data.remaining(SEED, home, POLICE) == (closed ? 0 : 2)
                && data.remaining(SEED, home, HOSPITAL) == (closed ? 0 : 1)
                && data.remaining(SEED, home, MILITARY) == (closed ? 0 : 1), "incorrect local balance");
        require(data.report(SEED, neighbor).equals(new District.Report(District.Stage.OPEN, closed ? 2 : 3)),
                "closure crossed the border");
        for (var service : DistrictService.values()) {
            require(data.remaining(SEED, neighbor, service) == 2, "neighbor call changed");
        }
    }

    // Read the closed files directly. A stage cap of zero could mask lost or overwritten counters.
    private static void checkFiles(Minecraft mc) {
        var dir = mc.gameDirectory.toPath().resolve("saves").resolve(WORLD);
        require(Files.isRegularFile(dir.resolve("level.dat")), "missing save");
        try {
            var player = NbtIo.readCompressed(dir.resolve("playerdata").resolve(owner + ".dat"),
                    NbtAccounter.create(8_388_608L));
            require(owner.equals(player.getUUID("UUID")) && player.getFloat("Health") == (session == 1 ? 14 : 18),
                    "disk owner or health");
            var root = NbtIo.readCompressed(dir.resolve("data/afterfall_outbreak.dat"),
                    NbtAccounter.create(8_388_608L)).getCompound("data");
            var entries = root.getList("Districts", Tag.TAG_COMPOUND);
            require(root.getInt("Version") == 1 && root.getLong("Day") == 1 && entries.size() == 2, "disk ledger");
            var seen = new HashSet<District>();
            for (int i = 0; i < entries.size(); i++) {
                CompoundTag row = entries.getCompound(i);
                var district = new District(row.getInt("X"), row.getInt("Z"));
                require(seen.add(district) && row.contains("X", Tag.TAG_INT) && row.contains("Z", Tag.TAG_INT)
                        && row.contains("Losses", Tag.TAG_INT) && row.contains("Used", Tag.TAG_INT), "disk row");
                if (district.equals(home)) {
                    var calls = row.getCompound("DispatchV1");
                    require(calls.contains("hospital", Tag.TAG_INT) && calls.contains("military", Tag.TAG_INT)
                            && row.getInt("Used") == (session == 1 ? 1 : 2) && row.getInt("Losses") == (session == 1 ? 0 : 8)
                            && calls.size() == 3 && calls.contains("police", Tag.TAG_INT) && calls.getInt("police") == 0
                            && calls.getInt("hospital") == 1 && calls.getInt("military") == 1, "lost local debit");
                } else {
                    require(district.equals(neighbor) && row.getInt("Used") == (session == 1 ? 1 : 2)
                            && row.getInt("Losses") == 0 && !row.contains("DispatchV1"), "neighbor debit");
                }
            }
            LogUtils.getLogger().info("AF_STOCK DISK session={} used={} police=0 hospital=1 military=1 losses={}",
                    session, session == 1 ? 1 : 2, session == 1 ? 0 : 8);
        } catch (IOException error) {
            throw new IllegalStateException("AF_STOCK ERROR incomplete save", error);
        }
    }
}
