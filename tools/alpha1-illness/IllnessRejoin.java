package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.api.ThirstApi;
import com.thirstwastaken2.data.HealthRegen;
import com.thirstwastaken2.data.ThirstData;
import com.thirstwastaken2.data.ThirstManager;
import com.thirstwastaken2.effect.ThirstEffects;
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
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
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

/** One hosted client, three integrated server lifetimes. Only server-side fixture setup and observation. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class IllnessRejoin {
    private enum Phase { TITLE, CREATE, DRINK, LEAVE, CLOSED, OPEN, RECOVER, DONE }
    private static final String WORLD = "illness-" + UUID.randomUUID();
    private static final String KEY = "AfterfallIllnessCheck";
    private static final UUID STAMP = UUID.randomUUID();
    private static final long START = System.nanoTime();
    private static volatile Phase phase = Phase.TITLE;
    private static volatile UUID owner;
    private static volatile Saved saved;
    private static volatile int observed = -1;
    private static int layers;
    private static MinecraftServer previous;
    private static volatile int grade;
    private static int loginTick, clearedAt, lastUpset, lastPoison;
    private static float lastHealth;
    private static final InteractionHand MAIN = InteractionHand.MAIN_HAND;
    private static final InteractionHand OFF = InteractionHand.OFF_HAND;

    private IllnessRejoin() {}

    private static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalStateException("AF_ILL ERROR " + phase + " " + reason);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (System.nanoTime() - START > 420_000_000_000L) {
            LogUtils.getLogger().error("AF_ILL ERROR timed out at {} observed={}", phase, observed);
            mc.stop();
            return;
        }
        if (mc.getOverlay() != null) return;
        if (phase == Phase.TITLE && mc.screen instanceof TitleScreen title) {
            require(mc.level == null && mc.getSingleplayerServer() == null, "unexpected session");
            phase = Phase.CREATE;
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            rules.getRule(GameRules.RULE_NATURAL_REGENERATION).set(true, null);
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                    rules, WorldDataConfiguration.DEFAULT);
            LogUtils.getLogger().info("AF_ILL CREATE flat normal survival");
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(7211L, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
        } else if (phase == Phase.LEAVE && mc.player != null && mc.screen == null) {
            phase = Phase.CLOSED;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            mc.setScreen(new TitleScreen());
        } else if (phase == Phase.CLOSED && mc.screen instanceof TitleScreen && mc.getSingleplayerServer() == null) {
            verifyFiles(mc);
            if (grade == 2) {
                phase = Phase.DONE;
                LogUtils.getLogger().info("AF_ILL PASS sessions=3 grades=0,1 bottles=2 dosesSpent=1");
                mc.stop();
                return;
            }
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
            throw new IllegalStateException("AF_ILL ERROR cannot read saved player", ex);
        }
        LogUtils.getLogger().info("AF_ILL DISK grade={} identity=true", grade);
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
        var now = phase;
        int current = grade;
        if ((now == Phase.DRINK || now == Phase.RECOVER) && current < 2 && owner.equals(p.getUUID())
                && ThirstApi.thirst(p) == 14 && ThirstApi.quenched(p) == current
                && p.getInventory().countItem(Items.GLASS_BOTTLE) == current + 1
                && p.hasEffect(ThirstEffects.UPSET_STOMACH) && p.hasEffect(MobEffects.POISON)) {
            observed = 2 * current + (now == Phase.DRINK ? 0 : 1);
        }
    }

    private record Saved(ThirstData water, int food, float health, int upset, int poison, int infection,
                         int pause, int bottles, int doses) {}

    private static Saved read(ServerPlayer p) {
        require(owner.equals(p.getUUID()) && p.getPersistentData().hasUUID(KEY)
                && STAMP.equals(p.getPersistentData().getUUID(KEY)) && p.isAlive(), "wrong patient");
        var upset = p.getEffect(ThirstEffects.UPSET_STOMACH);
        var poison = p.getEffect(MobEffects.POISON);
        require((upset == null || upset.getAmplifier() == 1 - grade)
                && (poison == null || poison.getAmplifier() == 0), "wrong illness strength");
        var data = ThirstManager.get(p);
        require(data.enabled() && Hydration.read(p).orElse(-1) == data.thirst(), "hydration report mismatch");
        return new Saved(data, p.getFoodData().getFoodLevel(), p.getHealth(), upset == null ? 0 : upset.getDuration(),
                poison == null ? 0 : poison.getDuration(), Infection.remaining(p), Infection.reserve(p),
                p.getInventory().countItem(Items.GLASS_BOTTLE), p.getInventory().countItem(Afterfall.SUPPRESSANT.get()));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || phase != Phase.CLOSED) return;
        require(saved == null, "duplicate logout");
        var state = read(p);
        require(state.infection() > 0 && state.bottles() == Math.min(2, grade + 1)
                && state.doses() == (grade == 0 ? 2 : 1), "supplies or infection at exit");
        if (grade < 2) {
            require(state.poison() > 0 && state.upset() > state.poison() && HealthRegen.blocksFoodHeal(p)
                    && (grade == 0 ? state.pause() == 0 : state.pause() > 0), "invalid illness at exit");
        } else {
            require(state.poison() == 0 && state.upset() == 0 && state.pause() > 0, "final state");
        }
        LogUtils.getLogger().info("AF_ILL SAVE stage={} {}", grade, state);
        saved = state;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        var server = p.serverLevel().getServer();
        require(!server.isDedicatedServer() && p.serverLevel().getSeed() == 7211L
                && p.gameMode.getGameModeForPlayer() == GameType.SURVIVAL && p.level().getDifficulty() == Difficulty.NORMAL
                && p.level().getGameRules().getBoolean(GameRules.RULE_NATURAL_REGENERATION)
                && Infection.enabled() && ThirstApi.API_VERSION == 2, "unexpected world or switches");
        if (phase == Phase.CREATE) {
            require(owner == null && !p.getPersistentData().contains(KEY), "not a fresh survivor");
            owner = p.getUUID();
        } else {
            require(phase == Phase.OPEN && previous != server && saved != null, "unexpected login");
            var state = read(p);
            LogUtils.getLogger().info("AF_ILL RESTORED grade={} {}", grade, state);
            require(saved.equals(state) && HealthRegen.blocksFoodHeal(p), "changed on reopen");
            lastHealth = state.health();
            lastUpset = state.upset();
            lastPoison = state.poison();
            loginTick = p.tickCount;
            clearedAt = -1;
            phase = Phase.RECOVER;
        }
        previous = server;
    }

    private static void drink(ServerPlayer p) {
        var level = p.serverLevel();
        if (grade == 0) {
            require(p.getInventory().isEmpty(), "unexpected starting items");
            p.getPersistentData().putUUID(KEY, STAMP);
            require(Infection.expose(p, Exposure.BITE, EquipmentSlot.HEAD, 99), "missing infection");
            p.setItemInHand(OFF, new ItemStack(Afterfall.SUPPRESSANT.get(), 2));
        } else {
            require(p.getMainHandItem().is(Items.GLASS_BOTTLE) && p.getInventory().getItem(12).isEmpty(),
                    "missing first glass");
            p.getInventory().setItem(12, p.getMainHandItem().copyAndClear());
            p.getOffhandItem().use(level, p, OFF);
        }
        // Same starting vitals for each challenge. Only the second has active suppression.
        p.setHealth(p.getMaxHealth());
        p.getFoodData().setFoodLevel(20);
        ThirstManager.set(p, new ThirstData(8, 0, 0.5F, true));
        var start = read(p);
        require(start.poison() == 0 && start.upset() == 0 && start.pause() == grade * 1800
                && start.doses() == 2 - grade && start.bottles() == grade, "unexpected pre-drink state");
        var water = ThirstApi.waterBottle(grade);
        require(ThirstApi.purity(water) == grade && !ThirstApi.isSalt(water), "wrong quality");
        p.setItemInHand(MAIN, water);
        // Only control the single illness roll. Do not write, shorten or remove either effect.
        var probe = RandomSource.create(0L);
        long seed = 0;
        for (; seed < 65536; seed++) {
            probe.setSeed(seed);
            if (probe.nextFloat() < 0.01F) break;
        }
        require(seed < 65536, "no illness seed");
        p.getRandom().setSeed(seed);
        p.setItemInHand(MAIN, water.finishUsingItem(level, p));
        var state = read(p);
        require(state.upset() == 900 - 300 * grade && state.poison() == 400 - 100 * grade
                && state.water().equals(new ThirstData(14, grade, 0.5F, true)) && state.bottles() == grade + 1
                && state.infection() == start.infection() && state.pause() == start.pause()
                && HealthRegen.blocksFoodHeal(p), "illness was not applied correctly " + state);
        LogUtils.getLogger().info("AF_ILL DRINK grade={} {}", grade, state);
        saved = null;
        phase = Phase.DRINK;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(ServerTickEvent.Post event) {
        var players = event.getServer().getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        require(players.size() == 1, "expected a single owner");
        var p = players.getFirst();
        if (phase == Phase.CREATE && owner != null && p.tickCount >= 20) {
            drink(p);
        } else if (phase == Phase.DRINK && observed == 2 * grade
                && read(p).poison() <= 360 - 100 * grade) {
            phase = Phase.LEAVE;
        } else if (phase == Phase.RECOVER) {
            observe(p);
        }
    }

    private static void observe(ServerPlayer p) {
        var upset = p.getEffect(ThirstEffects.UPSET_STOMACH);
        var poison = p.getEffect(MobEffects.POISON);
        int u = upset == null ? 0 : upset.getDuration();
        int v = poison == null ? 0 : poison.getDuration();
        require(p.isAlive() && u <= lastUpset && lastUpset - u <= 1
                && v <= lastPoison && lastPoison - v <= 1, "effect jumped or reset");
        require(HealthRegen.blocksFoodHeal(p) == (u > 0), "incorrect healing gate");
        if (u > 0) require(p.getHealth() <= lastHealth, "healed while sick");
        if (v == 0 && lastPoison > 0) {
            require(u == (grade == 0 ? 500 : 300) && observed == 2 * grade + 1,
                    "poison endpoint or client rejoin state missing, upset=" + u + " HUD stage=" + observed);
            LogUtils.getLogger().info("AF_ILL POISON_END grade={} upset={} health={} layer=1", grade, u, p.getHealth());
        }
        if (u == 0 && lastUpset > 0) {
            require(v == 0 && p.getHealth() < saved.health() && p.getFoodData().getFoodLevel() >= 18,
                    "no damage or insufficient food for recovery");
            clearedAt = p.tickCount;
            LogUtils.getLogger().info("AF_ILL CLEAR grade={} health={} blocked=false", grade, p.getHealth());
        }
        if (u == 0) {
            require(clearedAt >= 0 && p.tickCount - clearedAt <= 120, "food healing did not resume");
            if (p.getHealth() > lastHealth) {
                var state = read(p);
                int elapsed = p.tickCount - loginTick;
                int seconds = grade == 0 ? saved.infection() - state.infection() : saved.pause() - state.pause();
                LogUtils.getLogger().info("Recovery sample at age {} start={} current={}", elapsed, saved, state);
                require(elapsed >= saved.upset() && Math.abs(seconds * 20 - elapsed) < 20
                        && (grade == 0 ? state.pause() == 0 : state.infection() == saved.infection())
                        && state.bottles() == saved.bottles() && state.doses() == saved.doses(), "clock or stock drift");
                LogUtils.getLogger().info("AF_ILL HEAL grade={} ticks={} seconds={} delay={} health={} water={}",
                        grade, elapsed, seconds, p.tickCount - clearedAt, state.health(), state.water());
                grade++;
                saved = null;
                if (grade == 1) drink(p);
                else phase = Phase.LEAVE;
                return;
            }
        }
        lastHealth = p.getHealth();
        lastUpset = u;
        lastPoison = v;
    }
}
