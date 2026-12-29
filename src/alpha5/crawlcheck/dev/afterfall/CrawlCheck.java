package dev.afterfall;

import com.alrex.parcool.common.Parkourability;
import com.alrex.parcool.common.action.ParCoolActions;
import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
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
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * ParCool's crawl next to TaCZ in a new single-player world: getting down, moving and getting up, first with an empty hand as a
 * control, then with a drawn gun. Only for a hosted runner.
 *
 * <p>The only input are registered {@link KeyMapping}s, set inside this client: ParCool's crawl key and Minecraft's forward and sprint
 * keys. No input goes through the operating system, no event is made up, and no action, pose or speed is set. The gun is neither
 * aimed nor fired. TaCZ has a crawl of its own, which is only read.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class CrawlCheck {
    private static final String WORLD = "crawl-" + UUID.randomUUID(), CRAWL_KEY = "key.parcool.crawl";
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final int LOADED = 10, HELD = 0, EMPTY = 8;
    /** Ticks: calm before a way, moving before the key, down before it counts, crawling, up before it counts, walking after it. */
    private static final int CALM = 40, RUN_UP = 20, DOWN = 10, CRAWL = 40, UP = 5, WALK = 20;
    /** Ticks to get down or up, to become calm, for one step, and for the whole check. */
    private static final int LIMIT = 100, RECOVER = 300, PATIENCE = 400, CLIENT = 20 * 60 * 8;

    private enum Stage { TITLE, RUNNING, CLOSING, CLOSED }

    private enum Step { JOINING, CALMING, RUNNING_UP, GETTING_DOWN, CRAWLING, GETTING_UP, WALKING }

    /** How the player starts. The last one presses the whole button, so that other mods on the same button react as in play. */
    private enum Way {
        HAND_STILL, HAND_MOVING, HAND_SPRINT, GUN_STILL, GUN_MOVING, GUN_SPRINT, GUN_BUTTON;

        private boolean gun() { return ordinal() >= GUN_STILL.ordinal(); }
    }

    /** One side's player. Crawling is ParCool's answer, low is Minecraft's pose, prone is what TaCZ's record says. */
    private record Side(boolean crawling, boolean low, Pose pose, boolean sprinting, boolean ground, boolean prone, Set<String> doing,
                        Vec3 place) {
        private boolean down() { return crawling && low; }

        private boolean up() { return !crawling && !prone && pose == Pose.STANDING && ground; }
    }

    /** The server's player after its tick. */
    private record There(Side side, int slot, List<ItemStack> items, long draw, boolean busy, int draws, double cost, int sprintCm) {}

    /** What one way did. */
    private static final class Probe {
        private final Set<String> doing = new TreeSet<>(), poses = new TreeSet<>();
        private final StringBuilder trace = new StringBuilder();
        private boolean down, moved, up, second, walked, prone;
        private int downAfter = -1, upAfter = -1, held, heldAtStart, crawled;
        private double client, server, walk, cost;
        private int sprintCm;

        private boolean good() { return down && moved && up && walked; }
    }

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile There there;
    private static volatile boolean equipped, stopped;
    private static final AtomicInteger shots = new AtomicInteger();

    // Server thread
    private static long lastDraw;
    private static int draws;

    // Client thread
    private static Step step = Step.JOINING;
    private static int clientTicks, waited, calm;
    private static boolean asked, pressed, sprintStart, movingStart;
    private static KeyMapping crawl;
    private static Way way;
    private static Probe probe;
    private static Vec3 lastClient, lastServer;
    private static List<ItemStack> before = List.of();
    private static final Map<Way, Probe> done = new EnumMap<>(Way.class);
    private static final List<String> faults = new ArrayList<>(), findings = new ArrayList<>();

    private CrawlCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (stage == Stage.CLOSED || stage == Stage.CLOSING) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        if (stage == Stage.RUNNING) {
            play(mc);
        } else if (mc.screen instanceof TitleScreen title) {
            for (var id : List.of("tacz", "parcool", "neoforge"))
                log("mod {} version={}", id, ModList.get().getModContainerById(id).orElseThrow().getModInfo().getVersion());
            keys(mc);
            create(mc, title);
        }
    }

    /** Before Minecraft and the mods read the keys. MB1 asked right after setting the key, which proved nothing. */
    @SubscribeEvent
    public static void start(ClientTickEvent.Pre event) {
        if (pressed && probe != null && crawl.isDown()) probe.heldAtStart++;
    }

    /** Only reads the key settings. */
    private static void keys(Minecraft mc) {
        for (var key : mc.options.keyMappings) {
            var name = (key.getName() + " " + key.getCategory()).toLowerCase(Locale.ROOT);
            if (key.getName().equals(CRAWL_KEY)) crawl = key;
            if (!name.contains("parcool") && !name.contains("crawl")) continue;
            log("key {} on {} default={} context={} shared with {}", key.getName(), key.saveString(), key.isDefault(),
                    key.getKeyConflictContext(), shared(mc, key));
        }
        require(crawl != null && !crawl.isUnbound(), "no bound key " + CRAWL_KEY);
        if (!shared(mc, crawl).isEmpty()) find("the crawl key is shared with " + shared(mc, crawl));
    }

    private static List<String> shared(Minecraft mc, KeyMapping key) {
        return Arrays.stream(mc.options.keyMappings).filter(other -> other != key && !key.isUnbound() && other.getKey().equals(key.getKey()))
                .map(KeyMapping::getName).toList();
    }

    private static void create(Minecraft mc, TitleScreen title) {
        stage = Stage.RUNNING;
        var rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        rules.getRule(GameRules.RULE_DOINSOMNIA).set(false, null);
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
        var here = side(player);
        require(++waited < PATIENCE, "stuck, " + state(mc, here, now));
        double client = moved(lastClient, here.place), server = moved(lastServer, now.side.place);
        lastClient = here.place;
        lastServer = now.side.place;
        if (probe != null && step != Step.CALMING) watch(mc, here, now);
        switch (step) {
            case JOINING -> {
                if (!asked) {
                    asked = true;
                    var integrated = mc.getSingleplayerServer();
                    integrated.execute(() -> equip(integrated.getPlayerList().getPlayers().getFirst()));
                }
                if (!equipped || waited < 60 || mc.screen != null) return;
                before = now.items;
                begin(mc, Way.HAND_STILL);
            }
            case CALMING -> {
                int slot = way.gun() ? HELD : EMPTY;
                boolean ready = here.up() && now.side.up() && !here.sprinting && !now.side.sprinting
                        && now.slot == slot && player.getInventory().selected == slot
                        && ItemStack.matches(now.items.get(slot), player.getMainHandItem())
                        && (!way.gun() || now.draws > 0 && now.draw == 0 && !now.busy) && mc.screen == null;
                if (!settled(ready, CALM)) {
                    if (waited < RECOVER) return;
                    fault("not calm before " + way + ", " + state(mc, here, now));
                    judge(mc, player, now);
                    return;
                }
                probe.cost = now.cost;
                probe.sprintCm = now.sprintCm;
                log("way {} begins, {}", way, state(mc, here, now));
                if (movingStart) next(Step.RUNNING_UP);
                else press();
            }
            case RUNNING_UP -> {
                walk(mc, true);
                mc.options.keySprint.setDown(sprintStart);
                if (waited >= RUN_UP) press();
            }
            case GETTING_DOWN -> {
                hold(mc);
                if (settled(here.down() && now.side.down(), DOWN)) {
                    probe.down = true;
                    probe.downAfter = waited - DOWN + 1;
                    mc.options.keySprint.setDown(false);
                    walk(mc, true);
                    next(Step.CRAWLING);
                } else if (waited >= LIMIT) {
                    letGo(mc);
                }
            }
            case CRAWLING -> {
                hold(mc);
                walk(mc, true);
                probe.client += client;
                probe.server += server;
                if (here.down() && now.side.down()) probe.crawled++;
                if (waited < CRAWL) return;
                probe.moved = probe.crawled == CRAWL && probe.client > 0.5 && probe.server > 0.5;
                letGo(mc);
            }
            case GETTING_UP -> {
                if (settled(here.up() && now.side.up(), UP)) {
                    probe.up = !probe.second;
                    probe.upAfter = waited - UP + 1;
                    if (probe.second) find("in " + way + " only a second press ended the crawl");
                    next(Step.WALKING);
                } else if (waited == LIMIT) {
                    // Perhaps the crawl is set to switch on and off. Counts as failed, but the next way needs a clean start.
                    probe.second = true;
                    push(true);
                } else if (waited == LIMIT + 3) {
                    push(false);
                } else if (waited >= 2 * LIMIT) {
                    next(Step.WALKING);
                }
            }
            case WALKING -> {
                walk(mc, true);
                probe.walk += server;
                if (waited < WALK) return;
                probe.walked = here.up() && now.side.up() && probe.walk > 2;
                walk(mc, false);
                finish(mc, player, now);
            }
        }
    }

    private static void begin(Minecraft mc, Way next) {
        way = next;
        probe = new Probe();
        sprintStart = next == Way.HAND_SPRINT || next == Way.GUN_SPRINT;
        movingStart = sprintStart || next == Way.HAND_MOVING || next == Way.GUN_MOVING;
        if (next == Way.GUN_BUTTON) {
            // As that way of the three that worked with the gun.
            sprintStart = !good(Way.GUN_STILL) && !good(Way.GUN_MOVING);
            movingStart = !good(Way.GUN_STILL);
        }
        next(Step.CALMING);
        select(mc, next.gun() ? HELD : EMPTY);
    }

    /** One press. Only the button way also clicks, as Minecraft's own keyboard code does. */
    private static void press() {
        push(true);
        if (way == Way.GUN_BUTTON) KeyMapping.click(crawl.getKey());
        pressed = true;
        next(Step.GETTING_DOWN);
    }

    private static void push(boolean on) {
        if (way == Way.GUN_BUTTON) KeyMapping.set(crawl.getKey(), on);
        else crawl.setDown(on);
    }

    /** Again in every tick, because Minecraft lets go of all keys when a screen opens. */
    private static void hold(Minecraft mc) {
        probe.held++;
        if (mc.screen != null) fault("a screen opened in " + way + ", " + mc.screen);
        push(true);
    }

    private static void walk(Minecraft mc, boolean on) {
        mc.options.keyUp.setDown(on);
    }

    private static void letGo(Minecraft mc) {
        pressed = false;
        push(false);
        // No later step may find this click.
        if (way == Way.GUN_BUTTON) for (var key : mc.options.keyMappings)
            if (key.getKey().equals(crawl.getKey())) while (key.consumeClick()) { }
        walk(mc, false);
        mc.options.keySprint.setDown(false);
        probe.trace.append('|');
        next(Step.GETTING_UP);
    }

    private static void watch(Minecraft mc, Side here, There now) {
        probe.doing.addAll(here.doing);
        now.side.doing.forEach(each -> probe.doing.add("server " + each));
        probe.poses.add(here.pose + "/" + now.side.pose);
        probe.prone |= here.prone || now.side.prone;
        // Both down, both crawl in a wrong pose, client only, server only, neither.
        boolean c = here.crawling, s = now.side.crawling;
        probe.trace.append(here.down() && now.side.down() ? 'B' : c && s ? 'p' : c ? 'c' : s ? 's' : '.');
    }

    private static void finish(Minecraft mc, LocalPlayer player, There now) {
        // Minecraft charges nothing for walking or crawling on land, and 0.001 per cm of sprint.
        double cost = now.cost - probe.cost, least = (now.sprintCm - probe.sprintCm) * 0.001;
        if (cost < least - 0.02) fault("too little hunger in " + way + ", " + cost + " instead of " + least);
        if (cost > least + 0.02) find(way + " cost " + (cost - least) + " more hunger than Minecraft alone");
        if (probe.heldAtStart != probe.held) fault("the key was not held all the time in " + way);
        if (probe.prone) find("TaCZ's own crawl was on in " + way);
        log("way {} good={} down={} after={} moved={} crawled={} of {} client={} server={} up={} after={} second={} walked={} heldAtStart={} of {}",
                way, probe.good(), probe.down, probe.downAfter, probe.moved, probe.crawled, CRAWL, probe.client, probe.server, probe.up,
                probe.upAfter, probe.second, probe.walked, probe.heldAtStart, probe.held);
        log("seen {} actions={} poses client/server={} taczCrawl={} hunger={} least={}", way, probe.doing, probe.poses, probe.prone, cost, least);
        log("trace {} {}", way, probe.trace);
        done.put(way, probe);
        int following = way.ordinal() + 1;
        // Without a way that works with the gun, the whole button would only repeat the failure.
        if (following == Way.GUN_BUTTON.ordinal() && !gunWorks()) {
            log("way {} NOT RUN", Way.GUN_BUTTON);
            following++;
        }
        if (following < Way.values().length) begin(mc, Way.values()[following]);
        else judge(mc, player, now);
    }

    private static boolean good(Way each) {
        return done.containsKey(each) && done.get(each).good();
    }

    private static boolean gunWorks() {
        return good(Way.GUN_STILL) || good(Way.GUN_MOVING) || good(Way.GUN_SPRINT);
    }

    private static void judge(Minecraft mc, LocalPlayer player, There now) {
        push(false);
        walk(mc, false);
        mc.options.keySprint.setDown(false);
        if (shots.get() != 0) fault("a gun was fired");
        for (int i = 0; i < now.items.size(); i++) {
            if (!ItemStack.matches(now.items.get(i), before.get(i))) fault("slot " + i + " changed");
            if (!ItemStack.matches(now.items.get(i), player.getInventory().getItem(i))) fault("client and server differ in slot " + i);
        }
        quit(mc);
    }

    /** The same calls as the pause menu. The second one returns when the server has saved and ended. */
    private static void quit(Minecraft mc) {
        stage = Stage.CLOSING;
        mc.level.disconnect();
        mc.disconnect(new TitleScreen());
        require(stopped, "the server did not end");
        boolean hand = good(Way.HAND_STILL) || good(Way.HAND_MOVING) || good(Way.HAND_SPRINT);
        log("good={} findings={} faults={}", done.keySet().stream().filter(CrawlCheck::good).toList(), findings, faults);
        log("{}", !faults.isEmpty() ? "FAILED"
                : !gunWorks() ? hand ? "NOT WITH THE GUN ParCool crawls with an empty hand, not with the gun"
                        : "NO CRAWL not with an empty hand either, so nothing is shown about the gun"
                : !good(Way.GUN_BUTTON) ? "SHARED BUTTON ParCool's key alone works with the gun, the whole button does not"
                : "PASS ParCool crawled, moved and got up with the gun, by its key alone and by the whole button");
        stage = Stage.CLOSED;
        mc.stop();
    }

    private static void next(Step to) {
        waited = calm = 0;
        step = to;
    }

    private static boolean settled(boolean now, int ticks) {
        calm = now ? calm + 1 : 0;
        return calm >= ticks;
    }

    private static double moved(Vec3 from, Vec3 to) {
        return from == null ? 0 : to.subtract(from).horizontalDistance();
    }

    private static void fault(String text) {
        if (!faults.contains(text)) faults.add(text);
    }

    private static void find(String text) {
        if (!findings.contains(text)) findings.add(text);
    }

    private static String state(Minecraft mc, Side here, There now) {
        return step + ", client " + here + ", active " + mc.isWindowActive() + " grabbed " + mc.mouseHandler.isMouseGrabbed() + " screen "
                + mc.screen + ", server " + now.side + " slot " + now.slot + " draw " + now.draw + " draws " + now.draws + " busy " + now.busy;
    }

    // Both sides, each on its own thread. Only reads.

    private static Side side(Player player) {
        var ability = Parkourability.get(player);
        boolean crawling = ability != null && ability.get(ParCoolActions.CRAWL).isDoing();
        return new Side(crawling, player.getPose() == Pose.SWIMMING, player.getPose(), player.isSprinting(), player.onGround(),
                prone(IGunOperator.fromLivingEntity(player).getDataHolder()), ability == null ? Set.of() : doing(ability.getActions()),
                player.position());
    }

    /** Whatever ParCool does right now. A slide instead of a crawl, for example. */
    private static Set<String> doing(Object actions) {
        var all = new ArrayList<Object>();
        if (actions instanceof Map<?, ?> map) all.addAll(map.values());
        else if (actions instanceof Iterable<?> some) some.forEach(all::add);
        else if (actions instanceof Object[] some) all.addAll(Arrays.asList(some));
        var names = new TreeSet<String>();
        for (var each : all) {
            try {
                if (Boolean.TRUE.equals(each.getClass().getMethod("isDoing").invoke(each))) names.add(each.getClass().getSimpleName());
            } catch (ReflectiveOperationException e) {
                // Only for the log. The crawl itself is asked directly.
                names.add("unreadable " + each.getClass().getSimpleName());
            }
        }
        return names;
    }

    /** Whether a public field of TaCZ's record says that it crawls. Without such a field the answer is no. */
    private static boolean prone(Object data) {
        try {
            for (var field : data.getClass().getFields())
                if (field.getType() == boolean.class && !Modifier.isStatic(field.getModifiers())
                        && field.getName().toLowerCase(Locale.ROOT).contains("crawl") && field.getBoolean(data)) return true;
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("AF5 crawl: TaCZ's record", e);
        }
        return false;
    }

    // Server thread

    private static void equip(ServerPlayer player) {
        require(player.server.isSingleplayer() && !player.server.isPublished(), "not a closed single-player world");
        require(AfterfallConfig.ALPHA1_OUTBREAK.get(), "Afterfall's hunger rules are off");
        var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
        require(data.getAmmoAmount() >= LOADED && data.getFireModeSet().contains(FireMode.SEMI), GUN + " does not suit this check");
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
            if (player.getInventory().selected == slot && slot == HELD && draws > 0) return;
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
        var food = player.getFoodData();
        there = new There(side(player), player.getInventory().selected, items(player.getInventory()), operator.getSynDrawCoolDown(),
                operator.getSynReloadState().getStateType().isReloading() || operator.getSynIsBolting(), draws,
                food.getExhaustionLevel() + 4 * (5 - food.getSaturationLevel() + 20 - food.getFoodLevel()),
                player.getStats().getValue(Stats.CUSTOM.get(Stats.SPRINT_ONE_CM)));
    }

    private static List<ItemStack> items(Inventory inventory) {
        var all = new ArrayList<ItemStack>();
        for (int i = 0; i < inventory.getContainerSize(); i++) all.add(inventory.getItem(i).copy());
        return all;
    }

    @SubscribeEvent
    public static void ended(ServerStoppedEvent event) {
        stopped = true;
    }

    @SubscribeEvent
    public static void fired(GunShootEvent event) {
        if (event.getShooter() instanceof Player) shots.incrementAndGet();
    }

    private static void log(String text, Object... with) {
        LogUtils.getLogger().info("AF5 crawl " + text, with);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 crawl at " + stage + ": " + reason);
    }
}
