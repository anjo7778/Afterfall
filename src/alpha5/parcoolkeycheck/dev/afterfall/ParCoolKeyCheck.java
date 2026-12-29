package dev.afterfall;

import com.alrex.parcool.common.Parkourability;
import com.alrex.parcool.common.action.ParCoolActions;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.logging.LogUtils;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Which key handling ParCool's crawl needs, without TaCZ and with empty hands, in a new single-player world. A diagnosis, no proof of
 * play. Only for a hosted runner.
 *
 * <p>The only input are registered {@link KeyMapping}s, set inside this client: the crawl key, forward and sprint. "Button" uses the
 * same two static calls as Minecraft's keyboard code, so every mapping on that button hears it and gets its click. PC1 delivered no
 * click in any of the ways it ran. No input goes through the operating system, no event is made up, no action or pose is set.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class ParCoolKeyCheck {
    private static final String WORLD = "parcool-key-" + UUID.randomUUID(), CRAWL_KEY = "key.parcool.crawl";
    /** Ticks: calm before a way, moving before the key, low before it counts, up before it counts, one tap. */
    private static final int CALM = 40, RUN_UP = 20, DOWN = 10, UP = 5, TAP = 2;
    /** Ticks to get down or up, to become calm, and for the whole check. */
    private static final int LIMIT = 100, RECOVER = 300, CLIENT = 20 * 60 * 6;
    /** F13. The script leaves it unbound, and the check makes sure of that. */
    private static final InputConstants.Key FREE = InputConstants.Type.KEYSYM.getOrCreate(302);

    private enum Stage { TITLE, RUNNING, CLOSING, CLOSED }

    private enum Step { JOINING, CALMING, RUNNING_UP, PRESSED, RELEASED }

    private enum Way {
        /** As in PC1, the control: only ParCool's mapping, no click. */
        MAPPING_STILL,
        BUTTON_STILL, BUTTON_MOVING, BUTTON_SPRINT,
        /** Pressed and let go at once, in case the key switches the crawl on and off. */
        TAP_STILL,
        /** The whole button again, but ParCool's crawl has it for itself. */
        ALONE_STILL, ALONE_MOVING;

        private boolean button() { return this != MAPPING_STILL; }

        private boolean sprint() { return this == BUTTON_SPRINT; }

        private boolean moving() { return sprint() || this == BUTTON_MOVING || this == ALONE_MOVING; }
    }

    /** One side. The answers are whatever ParCool tells about itself through public questions without parameters. */
    private record Side(boolean known, boolean crawling, Pose pose, boolean sprinting, boolean ground, Set<String> doing,
                        Map<String, String> answers) {
        private boolean down() { return crawling && pose == Pose.SWIMMING; }

        private boolean up() { return !crawling && pose == Pose.STANDING && ground && !sprinting; }
    }

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile Side there;
    private static volatile boolean stopped;

    // Client thread
    private static Step step = Step.JOINING;
    private static int clientTicks, waited, calm;
    private static KeyMapping crawl;
    private static Way way;
    private static boolean pressed, down, up, again;
    private static int startsWithKey, pressedTicks;
    private static final StringBuilder trace = new StringBuilder();
    /** Mappings that count as pressed, actions and poses seen in the running way. */
    private static final Set<String> keys = new TreeSet<>(), doing = new TreeSet<>(), poses = new TreeSet<>();
    private static Map<String, String> clientBefore = Map.of(), serverBefore = Map.of();
    private static final List<Way> works = new ArrayList<>(), onlyDown = new ArrayList<>();
    private static final List<String> faults = new ArrayList<>();

    private ParCoolKeyCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (stage == Stage.CLOSED || stage == Stage.CLOSING) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        if (stage == Stage.RUNNING) {
            play(mc);
        } else if (mc.screen instanceof TitleScreen title) {
            for (var id : List.of("parcool", "neoforge"))
                log("mod {} version={}", id, ModList.get().getModContainerById(id).orElseThrow().getModInfo().getVersion());
            require(!ModList.get().isLoaded("tacz"), "TaCZ is loaded, this check is for ParCool alone");
            for (var key : mc.options.keyMappings) {
                if (key.getName().equals(CRAWL_KEY)) crawl = key;
                require(!key.getKey().equals(FREE), "F13 is taken by " + key.getName());
                if (key.getName().toLowerCase(Locale.ROOT).contains("parcool"))
                    log("key {} on {} modifier={} context={} shared with {}", key.getName(), key.saveString(), key.getKeyModifier(),
                            key.getKeyConflictContext(), shared(mc, key));
            }
            require(crawl != null && !crawl.isUnbound(), "no bound key " + CRAWL_KEY);
            create(mc, title);
        }
    }

    /** What Minecraft and the mods will find when they read the keys in this tick. */
    @SubscribeEvent
    public static void start(ClientTickEvent.Pre event) {
        if (!pressed) return;
        if (crawl.isDown()) startsWithKey++;
        for (var key : Minecraft.getInstance().options.keyMappings) if (key.isDown()) keys.add(key.getName());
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
        waited++;
        if (step == Step.PRESSED || step == Step.RELEASED) watch(mc, here, now);
        switch (step) {
            case JOINING -> {
                require(waited < 400, "stuck while joining, screen " + mc.screen);
                if (waited < 100 || mc.screen != null) return;
                log("known client={} server={} active={} grabbed={}", here.known, now.known, mc.isWindowActive(),
                        mc.mouseHandler.isMouseGrabbed());
                log("answers client {}", here.answers);
                log("answers server {}", now.answers);
                begin(Way.MAPPING_STILL);
            }
            case CALMING -> {
                if (!settled(here.up() && now.up() && mc.screen == null, CALM)) {
                    if (waited < RECOVER) return;
                    faults.add("not calm before " + way + ", client " + here + " server " + now + " screen " + mc.screen);
                    quit(mc);
                    return;
                }
                clientBefore = here.answers;
                serverBefore = now.answers;
                if (way.moving()) next(Step.RUNNING_UP);
                else press();
            }
            case RUNNING_UP -> {
                move(mc, true);
                if (waited >= RUN_UP) press();
            }
            case PRESSED -> {
                boolean hold = way != Way.TAP_STILL || waited < TAP;
                push(hold);
                move(mc, way.moving());
                if (waited == DOWN) {
                    log("changed {} client {}", way, changed(clientBefore, here.answers));
                    log("changed {} server {}", way, changed(serverBefore, now.answers));
                }
                down = settled(here.down() && now.down(), DOWN);
                if (!down && waited < LIMIT) return;
                pressed = false;
                push(false);
                move(mc, false);
                trace.append('|');
                next(Step.RELEASED);
                // A crawl that a tap has switched on ends with another tap.
                if (down && way == Way.TAP_STILL) tap();
            }
            case RELEASED -> {
                if (waited == TAP || waited == LIMIT + TAP) push(false);
                up = settled(here.up() && now.up(), UP);
                if (!up && waited == LIMIT && !again) {
                    // Not as wanted, but the next way needs a clean start.
                    again = true;
                    tap();
                } else if (up || waited >= 2 * LIMIT) {
                    finish(mc);
                }
            }
        }
    }

    private static void begin(Way following) {
        way = following;
        down = up = again = false;
        startsWithKey = pressedTicks = 0;
        trace.setLength(0);
        keys.clear();
        doing.clear();
        poses.clear();
        if (following == Way.ALONE_STILL) {
            // As in Minecraft's key settings, only in memory and in this throwaway folder.
            crawl.setKey(FREE);
            KeyMapping.resetMapping();
        }
        next(Step.CALMING);
    }

    private static void press() {
        push(true);
        click();
        pressed = true;
        next(Step.PRESSED);
    }

    private static void tap() {
        push(true);
        click();
    }

    /** The first of the two calls in Minecraft's keyboard code. The control sets only ParCool's own mapping. */
    private static void push(boolean on) {
        if (way.button()) KeyMapping.set(crawl.getKey(), on);
        else crawl.setDown(on);
    }

    /** The second one, once for each press. */
    private static void click() {
        if (way.button()) KeyMapping.click(crawl.getKey());
    }

    private static void move(Minecraft mc, boolean on) {
        mc.options.keyUp.setDown(on);
        mc.options.keySprint.setDown(on && way.sprint());
    }

    private static void watch(Minecraft mc, Side here, Side now) {
        if (mc.screen != null) fault("a screen opened in " + way + ", " + mc.screen);
        if (step == Step.PRESSED) pressedTicks++;
        doing.addAll(here.doing);
        now.doing.forEach(each -> doing.add("server " + each));
        poses.add(here.pose + "/" + now.pose);
        boolean c = here.crawling, s = now.crawling;
        trace.append(here.down() && now.down() ? 'B' : c && s ? 'p' : c ? 'c' : s ? 's' : '.');
    }

    private static void finish(Minecraft mc) {
        // A click that nobody has taken is still there. No later way may find it.
        var left = new TreeMap<String, Integer>();
        for (var key : mc.options.keyMappings) {
            if (!key.getKey().equals(crawl.getKey())) continue;
            int clicks = 0;
            while (key.consumeClick()) clicks++;
            left.put(key.getName(), clicks);
        }
        if (down && up && !again) works.add(way);
        else if (down) onlyDown.add(way);
        log("way {} down={} up={} secondPress={} keyAtStart={} of {} keys={} clicksLeft={} actions={} poses client/server={}", way, down, up,
                again, startsWithKey, pressedTicks, keys, left, doing, poses);
        log("trace {} {}", way, trace);
        int following = way.ordinal() + 1;
        if (following < Way.values().length) begin(Way.values()[following]);
        else quit(mc);
    }

    /** The same calls as the pause menu. The second one returns when the server has saved and ended. */
    private static void quit(Minecraft mc) {
        push(false);
        move(mc, false);
        stage = Stage.CLOSING;
        mc.level.disconnect();
        mc.disconnect(new TitleScreen());
        require(stopped, "the server did not end");
        log("end works={} onlyDown={} faults={}", works, onlyDown, faults);
        log("{}", !faults.isEmpty() ? "FAILED"
                : works.isEmpty() && onlyDown.isEmpty() ? "NO CRAWL by any registered key handling"
                : works.isEmpty() ? "NOT ENDED crawled, but did not get up as expected"
                : works.contains(Way.MAPPING_STILL) ? "CRAWLS by its mapping alone, unlike next to TaCZ"
                : "CRAWLS by its button in " + works);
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

    private static Map<String, String> changed(Map<String, String> before, Map<String, String> after) {
        var all = new TreeMap<String, String>();
        after.forEach((name, value) -> {
            if (!value.equals(before.get(name))) all.put(name, before.get(name) + " to " + value);
        });
        return all;
    }

    private static void fault(String text) {
        if (!faults.contains(text)) faults.add(text);
    }

    // Both sides, each on its own thread. Only reads.

    private static Side side(Player player) {
        var ability = Parkourability.get(player);
        var answers = new TreeMap<String, String>();
        var active = new TreeSet<String>();
        boolean crawling = false;
        if (ability != null) {
            var action = ability.get(ParCoolActions.CRAWL);
            crawling = action.isDoing();
            ask(answers, "", ability, true);
            ask(answers, "crawl.", action, false);
            for (var each : list(ability.getActions())) {
                var is = answer(each, "isDoing");
                if (!"false".equals(is)) active.add(each.getClass().getSimpleName() + ("true".equals(is) ? "" : " " + is));
            }
        }
        return new Side(ability != null, crawling, player.getPose(), player.isSprinting(), player.onGround(), active, answers);
    }

    private static List<Object> list(Object actions) {
        var all = new ArrayList<Object>();
        if (actions instanceof Map<?, ?> map) all.addAll(map.values());
        else if (actions instanceof Iterable<?> some) some.forEach(all::add);
        else if (actions instanceof Object[] some) all.addAll(Arrays.asList(some));
        return all;
    }

    private static String answer(Object of, String name) {
        try {
            return String.valueOf(of.getClass().getMethod(name).invoke(of));
        } catch (ReflectiveOperationException e) {
            return "unreadable";
        }
    }

    /**
     * Public questions without parameters. Plain values are noted, ParCool's own objects are asked once more, one level deep. The names
     * are not known beforehand, so this is only for the log and decides nothing.
     */
    private static void ask(Map<String, String> answers, String prefix, Object of, boolean deeper) {
        for (var method : of.getClass().getMethods()) {
            if (method.getParameterCount() != 0 || Modifier.isStatic(method.getModifiers()) || method.getDeclaringClass() == Object.class
                    || !method.getName().matches("(is|has|can|get)[A-Z].*")) continue;
            var name = prefix + method.getName();
            try {
                var value = method.invoke(of);
                if (value == null || value instanceof Boolean || value instanceof Number || value instanceof Enum<?> || value instanceof String)
                    answers.put(name, String.valueOf(value));
                else if (deeper && value.getClass().getName().startsWith("com.alrex.parcool."))
                    ask(answers, name + ".", value, false);
            } catch (ReflectiveOperationException e) {
                answers.put(name, "unreadable");
            }
        }
    }

    // Server thread

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || stage != Stage.RUNNING) return;
        var players = server.getPlayerList().getPlayers();
        if (!players.isEmpty()) there = side(players.getFirst());
    }

    @SubscribeEvent
    public static void ended(ServerStoppedEvent event) {
        stopped = true;
    }

    private static void log(String text, Object... with) {
        LogUtils.getLogger().info("AF5 parcool key " + text, with);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 parcool key at " + stage + ": " + reason);
    }
}
