package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.api.ThirstApi;
import com.thirstwastaken2.data.ThirstData;
import com.thirstwastaken2.data.ThirstManager;
import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** One hosted client, two integrated server lifetimes. Only server-side fixture setup and observation. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class RejoinCheck {
    private enum Phase { TITLE, CREATE, FIRST, LEAVE, CLOSED, OPEN, SECOND, EXPIRY, RENEWED, DONE, FINISH }
    private static final String WORLD = "water-" + UUID.randomUUID();
    private static final String KEY = "AfterfallWaterCheck";
    private static final UUID STAMP = UUID.randomUUID();
    private static final long START = System.nanoTime();
    private static volatile Phase phase = Phase.TITLE;
    private static volatile UUID owner;
    private static volatile Saved saved;
    private static volatile Phase observed;
    private static int layers;
    private static MinecraftServer firstServer;
    private static int expiryTick;

    private static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalStateException("AF_REJOIN ERROR " + phase + " " + reason);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (System.nanoTime() - START > 300_000_000_000L) {
            LogUtils.getLogger().error("AF_REJOIN ERROR timed out at {} observed={}", phase, observed);
            mc.stop();
            return;
        }
        if (mc.getOverlay() != null) return;
        if (phase == Phase.TITLE && mc.screen instanceof TitleScreen title) {
            require(mc.level == null && mc.getSingleplayerServer() == null, "unexpected session");
            phase = Phase.CREATE;
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            rules.getRule(GameRules.RULE_NATURAL_REGENERATION).set(false, null);
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                    rules, WorldDataConfiguration.DEFAULT);
            LogUtils.getLogger().info("AF_REJOIN CREATE flat normal survival");
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(7211L, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
        } else if (phase == Phase.LEAVE || phase == Phase.DONE) {
            boolean finished = phase == Phase.DONE;
            phase = finished ? Phase.FINISH : Phase.CLOSED;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            if (finished) {
                LogUtils.getLogger().info("AF_REJOIN PASS sessions=2 hud=before,after,renewed");
                mc.stop();
            } else {
                mc.setScreen(new TitleScreen());
            }
        } else if (phase == Phase.CLOSED && mc.screen instanceof TitleScreen && mc.getSingleplayerServer() == null) {
            verifyFiles(mc);
            phase = Phase.OPEN;
            mc.createWorldOpenFlows().openWorld(WORLD, () -> require(false, "reopen cancelled"));
        }
    }

    private static void verifyFiles(Minecraft mc) {
        var dir = mc.gameDirectory.toPath().resolve("saves").resolve(WORLD);
        require(saved != null && Files.isRegularFile(dir.resolve("level.dat")), "missing world or logout snapshot");
        try {
            var tag = NbtIo.readCompressed(dir.resolve("playerdata").resolve(owner + ".dat"),
                    NbtAccounter.create(8_388_608L));
            require(owner.equals(tag.getUUID("UUID")) && tag.getInt("foodLevel") == saved.food()
                    && tag.getFloat("Health") == saved.health(), "unexpected disk identity or vitals");
        } catch (IOException ex) {
            throw new IllegalStateException("AF_REJOIN ERROR cannot read saved player", ex);
        }
        LogUtils.getLogger().info("AF_REJOIN DISK level=true player=true identity=true");
    }

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Pre event) {
        layers = 0;
    }

    @SubscribeEvent
    public static void hud(RenderGuiLayerEvent.Post event) {
        var p = Minecraft.getInstance().player;
        if (p == null || !event.getName().toString().equals("thirstwastaken2:thirst_bar")) return;
        require(++layers == 1, "duplicate provider HUD layer");
        Phase now = phase;
        if (now != Phase.FIRST && now != Phase.SECOND && now != Phase.RENEWED) return;
        var inv = p.getInventory();
        boolean renewed = now == Phase.RENEWED;
        if (owner.equals(p.getUUID()) && ThirstApi.thirst(p) == 14 && ThirstApi.quenched(p) == 2
                && inv.countItem(Items.GLASS_BOTTLE) == 1
                && inv.countItem(Afterfall.BANDAGE.get()) == (renewed ? 1 : 2)
                && inv.countItem(Afterfall.SUPPRESSANT.get()) == (renewed ? 0 : 1)) observed = now;
    }

    private record Saved(ThirstData water, int food, float health, int wound, int left, int dose) {}

    private static Saved read(ServerPlayer p, boolean renewed) {
        var inv = p.getInventory();
        require(owner.equals(p.getUUID()) && p.getPersistentData().hasUUID(KEY)
                && STAMP.equals(p.getPersistentData().getUUID(KEY)), "missing player marker");
        require(inv.countItem(Items.GLASS_BOTTLE) == 1 && inv.countItem(Afterfall.BANDAGE.get()) == (renewed ? 1 : 2)
                && inv.countItem(Afterfall.SUPPRESSANT.get()) == (renewed ? 0 : 1)
                && inv.getItem(12).is(Afterfall.BANDAGE.get())
                && (renewed ? p.getOffhandItem().isEmpty() : p.getOffhandItem().is(Afterfall.SUPPRESSANT.get())),
                "inventory changed");
        var data = ThirstManager.get(p);
        require(data.enabled() && data.thirst() == 14 && data.quenched() == 2
                && Hydration.read(p).orElse(-1) == 14 && p.getFoodData().getFoodLevel() == 13, "water or food changed");
        return new Saved(data, p.getFoodData().getFoodLevel(), p.getHealth(), Wounds.remaining(p),
                Infection.remaining(p), Infection.reserve(p));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || phase != Phase.CLOSED) return;
        require(saved == null, "duplicate logout");
        var state = read(p, false);
        require(state.left() == 3600 && state.dose() > 0 && state.dose() <= 1798
                && state.wound() == state.dose() - 1740 && state.wound() > 0, "wrong pre-save clocks");
        LogUtils.getLogger().info("AF_REJOIN SAVED {}", state);
        saved = state;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        var server = p.serverLevel().getServer();
        require(!server.isDedicatedServer() && p.serverLevel().getSeed() == 7211L
                && p.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && Infection.enabled() && ThirstApi.API_VERSION == 2, "unexpected world or switches");
        if (phase == Phase.CREATE) {
            require(owner == null && !p.getPersistentData().contains(KEY), "not a fresh survivor");
            owner = p.getUUID();
            firstServer = server;
        } else {
            require(phase == Phase.OPEN && firstServer != server && saved != null, "unexpected login");
            var state = read(p, false);
            LogUtils.getLogger().info("AF_REJOIN REJOIN {}", state);
            require(saved.equals(state), "logout and rejoin differ");
            firstServer = null;
            phase = Phase.SECOND;
        }
    }

    private static void prepare(ServerPlayer p) {
        var level = p.serverLevel();
        require(p.getInventory().isEmpty(), "expected empty starting inventory");
        p.getPersistentData().putUUID(KEY, STAMP);
        p.getFoodData().setFoodLevel(13);
        Wounds.injure(p, level.damageSources().mobAttack(EntityType.HUSK.create(level)), 4);
        require(Infection.expose(p, Exposure.BITE, EquipmentSlot.HEAD, 99), "exposure failed");
        p.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Afterfall.SUPPRESSANT.get(), 2));
        p.getOffhandItem().use(level, p, InteractionHand.OFF_HAND);
        p.getInventory().setItem(12, new ItemStack(Afterfall.BANDAGE.get(), 2));
        ThirstManager.set(p, new ThirstData(8, 0, 0.5F, true));
        var water = ThirstApi.waterBottle(2);
        require(ThirstApi.purity(water) == 2 && !ThirstApi.isSalt(water), "wrong quality");
        p.setItemInHand(InteractionHand.MAIN_HAND, water);
        p.setItemInHand(InteractionHand.MAIN_HAND, water.finishUsingItem(level, p));
        require(read(p, false).dose() == 1800 && Wounds.remaining(p) == 60, "invalid starting state");
        phase = Phase.FIRST;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(ServerTickEvent.Post event) {
        var players = event.getServer().getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        require(players.size() == 1, "unexpected extra player");
        var p = players.getFirst();
        if (phase == Phase.CREATE && owner != null && p.tickCount >= 20) {
            prepare(p);
        } else if (phase == Phase.FIRST && observed == phase && Infection.reserve(p) <= 1798) {
            LogUtils.getLogger().info("AF_REJOIN READY water=14 reserve=2 layer=1");
            phase = Phase.LEAVE;
        } else if (phase == Phase.SECOND && observed == phase && Infection.reserve(p) <= saved.dose() - 2) {
            var state = read(p, false);
            require(state.left() == saved.left() && state.dose() > 2 && state.wound() > 0
                    && saved.dose() - state.dose() == saved.wound() - state.wound(), "clock drift");
            p.getOffhandItem().use(p.level(), p, InteractionHand.OFF_HAND);
            require(state.equals(read(p, false)), "repeat treatment spent a dose");
            var bandage = p.getInventory().getItem(12);
            p.getInventory().setItem(12, bandage.finishUsingItem(p.level(), p));
            require(Wounds.remaining(p) == 0 && Infection.reserve(p) == state.dose(), "bandage changed infection");
            LogUtils.getLogger().info("AF_REJOIN SYNC water=14 reserve=2 layer=1 repeated=0 wound=0");
            // Shorten only the medical timer after verifying the reloaded state. Let normal ticks finish it.
            for (int i = 2; i < state.dose(); i++) Infection.second(p);
            require(Infection.reserve(p) == 2, "wrong remaining dose");
            phase = Phase.EXPIRY;
        } else if (phase == Phase.EXPIRY) {
            if (Infection.reserve(p) > 0) return;
            if (expiryTick == 0) {
                require(Infection.remaining(p) == saved.left(), "expiry advanced infection");
                expiryTick = p.tickCount;
            } else if (Infection.remaining(p) < saved.left()) {
                require(p.tickCount == expiryTick + 20 && Infection.remaining(p) == saved.left() - 1, "wrong resume");
                p.getOffhandItem().use(p.level(), p, InteractionHand.OFF_HAND);
                var state = read(p, true);
                require(state.dose() == 1800 && state.wound() == 0, "failed renewal");
                LogUtils.getLogger().info("AF_REJOIN RENEW left={} dose={} bottles=1 bandages=1 doses=0",
                        state.left(), state.dose());
                phase = Phase.RENEWED;
            }
        } else if (phase == Phase.RENEWED && observed == phase) {
            read(p, true);
            phase = Phase.DONE;
        }
    }
}
