package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.api.item.gun.FireMode;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.lwjgl.glfw.GLFW;

/**
 * Why a standing player did not aim: Minecraft's use key, TaCZ's own key, the moment, or the window. One TaCZ gun, one new
 * single-player world, only for a hosted runner.
 *
 * <p>Every way to aim is tried alone, each time with a freshly drawn gun. The check only reads whether client and server aim and
 * never sets it. It sets {@link KeyMapping}s inside this client and calls TaCZ's public client methods. No input reaches or comes
 * from the operating system, no input event is made up, and the window is not told that it has the focus.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class AdsCheck {
    private static final String WORLD = "ads-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final int LOADED = 10, HELD = 0, EMPTY = 8;
    /** Ticks: calm between two ways, ready before one, aiming to count as steady, letting go, after the shot. */
    private static final int CALM = 20, READY = 10, STEADY = 10, LETGO = 40, SETTLE = 30;
    /** Ticks for one step and for the whole check. */
    private static final int PATIENCE = 400, CLIENT = 20 * 60 * 8;

    private enum Stage { TITLE, RUNNING, CLOSING, CLOSED }

    private enum Step { JOINING, HOLSTER, DRAWING, HOLDING, LETTING_GO }

    private enum Way {
        /** Only Minecraft's use mapping. */
        USE(60),
        /** Only TaCZ's own mapping. */
        MAPPING(60),
        /** Every mapping on the button of TaCZ's own one, set and clicked as MouseHandler does it. */
        BUTTON(60),
        /** TaCZ's client method, once, with a gun that is ready. */
        METHOD(60),
        /** The same as soon as the client holds the gun, while it is still being drawn. */
        EARLY(120),
        /** As METHOD, and one shot while aiming. */
        SHOT(140);

        private final int hold;

        Way(int hold) { this.hold = hold; }
    }

    /** The server's player after its tick. */
    private record There(int slot, ItemStack stack, boolean aiming, float progress, long draw, long shoot, boolean busy, float sprintTime,
                         boolean sprinting, int draws, Vec3 place) {}

    /** What one way did. */
    private static final class Probe {
        private final Way way;
        private final long drawLeft;
        private final Vec3 place;
        private final StringBuilder trace = new StringBuilder();
        private final TreeSet<String> screens = new TreeSet<>();
        private KeyMapping mapping;
        private boolean atOnce, aimed, released;
        private int ticks, firstClient = -1, firstServer = -1, lostClient, lostServer, both, heldAtStart;
        private int inactive, ungrabbed, unfocused, copyOff;
        private boolean clientBefore, serverBefore;
        private float progress, clientProgress = -1;

        private Probe(Way way, long drawLeft, Vec3 place) {
            this.way = way;
            this.drawLeft = drawLeft;
            this.place = place;
        }

        private boolean good() { return aimed && released; }

        private boolean window() { return inactive + ungrabbed > 0; }
    }

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile There there;
    private static volatile boolean equipped, stopped, aimedAtFire;
    /** Pulls, fires and posts, first on the server, then on the client. */
    private static final AtomicIntegerArray events = new AtomicIntegerArray(6);
    private static final AtomicInteger bullets = new AtomicInteger();

    // Server thread
    private static long lastDraw;
    private static int draws;

    // Client thread
    private static Step step = Step.JOINING;
    private static int clientTicks, waited, calm, turn, firedAt;
    private static boolean asked, shotGood;
    private static String answer;
    private static KeyMapping aimKey;
    private static Method isAim, aimProgress;
    private static Probe probe;
    private static final Map<Way, Probe> done = new EnumMap<>(Way.class);
    private static final List<String> notes = new ArrayList<>(), faults = new ArrayList<>();

    private AdsCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (stage == Stage.CLOSED || stage == Stage.CLOSING) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        if (stage == Stage.RUNNING) {
            play(mc);
        } else if (mc.screen instanceof TitleScreen title) {
            present();
            keys(mc);
            create(mc, title);
        }
    }

    /** Before Minecraft and TaCZ read the keys. Asking right after setting one would prove nothing. */
    @SubscribeEvent
    public static void before(ClientTickEvent.Pre event) {
        if (step == Step.HOLDING && probe != null && probe.mapping != null && probe.mapping.isDown()) probe.heldAtStart++;
    }

    /** The answer of TaCZ's client is looked up by name, because no report in the checkout lists this interface. */
    private static void present() {
        var version = ModList.get().getModContainerById("tacz").orElseThrow().getModInfo().getVersion();
        log("tacz version={} neoforge version={}", version, ModList.get().getModContainerById("neoforge").orElseThrow().getModInfo().getVersion());
        var names = new TreeSet<String>();
        for (var method : IClientPlayerGunOperator.class.getMethods()) {
            names.add(method.getName() + Arrays.stream(method.getParameterTypes()).map(Class::getSimpleName).toList());
            if (method.getName().equals("isAim") && method.getParameterCount() == 0 && method.getReturnType() == boolean.class) isAim = method;
            if (method.getName().equals("getClientAimingProgress") && method.getReturnType() == float.class
                    && Arrays.equals(method.getParameterTypes(), new Class<?>[] {float.class})) aimProgress = method;
        }
        log("client methods {}", names);
        require(isAim != null, "TaCZ's client has no isAim(), see the line above for its real name");
    }

    /** Only reads the key settings. */
    private static void keys(Minecraft mc) {
        var aims = new ArrayList<KeyMapping>();
        for (var key : mc.options.keyMappings) {
            boolean ofTacz = (key.getName() + " " + key.getCategory()).toLowerCase(Locale.ROOT).contains("tacz");
            if (!ofTacz && key != mc.options.keyUse) continue;
            var shared = new ArrayList<String>();
            for (var other : mc.options.keyMappings)
                if (other != key && !key.isUnbound() && key.getKey().equals(other.getKey())) shared.add(other.getName());
            log("key {} category={} on {} type={} modifier={} context={} default={} shared with {}", key.getName(), key.getCategory(),
                    key.saveString(), key.getKey().getType(), key.getKeyModifier(), key.getKeyConflictContext(), key.isDefault(), shared);
            if (ofTacz && List.of(key.getName().toLowerCase(Locale.ROOT).split("[^a-z]+")).contains("aim")) aims.add(key);
        }
        if (aims.size() == 1 && !aims.getFirst().isUnbound()) aimKey = aims.getFirst();
        else notes.add("NO SINGLE AIM KEY " + aims.stream().map(KeyMapping::getName).toList());
        log("aim key {}", aimKey == null ? "not found" : aimKey.getName());
    }

    private static void create(Minecraft mc, TitleScreen title) {
        stage = Stage.RUNNING;
        var rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
        var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                rules, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(5L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                        .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
    }

    private static void play(Minecraft mc) {
        var player = mc.player;
        var now = there;
        if (player == null || mc.gameMode == null || now == null) return;
        require(player.isAlive(), "the player died");
        require(++waited < PATIENCE, "stuck, " + state(mc, player, now));
        if (player.isSprinting() || now.sprinting || now.sprintTime > 0) fault("the player sprinted");
        var operator = IClientPlayerGunOperator.fromLocalPlayer(player);
        switch (step) {
            case JOINING -> {
                if (!asked) {
                    asked = true;
                    mc.getSingleplayerServer().execute(() -> equip(mc.getSingleplayerServer().getPlayerList().getPlayers().getFirst()));
                }
                if (equipped && waited >= 3 * CALM && mc.screen == null) holster(mc);
            }
            case HOLSTER -> {
                boolean quiet = agreed(player, now, EMPTY) && !aims(operator) && !now.aiming;
                calm = quiet ? calm + 1 : 0;
                // Only to give the next way a clean start. The way before has already been judged.
                if (waited == 100 && aims(operator)) {
                    note("STILL AIMING WITHOUT THE GUN before " + Way.values()[turn]);
                    operator.aim(false);
                }
                if (calm < CALM) return;
                next(Step.DRAWING);
                select(mc, HELD);
            }
            case DRAWING -> {
                var way = Way.values()[turn];
                if (way == Way.EARLY) {
                    if (player.getMainHandItem().getItem() instanceof AbstractGunItem) press(mc, player, now, way);
                    return;
                }
                boolean ready = agreed(player, now, HELD) && now.draws > 0 && now.draw == 0 && !now.busy;
                calm = ready ? calm + 1 : 0;
                if (calm >= READY) press(mc, player, now, way);
            }
            case HOLDING -> hold(mc, player, now, operator);
            case LETTING_GO -> {
                boolean off = !aims(operator) && !now.aiming;
                calm = off ? calm + 1 : 0;
                probe.trace.append(letter(aims(operator), now.aiming));
                probe.released = calm >= 5;
                if (probe.released || waited >= LETGO) finish(mc);
            }
        }
    }

    private static void holster(Minecraft mc) {
        next(Step.HOLSTER);
        select(mc, EMPTY);
    }

    private static void press(Minecraft mc, LocalPlayer player, There now, Way way) {
        // After a new selection the server may not have drawn yet. Then its time left still belongs to the empty hand.
        long left = now.slot == HELD && now.draws > 0 ? now.draw : -1;
        probe = new Probe(way, left, player.position());
        var operator = IClientPlayerGunOperator.fromLocalPlayer(player);
        log("way {} begins, draw left={} ms, {}", way, left < 0 ? "not drawn yet" : left, state(mc, player, now));
        switch (way) {
            case USE -> {
                probe.mapping = mc.options.keyUse;
                probe.mapping.setDown(true);
            }
            case MAPPING -> {
                probe.mapping = aimKey;
                probe.mapping.setDown(true);
            }
            case BUTTON -> {
                probe.mapping = aimKey;
                KeyMapping.set(aimKey.getKey(), true);
                KeyMapping.click(aimKey.getKey());
            }
            case METHOD, EARLY, SHOT -> operator.aim(true);
        }
        probe.atOnce = aims(operator);
        next(Step.HOLDING);
    }

    private static void hold(Minecraft mc, LocalPlayer player, There now, IClientPlayerGunOperator operator) {
        var it = probe;
        boolean client = aims(operator), server = now.aiming;
        it.ticks++;
        it.trace.append(letter(client, server));
        if (client && it.firstClient < 0) it.firstClient = it.ticks;
        if (server && it.firstServer < 0) it.firstServer = it.ticks;
        if (it.clientBefore && !client) it.lostClient++;
        if (it.serverBefore && !server) it.lostServer++;
        it.clientBefore = client;
        it.serverBefore = server;
        it.both = client && server ? it.both + 1 : 0;
        it.progress = now.progress;
        it.clientProgress = progress(operator);
        // Minecraft calls its window active from the start, so the window system is asked as well.
        if (!mc.isWindowActive()) it.inactive++;
        if (!mc.mouseHandler.isMouseGrabbed()) it.ungrabbed++;
        if (GLFW.glfwGetWindowAttrib(mc.getWindow().getWindow(), GLFW.GLFW_FOCUSED) != GLFW.GLFW_TRUE) it.unfocused++;
        // The server's answer as TaCZ passed it on to this client.
        if (!IGunOperator.fromLivingEntity(player).getSynIsAiming()) it.copyOff++;
        if (mc.screen != null) it.screens.add(mc.screen.getClass().getName());
        // The shot may push the shooter.
        if (firedAt == 0 && player.position().distanceTo(it.place) > 0.01) fault("the player moved during " + it.way);
        boolean full = it.both >= STEADY && now.progress >= 0.99F;

        if (it.way == Way.SHOT) {
            if (firedAt == 0) {
                if (full && now.shoot == 0) {
                    for (int i = 0; i < events.length(); i++) events.set(i, 0);
                    if (bullets.get() != 0) fault("a round flew before the shot");
                    firedAt = it.ticks;
                    answer = String.valueOf(operator.shoot());
                } else if (it.ticks >= it.way.hold - SETTLE) {
                    answer = "never aimed long enough";
                    letGo(mc, operator);
                }
                return;
            }
            if (it.ticks < firedAt + SETTLE) return;
            it.aimed = full;
            shotGood = shot(player, now);
            letGo(mc, operator);
            return;
        }
        if (it.ticks < it.way.hold) {
            // Minecraft lets go of all keys when a screen opens. Without a new click, as with a held button.
            if (it.way == Way.BUTTON) KeyMapping.set(aimKey.getKey(), true);
            else if (it.mapping != null) it.mapping.setDown(true);
            return;
        }
        it.aimed = full;
        letGo(mc, operator);
    }

    private static void letGo(Minecraft mc, IClientPlayerGunOperator operator) {
        switch (probe.way) {
            case USE, MAPPING -> probe.mapping.setDown(false);
            case BUTTON -> {
                KeyMapping.set(aimKey.getKey(), false);
                // No later way may find this click.
                for (var key : mc.options.keyMappings) if (key.getKey().equals(aimKey.getKey())) while (key.consumeClick()) { }
            }
            case METHOD, EARLY, SHOT -> operator.aim(false);
        }
        probe.trace.append('|');
        next(Step.LETTING_GO);
    }

    /** One paid round: one pull, one fire, one projectile, one round less on both sides, and aiming in that moment. */
    private static boolean shot(LocalPlayer player, There now) {
        int left = loaded(now.stack);
        boolean good = "SUCCESS".equals(answer) && aimedAtFire && bullets.get() == 1 && left == LOADED
                && events.get(0) == 1 && events.get(1) == 1 && events.get(2) == 1 && events.get(3) == 1 && agreed(player, now, HELD);
        log("shot answer={} aimedAtFire={} projectiles={} rounds={} to {} client rounds={} server={}/{}/{} client={}/{}/{} good={}", answer,
                aimedAtFire, bullets.get(), LOADED + 1, left, loaded(player.getMainHandItem()), events.get(0), events.get(1), events.get(2),
                events.get(3), events.get(4), events.get(5), good);
        return good;
    }

    private static void finish(Minecraft mc) {
        var it = probe;
        log("way {} aimed={} released={} atOnce={} firstClient={} firstServer={} lostClient={} lostServer={} progress={} clientProgress={} "
                        + "heldAtStart={} of {} drawLeft={} inactive={} ungrabbed={} unfocused={} clientCopyOff={} screens={}",
                it.way, it.aimed, it.released, it.atOnce, it.firstClient, it.firstServer, it.lostClient, it.lostServer, it.progress,
                it.clientProgress, it.heldAtStart, it.ticks, it.drawLeft, it.inactive, it.ungrabbed, it.unfocused, it.copyOff, it.screens);
        log("trace {} {}", it.way, it.trace);
        done.put(it.way, it);
        probe = null;
        turn++;
        // Without these there is nothing to press or to shoot with.
        while (turn < Way.values().length && missing(Way.values()[turn])) {
            log("way {} NOT RUN", Way.values()[turn]);
            turn++;
        }
        if (turn < Way.values().length) holster(mc);
        else quit(mc);
    }

    private static boolean missing(Way way) {
        return switch (way) {
            case MAPPING, BUTTON -> aimKey == null;
            case SHOT -> !good(Way.METHOD);
            default -> false;
        };
    }

    private static boolean good(Way way) {
        return done.containsKey(way) && done.get(way).good();
    }

    /** The same calls as the pause menu. The second one returns when the server has saved and ended. */
    private static void quit(Minecraft mc) {
        stage = Stage.CLOSING;
        mc.level.disconnect();
        mc.disconnect(new TitleScreen());
        require(stopped, "the server did not end");
        if (bullets.get() != (firedAt > 0 ? 1 : 0)) fault("wrong number of rounds flew, " + bullets.get());
        boolean method = good(Way.METHOD) && good(Way.SHOT) && shotGood && faults.isEmpty();
        boolean key = good(Way.MAPPING) || good(Way.BUTTON);
        diagnose();
        log("diagnosis={} faults={}", notes, faults);
        log("{}", !method ? "FAILED" : key ? "PASS client and server aimed and let go by key and method, one paid shot"
                : "METHOD ONLY client and server aimed and let go by TaCZ's method, one paid shot, the key did nothing");
        stage = Stage.CLOSED;
        mc.stop();
    }

    /** Says only what the ways differ in. The reason inside TaCZ needs a look at its classes. */
    private static void diagnose() {
        var method = done.get(Way.METHOD);
        if (good(Way.USE)) note("USE KEY AIMS");
        if (good(Way.METHOD)) {
            if (!good(Way.USE)) note("USE KEY DOES NOT AIM");
            if (aimKey != null && !good(Way.MAPPING) && !good(Way.BUTTON)) note("BINDING, setting TaCZ's own mapping does not aim");
            if (!good(Way.EARLY)) note("TIMING, a call during the draw is lost");
        } else if (method.window()) {
            note("WINDOW, not active or mouse not grabbed while aiming was asked for");
        } else if (!method.atOnce && method.firstClient < 0) {
            note("CLIENT, TaCZ's method did not aim at all");
        } else if (method.firstServer < 0) {
            note("SERVER, the client aimed and the server never did");
        } else if (method.lostClient + method.lostServer > 0) {
            note("LOST, aiming began and ended by itself");
        } else {
            note(method.aimed ? "RELEASE, aiming did not end" : "SLOW, aiming was not complete in time");
        }
    }

    private static void next(Step to) {
        waited = calm = 0;
        step = to;
    }

    private static boolean aims(IClientPlayerGunOperator operator) {
        return Boolean.TRUE.equals(ask(isAim, operator));
    }

    private static float progress(IClientPlayerGunOperator operator) {
        return aimProgress == null ? -1 : (float) ask(aimProgress, operator, 1F);
    }

    private static Object ask(Method method, IClientPlayerGunOperator operator, Object... with) {
        try {
            return method.invoke(operator, with);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("AF5 ads: " + method, e);
        }
    }

    /** Neither, client only, server only, both. */
    private static char letter(boolean client, boolean server) {
        return client ? server ? 'B' : 'c' : server ? 's' : '.';
    }

    /** Whether both sides hold this slot and exactly the same item. */
    private static boolean agreed(LocalPlayer player, There now, int slot) {
        return now.slot == slot && player.getInventory().selected == slot && ItemStack.matches(now.stack, player.getMainHandItem());
    }

    /** Magazine and chamber. */
    private static int loaded(ItemStack stack) {
        return stack.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : -1;
    }

    private static void note(String text) {
        if (!notes.contains(text)) notes.add(text);
    }

    private static void fault(String text) {
        if (!faults.contains(text)) faults.add(text);
    }

    private static String state(Minecraft mc, LocalPlayer player, There now) {
        return step + " way " + (turn < Way.values().length ? Way.values()[turn] : "none") + ", client slot " + player.getInventory().selected
                + " " + player.getMainHandItem() + " aim " + aims(IClientPlayerGunOperator.fromLocalPlayer(player)) + " using "
                + player.isUsingItem() + " ground " + player.onGround() + " pose " + player.getPose() + " active " + mc.isWindowActive()
                + " grabbed " + mc.mouseHandler.isMouseGrabbed() + " screen " + mc.screen + ", server " + now;
    }

    // Server thread

    private static void equip(ServerPlayer player) {
        require(player.server.isSingleplayer() && !player.server.isPublished(), "not a closed single-player world");
        var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
        require(data.getAmmoAmount() >= LOADED && data.getFireModeSet().contains(FireMode.SEMI), GUN + " does not suit this check");
        // The gun of the earlier client checks. No spare rounds, so that nothing can reload it.
        player.getInventory().setItem(HELD, GunItemBuilder.create().setId(GUN).setAmmoCount(LOADED).setAmmoInBarrel(true)
                .setFireMode(FireMode.SEMI).build().copy());
        player.getInventory().setItem(EMPTY, ItemStack.EMPTY);
        equipped = true;
    }

    /** Minecraft's own packet for another hotbar slot. TaCZ's client then notices the gun and draws it by itself. */
    private static void select(Minecraft mc, int slot) {
        var server = mc.getSingleplayerServer();
        server.execute(() -> {
            var player = server.getPlayerList().getPlayers().getFirst();
            draws = 0;
            player.getInventory().selected = slot;
            player.connection.send(new ClientboundSetCarriedItemPacket(slot));
        });
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || stage != Stage.RUNNING) return;
        var players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        var player = players.getFirst();
        var operator = IGunOperator.fromLivingEntity(player);
        long draw = operator.getDataHolder().drawTimestamp;
        if (draw != lastDraw) draws++;
        lastDraw = draw;
        there = new There(player.getInventory().selected, player.getMainHandItem().copy(), operator.getSynIsAiming(),
                operator.getSynAimingProgress(), operator.getSynDrawCoolDown(), operator.getSynShootCoolDown(),
                operator.getSynReloadState().getStateType().isReloading() || operator.getSynIsBolting(), operator.getSynSprintTime(),
                player.isSprinting(), draws, player.position());
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        stopped = true;
    }

    // Observers. They only count what happens.

    @SubscribeEvent public static void pulled(GunShootEvent event) { count(0, event.getLogicalSide(), event.getShooter()); }

    @SubscribeEvent
    public static void fired(GunFireEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER) aimedAtFire = IGunOperator.fromLivingEntity(event.getShooter()).getSynIsAiming();
        count(1, event.getLogicalSide(), event.getShooter());
    }

    @SubscribeEvent public static void posted(GunFirePostEvent event) { count(2, event.getLogicalSide(), event.getShooter()); }

    @SubscribeEvent
    public static void joined(EntityJoinLevelEvent event) {
        if (stage != Stage.RUNNING || event.getLevel().isClientSide() || !(event.getEntity() instanceof Projectile round)) return;
        var type = BuiltInRegistries.ENTITY_TYPE.getKey(round.getType());
        log("projectile {} owner={}", type, round.getOwner());
        if (type.getNamespace().equals("tacz")) bullets.incrementAndGet();
    }

    private static void count(int what, LogicalSide side, LivingEntity shooter) {
        if (stage == Stage.RUNNING && shooter instanceof Player) events.incrementAndGet(side == LogicalSide.SERVER ? what : what + 3);
    }

    private static void log(String text, Object... with) {
        LogUtils.getLogger().info("AF5 ads " + text, with);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 ads at " + stage + ": " + reason);
    }
}
