package dev.afterfall;

import com.alrex.parcool.common.Parkourability;
import com.alrex.parcool.common.action.ParCoolActions;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.zip.ZipFile;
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
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.IModBusEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Where ParCool's crawl stops between its key and its start, with ParCool alone in a new single-player world: refused before the attempt,
 * canceled in its TryToStart event, refused after it, or started without the pose. A diagnosis, no proof of play. Only for a hosted
 * runner.
 *
 * <p>The only input are the registered mappings as they are, crawl, forward and sprint. Nothing is rebound, and no key event, action, pose
 * or speed is made up. The listeners change and cancel nothing.
 *
 * <p>canStart is asked only in the two last ways. It may send TryToStart itself, so events during a question are counted as "asked" and
 * never as an attempt of the game.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class ParCoolStartCheck {
    private static final String WORLD = "parcool-start-" + UUID.randomUUID(), CRAWL_KEY = "key.parcool.crawl", ATTEMPT = "TryToStart";
    /** Ticks: calm before a way, moving before the key, low before it counts, up before it counts, a second press. */
    private static final int CALM = 40, RUN_UP = 20, DOWN = 10, UP = 5, TAP = 2;
    /** Ticks to get down or up, to become calm, and for the whole check. */
    private static final int LIMIT = 100, RECOVER = 300, CLIENT = 20 * 60 * 6;

    private enum Stage { TITLE, RUNNING, CLOSING, CLOSED }

    private enum Step { JOINING, CALMING, RUNNING_UP, HELD, RELEASED }

    private enum Way {
        /** Only ParCool's own mapping is down. */
        MOVING, STILL, SPRINT,
        /** The whole button, so the mappings that share it are down as well. */
        SHARED_MOVING,
        /** The same again, and canStart is asked before and after every tick. */
        MOVING_ASKED, SHARED_ASKED;

        private boolean shared() { return this == SHARED_MOVING || this == SHARED_ASKED; }

        private boolean asked() { return this == MOVING_ASKED || this == SHARED_ASKED; }

        private boolean moving() { return this != STILL; }
    }

    private record Side(boolean crawling, Pose pose, boolean sprinting, boolean ground, Set<String> doing, Map<String, String> answers) {
        private boolean down() { return crawling && pose == Pose.SWIMMING; }

        private boolean up() { return !crawling && pose == Pose.STANDING && ground && !sprinting; }
    }

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile Side there;
    private static volatile boolean stopped, held;
    /** The thread that is asking canStart right now. */
    private static volatile Thread asking;
    private static final Map<String, Integer> events = new ConcurrentSkipListMap<>();

    // Client thread
    private static Step step = Step.JOINING;
    private static int clientTicks, waited, calm;
    private static KeyMapping crawl;
    private static Way way;
    private static boolean down, up, again, crawled;
    private static int heldTicks, heldAtStart, attempts, canceled, others;
    private static String before = "-";
    private static final StringBuilder trace = new StringBuilder(), asked = new StringBuilder();
    private static final Set<String> doing = new TreeSet<>(), poses = new TreeSet<>();
    private static final Map<String, Set<String>> seen = new TreeMap<>();
    private static final Map<Way, String> results = new TreeMap<>();
    private static final List<String> faults = new ArrayList<>();

    private ParCoolStartCheck() {}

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
            for (var key : mc.options.keyMappings) if (key.getName().equals(CRAWL_KEY)) crawl = key;
            require(crawl != null && !crawl.isUnbound(), "no bound key " + CRAWL_KEY);
            log("key {} on {} shared with {}", CRAWL_KEY, crawl.saveString(), Arrays.stream(mc.options.keyMappings)
                    .filter(key -> key != crawl && key.getKey().equals(crawl.getKey())).map(KeyMapping::getName).toList());
            listen();
            create(mc, title);
        }
    }

    @SubscribeEvent
    public static void start(ClientTickEvent.Pre event) {
        if (!held) return;
        if (crawl.isDown()) heldAtStart++;
        if (way.asked()) before = canStart();
    }

    // ParCool's events

    /**
     * TryToStart is the name in the JAR report. Its package is not known here, so it is looked up in the JAR that is loaded. The events
     * declared next to it are heard as well, because one of them may tell that an action has really started.
     */
    private static void listen() {
        var names = new ArrayList<String>();
        var path = ModList.get().getModFileById("parcool").getFile().getFilePath();
        try (var jar = new ZipFile(path.toFile())) {
            jar.stream().map(entry -> entry.getName()).filter(name -> name.endsWith(".class"))
                    .forEach(name -> names.add(name.substring(0, name.length() - 6)));
        } catch (IOException e) {
            throw new IllegalStateException("AF5 parcool start: cannot read " + path, e);
        }
        var attempt = names.stream().filter(name -> name.matches(".*[/$]" + ATTEMPT + "(Event)?")).toList();
        require(attempt.size() == 1, "not exactly one class " + ATTEMPT + ", " + attempt);
        int nested = attempt.getFirst().lastIndexOf('$');
        int heard = 0;
        for (var name : names) {
            if (!name.equals(attempt.getFirst()) && (nested < 0 || !name.startsWith(attempt.getFirst().substring(0, nested + 1)))) continue;
            try {
                // Without initializing it, the game does that when it needs the class.
                var type = Class.forName(name.replace('/', '.'), false, Parkourability.class.getClassLoader());
                boolean usable = Event.class.isAssignableFrom(type) && !IModBusEvent.class.isAssignableFrom(type)
                        && !Modifier.isAbstract(type.getModifiers());
                log("event {} heard={} cancelable={} questions={}", type.getName(), usable, ICancellableEvent.class.isAssignableFrom(type),
                        signatures(type, "(get|is).*"));
                require(usable || !name.equals(attempt.getFirst()), ATTEMPT + " is no game event that can be heard");
                if (!usable) continue;
                hear(type.asSubclass(Event.class));
                heard++;
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("AF5 parcool start: no class " + name, e);
            }
        }
        log("listening to {} events", heard);
    }

    /** Last of all and also when canceled, so that it sees what ParCool will find. */
    private static <T extends Event> void hear(Class<T> type) {
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, true, type, event -> {
            // A listener also hears subclasses, and those have their own.
            if (event.getClass() == type && stage == Stage.RUNNING) note(event);
        });
    }

    private static void note(Event event) {
        boolean client = Minecraft.getInstance().isSameThread(), own = asking == Thread.currentThread(), pressed = held;
        boolean stop = event instanceof ICancellableEvent cancelable && cancelable.isCanceled();
        var about = about(event);
        var name = event.getClass().getSimpleName();
        events.merge((own ? "asked " : pressed ? "held " : "free ") + (client ? "client " : "server ") + name + " " + about
                + (stop ? " CANCELED" : ""), 1, Integer::sum);
        if (!client || own || !pressed || !name.startsWith(ATTEMPT)) return;
        if (about.stream().noneMatch("crawl"::equalsIgnoreCase)) others++;
        else {
            attempts++;
            if (stop) canceled++;
        }
    }

    /** The actions an event names, as the constant in ParCoolActions or as the class of the action. */
    private static Set<String> about(Event event) {
        var names = new TreeSet<String>();
        for (var method : event.getClass().getMethods()) {
            if (method.getParameterCount() != 0 || Modifier.isStatic(method.getModifiers()) || !method.getName().matches("(get|is)[A-Z].*")
                    || method.getDeclaringClass() == Object.class || method.getReturnType().isPrimitive()) continue;
            try {
                var value = method.invoke(event);
                if (value == null || value instanceof Parkourability) continue;
                var constant = constants().stream().filter(field -> value == constant(field)).findFirst();
                if (constant.isPresent()) names.add(constant.get().getName());
                else if (value.getClass().getName().startsWith("com.alrex.parcool.")) names.add(value.getClass().getSimpleName());
            } catch (ReflectiveOperationException e) {
                names.add("unreadable");
            }
        }
        return names;
    }

    // The ways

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
        if (mc.screen != null && step != Step.JOINING) fault("a screen opened, " + mc.screen);
        if (step == Step.HELD || step == Step.RELEASED) watch(here, now);
        switch (step) {
            case JOINING -> {
                require(waited < 400, "stuck while joining, screen " + mc.screen);
                if (waited < 100 || mc.screen != null) return;
                var action = Parkourability.get(player).get(ParCoolActions.CRAWL);
                var wanted = "(?i).*(start|request|cancel|enable|exhaust|permi|allow|limit).*";
                log("questions crawl {}", signatures(action.getClass(), wanted));
                log("questions ability {}", signatures(Parkourability.class, wanted));
                log("questions constant {}", signatures(constant(crawlField()).getClass(), wanted));
                log("answers client {}", here.answers);
                log("answers server {}", now.answers);
                begin(Way.MOVING);
            }
            case CALMING -> {
                if (!settled(here.up() && now.up() && mc.screen == null, CALM)) {
                    if (waited < RECOVER) return;
                    fault("not calm before " + way + ", client " + here + " server " + now + " screen " + mc.screen);
                    quit(mc);
                    return;
                }
                if (way.moving()) next(Step.RUNNING_UP);
                else press();
            }
            case RUNNING_UP -> {
                move(mc, true);
                if (waited >= RUN_UP) press();
            }
            case HELD -> {
                push(true);
                move(mc, way.moving());
                down = settled(here.down() && now.down(), DOWN);
                if (!down && waited < LIMIT) return;
                held = false;
                push(false);
                move(mc, false);
                trace.append('|');
                next(Step.RELEASED);
            }
            case RELEASED -> {
                if (waited == LIMIT + TAP) push(false);
                up = settled(here.up() && now.up(), UP);
                if (!up && waited == LIMIT && !again) {
                    // It may be a switch. The next way needs a clean start.
                    again = true;
                    push(true);
                } else if (up || waited >= 2 * LIMIT) {
                    finish(mc);
                }
            }
        }
    }

    private static void begin(Way following) {
        way = following;
        down = up = again = crawled = false;
        heldTicks = heldAtStart = attempts = canceled = others = 0;
        before = "-";
        trace.setLength(0);
        asked.setLength(0);
        doing.clear();
        poses.clear();
        seen.clear();
        events.clear();
        next(Step.CALMING);
    }

    private static void press() {
        push(true);
        // As in Minecraft's keyboard code, one click for one press of the button.
        if (way.shared()) KeyMapping.click(crawl.getKey());
        held = true;
        next(Step.HELD);
    }

    private static void push(boolean on) {
        if (way.shared()) KeyMapping.set(crawl.getKey(), on);
        else crawl.setDown(on);
    }

    private static void move(Minecraft mc, boolean on) {
        mc.options.keyUp.setDown(on);
        mc.options.keySprint.setDown(on && way == Way.SPRINT);
    }

    private static void watch(Side here, Side now) {
        crawled |= step == Step.HELD && (here.crawling || now.crawling);
        here.doing.forEach(each -> doing.add("client " + each));
        now.doing.forEach(each -> doing.add("server " + each));
        poses.add(here.pose + "/" + now.pose);
        boolean c = here.crawling, s = now.crawling;
        trace.append(here.down() && now.down() ? 'B' : c && s ? 'p' : c ? 'c' : s ? 's' : here.sprinting ? '-' : '.');
        if (step != Step.HELD) return;
        heldTicks++;
        here.answers.forEach((name, is) -> seen.computeIfAbsent("client " + name, each -> new TreeSet<>()).add(is));
        now.answers.forEach((name, is) -> seen.computeIfAbsent("server " + name, each -> new TreeSet<>()).add(is));
        if (!way.asked()) return;
        // 0 never, 1 only before the tick, 2 only after it, 3 both, ? no answer.
        var after = canStart();
        boolean known = Set.of("true", "false").containsAll(List.of(before, after));
        asked.append(known ? (char) ('0' + (before.equals("true") ? 1 : 0) + (after.equals("true") ? 2 : 0)) : '?');
    }

    private static void finish(Minecraft mc) {
        // No later way may find a click that nobody has taken.
        for (var key : mc.options.keyMappings) if (key.getKey().equals(crawl.getKey())) while (key.consumeClick()) { }
        if (heldAtStart != heldTicks) fault("the crawl key was not down all the time in " + way);
        if (!up) fault("does not get up after " + way);
        var result = down ? "CRAWLS" : crawled ? "STARTED_WITHOUT_POSE" : attempts == 0 ? "NOT_TRIED"
                : canceled == attempts ? "CANCELED" : "REFUSED_AFTER_ATTEMPT";
        results.put(way, result);
        // What changed, and always what may switch an action off.
        seen.entrySet().removeIf(each -> each.getValue().size() == 1 && !each.getKey().matches("(?i).*(enable|exhaust|permi|allow|limit).*"));
        log("way {} result={} attempts={} canceled={} otherAttempts={} up={} secondPress={} keyAtStart={} of {}", way, result, attempts,
                canceled, others, up, again, heldAtStart, heldTicks);
        log("events {} {}", way, events);
        log("competing {} {} poses client/server={}", way, doing, poses);
        log("eligible {} {}", way, seen);
        log("trace {} {}", way, trace);
        if (way.asked()) log("canStart {} {}", way, asked);
        // Otherwise an attempt for the crawl could be counted as one for another action.
        if (events.keySet().stream().anyMatch(each -> each.contains(ATTEMPT) && (each.contains("[]") || each.contains("unreadable"))))
            fault("an attempt does not name its action");
        int following = way.ordinal() + 1;
        if (following < Way.values().length) begin(Way.values()[following]);
        else quit(mc);
    }

    /** The same calls as the pause menu. The second one returns when the server has saved and ended. */
    private static void quit(Minecraft mc) {
        held = false;
        push(false);
        move(mc, false);
        stage = Stage.CLOSING;
        mc.level.disconnect();
        mc.disconnect(new TitleScreen());
        require(stopped, "the server did not end");
        log("end results={} faults={}", results, faults);
        log("{}", !faults.isEmpty() ? "FAILED" : results.containsValue("CRAWLS") ? "ANSWERED, it crawls" : "ANSWERED, no crawl");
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

    private static void fault(String text) {
        if (!faults.contains(text)) faults.add(text);
    }

    // Reading

    /** Client thread only. PC3 has shown that the crawl answers this public question. */
    private static String canStart() {
        var player = Minecraft.getInstance().player;
        var ability = player == null ? null : Parkourability.get(player);
        if (ability == null) return "unknown";
        asking = Thread.currentThread();
        try {
            return answer(ability.get(ParCoolActions.CRAWL), "canStart");
        } finally {
            asking = null;
        }
    }

    /** Both sides, each on its own thread. Asks only is... and has..., never can... */
    private static Side side(Player player) {
        var ability = Parkourability.get(player);
        var answers = new TreeMap<String, String>();
        var active = new TreeSet<String>();
        if (ability == null) return new Side(false, player.getPose(), player.isSprinting(), player.onGround(), active, answers);
        var action = ability.get(ParCoolActions.CRAWL);
        answers.put("crawlLearned", Boolean.toString(ability.learned(ParCoolActions.CRAWL)));
        answers.put("crawlPermitted", Boolean.toString(ability.permit(ParCoolActions.CRAWL)));
        Object[] about = {action, constant(crawlField())};
        ask(answers, "ability.", ability, true, about);
        ask(answers, "crawl.", action, false, about);
        ask(answers, "constant.", constant(crawlField()), false, about);
        for (var field : constants()) {
            var is = doing(ability, constant(field));
            if (!"false".equals(is)) active.add(field.getName() + ("true".equals(is) ? "" : " " + is));
        }
        return new Side(action.isDoing(), player.getPose(), player.isSprinting(), player.onGround(), active, answers);
    }

    /**
     * Public yes-or-no questions, without a parameter or about the crawl alone. ParCool's own objects behind getters are asked once more,
     * one level deep. Only for the log.
     */
    private static void ask(Map<String, String> answers, String prefix, Object of, boolean deeper, Object... about) {
        for (var method : of.getClass().getMethods()) {
            if (Modifier.isStatic(method.getModifiers()) || method.getDeclaringClass() == Object.class || method.getParameterCount() > 1)
                continue;
            var name = prefix + method.getName();
            boolean plain = method.getParameterCount() == 0;
            try {
                if (method.getName().matches("(is|has)[A-Z].*") && (method.getReturnType() == boolean.class
                        || method.getReturnType() == Boolean.class)) {
                    if (plain) answers.put(name, String.valueOf(method.invoke(of)));
                    else for (var each : about) if (method.getParameterTypes()[0].isInstance(each))
                        answers.put(name + "(crawl)", String.valueOf(method.invoke(of, each)));
                } else if (deeper && plain && method.getName().matches("get[A-Z].*")
                        && method.getReturnType().getName().startsWith("com.alrex.parcool.")) {
                    var value = method.invoke(of);
                    if (value != null) ask(answers, name + ".", value, false, about);
                }
            } catch (ReflectiveOperationException e) {
                answers.put(name, "unreadable");
            }
        }
    }

    private static String answer(Object of, String name) {
        try {
            return String.valueOf(of.getClass().getMethod(name).invoke(of));
        } catch (ReflectiveOperationException e) {
            return "unreadable";
        }
    }

    /** Looked up by the constant, the way that works for the crawl. PC3 asked the entries of getActions() in vain. */
    private static String doing(Object ability, Object constant) {
        try {
            for (var get : ability.getClass().getMethods()) {
                if (!get.getName().equals("get") || Modifier.isStatic(get.getModifiers()) || get.getParameterCount() != 1
                        || !get.getParameterTypes()[0].isInstance(constant)) continue;
                var action = get.invoke(ability, constant);
                if (action != null) return answer(action, "isDoing");
            }
        } catch (ReflectiveOperationException e) {
            // Reported below.
        }
        return "unreadable";
    }

    private static List<Field> constants() {
        return Arrays.stream(ParCoolActions.class.getFields()).filter(field -> Modifier.isStatic(field.getModifiers())).toList();
    }

    private static Field crawlField() {
        return constants().stream().filter(field -> field.getName().equals("CRAWL")).findFirst().orElseThrow();
    }

    private static Object constant(Field field) {
        try {
            return field.get(null);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("AF5 parcool start: cannot read " + field, e);
        }
    }

    private static List<String> signatures(Class<?> type, String wanted) {
        return Arrays.stream(type.getMethods()).filter(method -> method.getDeclaringClass() != Object.class && method.getName().matches(wanted))
                .map(ParCoolStartCheck::signature).distinct().sorted().toList();
    }

    private static String signature(Method method) {
        return method.getDeclaringClass().getSimpleName() + "." + method.getName()
                + Arrays.stream(method.getParameterTypes()).map(Class::getSimpleName).toList() + " " + method.getReturnType().getSimpleName();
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
        LogUtils.getLogger().info("AF5 parcool start " + text, with);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 parcool start at " + stage + ": " + reason);
    }
}
