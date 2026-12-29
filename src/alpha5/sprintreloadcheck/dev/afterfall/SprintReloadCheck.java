package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunFinishReloadEvent;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.event.common.GunReloadEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.api.item.gun.FireMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import net.minecraft.Util;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.Item;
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

/**
 * A TaCZ reload during Minecraft's ordinary sprint, then aiming, one shot and the sprint again, in a new single-player world. Whether
 * the reload stops the sprint is measured, not demanded. Only for a hosted runner.
 *
 * <p>The only keys are Minecraft's forward and sprint keys and TaCZ's aim key, set inside this client as in the passed sprint to aim
 * check. Reload and shot are TaCZ's public client methods, which also start its own animations and sounds. No sprint, aim, reload state
 * or round is ever set after the start, and no event is made up.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class SprintReloadCheck {
    private static final String WORLD = "sprint-reload-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    /** Rounds in the magazine, one more is in the chamber, and loose rounds, more than both reloads need. */
    private static final int LOADED = 10, SPARE = 50, ALL = LOADED + 1 + SPARE;
    private static final int HELD = 0, EMPTY = 8, ROUNDS = 9;
    /** Ticks: calm before a way, unbroken sprint before it counts, ready before the shot, aimed after it. */
    private static final int CALM = 20, RUN = 20, STEADY = 10, AFTER = 20;
    /** Ticks into the reload: the aim key in one way, a refused shot in the other. Then until a reload has to begin, and to end. */
    private static final int EARLY = 5, BEGIN = 60, RELOAD = 300;
    /** Ticks for one other change, to become calm or drawn, and for the whole check. */
    private static final int LIMIT = 100, PATIENCE = 400, CLIENT = 20 * 60 * 6;

    private enum Stage { TITLE, RUNNING, CLOSING, CLOSED }

    private enum Step { JOINING, HOLSTER, DRAWING, CALMING, SPRINTING, RELOADING, RUNNING_ON, TO_AIM, FIRED, TO_SPRINT }

    /** Forward and sprint stay held in both. The aim key comes after the reload and a new sprint, or already during the reload. */
    private enum Way { AIM_AFTER, AIM_DURING }

    /** One side's player. */
    private record Side(boolean sprinting, float sprintTime, boolean aiming, float progress, boolean reloading) {
        private boolean stopped() { return !sprinting && sprintTime <= 0; }

        private boolean ready() { return stopped() && !reloading && aiming && progress >= 0.99F; }

        private boolean lowered() { return !aiming && progress <= 0.01F; }
    }

    /** The server's player after its tick. */
    private record There(int tick, Side side, String phase, int slot, List<ItemStack> items, long draw, long shoot, boolean bolting,
                         int draws, double cost, int sprintCm) {}

    /** What one way did. */
    private static final class Probe {
        private final StringBuilder trace = new StringBuilder();
        private final List<String> notes = new ArrayList<>(), phases = new ArrayList<>();
        private boolean ran, reloaded, ranOn, aimed, fired, stayed = true, resumed;
        /** Ticks of the reload, and how many of them each side sprinted or aimed. */
        private int ticks, sprintClient, sprintServer, aimClient, aimServer;
        private double cost;
        private int sprintCm;

        private boolean good() { return ran && reloaded && ranOn && aimed && fired && stayed && resumed; }
    }

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile There there;
    private static volatile boolean equipped, stopped;
    private static volatile int capacity;
    private static volatile long longestCoolDown;
    /** The first server tick in which rounds were missing or too many for longer than a moment. */
    private static volatile String lost;
    /** Pulls, fires, posts, reloads and finished reloads, first on the server, then on the client. Never reset. */
    private static final AtomicIntegerArray events = new AtomicIntegerArray(10);
    private static final AtomicInteger bullets = new AtomicInteger(), unready = new AtomicInteger();

    // Server thread
    private static long lastDraw;
    private static int draws, off;
    private static Item ammo;

    // Client thread
    private static Step step = Step.JOINING;
    private static int clientTicks, waited, calm, paid, reloads, finishedBefore, startedBefore, sinceTick, stepCm;
    private static long since;
    private static boolean asked, wantForward, wantSprint, wantAim;
    private static String reloadAnswer = "not asked";
    private static KeyMapping aim;
    private static Way way;
    private static Probe probe;
    private static Vec3 place = Vec3.ZERO;
    private static List<ItemStack> before = List.of();
    /** Since when each point has been true without a break: client ticks, milliseconds and server ticks after the step began. */
    private static final Map<String, String> marks = new LinkedHashMap<>();
    private static final Map<Way, Probe> done = new LinkedHashMap<>();
    private static final List<String> faults = new ArrayList<>(), findings = new ArrayList<>();

    private SprintReloadCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (stage == Stage.CLOSED || stage == Stage.CLOSING) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        if (stage == Stage.RUNNING) {
            play(mc);
            // Again in every tick, because Minecraft lets go of all keys when a screen opens.
            if (stage == Stage.RUNNING && way != null) keys(mc);
        } else if (mc.screen instanceof TitleScreen title) {
            for (var id : List.of("tacz", "neoforge"))
                log("mod {} version={}", id, ModList.get().getModContainerById(id).orElseThrow().getModInfo().getVersion());
            aim = aimKey(mc);
            require(!mc.options.toggleSprint().get(), "the sprint key switches instead of being held");
            create(mc, title);
        }
    }

    /** Before Minecraft and TaCZ read the keys. Asking right after setting them would prove nothing. */
    @SubscribeEvent
    public static void start(ClientTickEvent.Pre event) {
        if (stage != Stage.RUNNING || way == null) return;
        var options = Minecraft.getInstance().options;
        if (options.keyUp.isDown() != wantForward || options.keySprint.isDown() != wantSprint || aim.isDown() != wantAim)
            fault("a key was not as set, " + way + " " + step);
    }

    private static void keys(Minecraft mc) {
        mc.options.keyUp.setDown(wantForward);
        mc.options.keySprint.setDown(wantSprint);
        aim.setDown(wantAim);
    }

    private static void move(boolean on) {
        wantForward = wantSprint = on;
    }

    /** The registered mapping, wherever it is bound. Its setting is only read. */
    private static KeyMapping aimKey(Minecraft mc) {
        var found = new ArrayList<KeyMapping>();
        for (var each : mc.options.keyMappings) {
            var name = each.getName().toLowerCase(Locale.ROOT);
            if ((name + " " + each.getCategory().toLowerCase(Locale.ROOT)).contains("tacz")
                    && List.of(name.split("[^a-z]+")).contains("aim")) found.add(each);
        }
        require(found.size() == 1, "not one TaCZ aim key, " + found.stream().map(KeyMapping::getName).toList());
        return found.getFirst();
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
        var here = here(player);
        require(player.isAlive(), "the player died");
        waited++;
        if (way != null) {
            if (mc.screen != null) fault("a screen opened, " + mc.screen);
            if (step != Step.CALMING) probe.trace.append(letter(here)).append(letter(now.side)).append(' ');
        }
        switch (step) {
            case JOINING -> {
                if (!asked) {
                    asked = true;
                    var server = mc.getSingleplayerServer();
                    server.execute(() -> equip(server.getPlayerList().getPlayers().getFirst()));
                }
                patience(mc, player, here, now);
                if (!equipped || waited < 60 || mc.screen != null) return;
                next(Step.HOLSTER, player, now);
                select(mc, EMPTY);
            }
            case HOLSTER -> {
                patience(mc, player, here, now);
                if (!settled(agreed(player, now, EMPTY), CALM)) return;
                next(Step.DRAWING, player, now);
                select(mc, HELD);
            }
            case DRAWING -> {
                patience(mc, player, here, now);
                if (!settled(agreed(player, now, HELD) && now.draws > 0 && now.draw == 0 && !busy(here, now), STEADY)) return;
                before = now.items;
                begin(Way.AIM_AFTER, player, now);
            }
            case CALMING -> {
                boolean rest = here.stopped() && now.side.stopped() && here.lowered() && now.side.lowered() && now.shoot == 0
                        && now.draw == 0 && !busy(here, now) && player.onGround() && player.position().distanceTo(place) < 0.001;
                place = player.position();
                if (!settled(rest, CALM)) {
                    if (waited < PATIENCE) return;
                    fault("not calm, " + state(mc, player, here, now));
                    judge(mc, player, now);
                } else if (done.size() == Way.values().length) {
                    judge(mc, player, now);
                } else {
                    probe.cost = now.cost;
                    probe.sprintCm = now.sprintCm;
                    log("way {} begins, {}", way, state(mc, player, here, now));
                    move(true);
                    next(Step.SPRINTING, player, now);
                }
            }
            case SPRINTING -> {
                if (settled(here.sprinting && now.side.sprinting, RUN)) {
                    probe.ran = here.sprintTime > 0 && now.side.sprintTime > 0;
                    if (!probe.ran) probe.notes.add("TaCZ has no sprint time after " + RUN + " ticks of sprint");
                    end(player, now, here);
                    startedBefore = events.get(3);
                    finishedBefore = events.get(4);
                    reloads++;
                    next(Step.RELOADING, player, now);
                    IClientPlayerGunOperator.fromLocalPlayer(player).reload();
                } else if (waited >= LIMIT) {
                    giveUp("no steady sprint", mc, player, here, now);
                }
            }
            case RELOADING -> reloading(mc, player, here, now);
            case RUNNING_ON -> {
                // The movement keys were never let go, so the sprint has to come back by itself if the reload ended it.
                expect("sprint client", here.sprinting, now);
                expect("sprint server", now.side.sprinting, now);
                if (settled(here.sprinting && now.side.sprinting && here.lowered() && now.side.lowered(), RUN)) {
                    probe.ranOn = true;
                    end(player, now, here);
                    wantAim = true;
                    next(Step.TO_AIM, player, now);
                } else if (waited >= LIMIT) {
                    giveUp("no steady sprint after the reload", mc, player, here, now);
                }
            }
            case TO_AIM -> {
                expect("sprint off client", here.stopped(), now);
                expect("sprint off server", now.side.stopped(), now);
                expect("aim client", here.aiming, now);
                expect("aim server", now.side.aiming, now);
                boolean ready = here.ready() && now.side.ready();
                expect("ready", ready, now);
                if (settled(ready && now.shoot == 0 && !now.bolting, STEADY)) {
                    probe.aimed = true;
                    end(player, now, here);
                    var answer = shoot(player);
                    probe.fired = answer.equals("SUCCESS");
                    if (!probe.fired) probe.notes.add("TaCZ did not fire when ready, " + answer);
                    next(Step.FIRED, player, now);
                } else if (waited >= LIMIT) {
                    giveUp("not ready to fire aimed after the reload", mc, player, here, now);
                }
            }
            case FIRED -> {
                expect("cooldown over", now.shoot == 0, now);
                if (!here.ready() || !now.side.ready()) {
                    if (probe.stayed) probe.notes.add("aim or sprint changed after the shot, " + state(mc, player, here, now));
                    probe.stayed = false;
                }
                if (waited < AFTER || now.shoot != 0 && waited < LIMIT) return;
                if (now.shoot != 0) fault("the cooldown did not end, " + now.shoot);
                end(player, now, here);
                wantAim = false;
                next(Step.TO_SPRINT, player, now);
            }
            case TO_SPRINT -> {
                expect("lowered client", here.lowered(), now);
                expect("lowered server", now.side.lowered(), now);
                expect("sprint client", here.sprinting, now);
                expect("sprint server", now.side.sprinting, now);
                if (settled(here.sprinting && now.side.sprinting && here.lowered() && now.side.lowered(), RUN)) {
                    // Minecraft's own statistic also has to count it as a sprint, because its hunger follows from it.
                    probe.resumed = now.sprintCm - stepCm > 200;
                    if (!probe.resumed) probe.notes.add("sprint without way, " + (now.sprintCm - stepCm) + " cm");
                    end(player, now, here);
                    finish(player, now);
                } else if (waited >= LIMIT) {
                    giveUp("no steady sprint after aiming", mc, player, here, now);
                }
            }
        }
    }

    private static void reloading(Minecraft mc, LocalPlayer player, Side here, There now) {
        probe.ticks++;
        if (here.sprinting) probe.sprintClient++;
        if (now.side.sprinting) probe.sprintServer++;
        if (here.aiming) probe.aimClient++;
        if (now.side.aiming) probe.aimServer++;
        if (probe.phases.isEmpty() || !probe.phases.getLast().startsWith(now.phase + "@")) probe.phases.add(now.phase + "@" + waited);
        expect("reloading client", here.reloading, now);
        expect("reloading server", now.side.reloading, now);
        expect("sprint client", here.sprinting, now);
        expect("sprint server", now.side.sprinting, now);
        expect("aim client", here.aiming, now);
        expect("aim server", now.side.aiming, now);
        boolean inside = here.reloading && now.side.reloading;
        if (way == Way.AIM_DURING && waited >= EARLY && inside) wantAim = true;
        // Only in the other way, so that the refusal cannot disturb the measured return to the aim.
        if (way == Way.AIM_AFTER && waited >= EARLY && inside && reloadAnswer.equals("not asked")) reloadAnswer = shoot(player);
        if (!wantAim && (here.aiming || now.side.aiming)) fault("aimed without the key, " + way);

        if (events.get(3) == startedBefore && waited >= BEGIN) {
            giveUp("the reload is refused while sprinting", mc, player, here, now);
        } else if (events.get(4) > finishedBefore && !here.reloading && !now.side.reloading && agreed(player, now, HELD)) {
            int rounds = loaded(now.items.get(HELD)), loose = now.items.get(ROUNDS).getCount();
            probe.reloaded = rounds == capacity + 1 && loose == ALL - paid - rounds
                    && ItemStack.matches(now.items.get(ROUNDS), player.getInventory().getItem(ROUNDS));
            if (!probe.reloaded) probe.notes.add("wrong rounds after the reload, " + rounds + " loaded and " + loose + " loose");
            log("reload {} ticks={} phases={} sprint client={} server={} aim client={} server={} rounds={} loose={}", way, probe.ticks,
                    probe.phases, probe.sprintClient, probe.sprintServer, probe.aimClient, probe.aimServer, rounds, loose);
            end(player, now, here);
            if (way == Way.AIM_DURING) {
                // The key is already held. Nothing in between to run for.
                probe.ranOn = true;
                if (!wantAim) probe.notes.add("the reload was over before the aim key");
                wantAim = true;
                next(Step.TO_AIM, player, now);
            } else {
                next(Step.RUNNING_ON, player, now);
            }
        } else if (waited >= RELOAD) {
            giveUp("the reload did not end", mc, player, here, now);
        }
    }

    private static boolean busy(Side here, There now) {
        return here.reloading || now.side.reloading || now.bolting;
    }

    private static void begin(Way following, LocalPlayer player, There now) {
        way = following;
        probe = new Probe();
        next(Step.CALMING, player, now);
    }

    /** The way has failed, but its rounds and its hunger still count, and the next one gets a clean start. */
    private static void giveUp(String reason, Minecraft mc, LocalPlayer player, Side here, There now) {
        probe.notes.add(reason + ", " + state(mc, player, here, now));
        end(player, now, here);
        finish(player, now);
    }

    private static void finish(LocalPlayer player, There now) {
        // Minecraft charges 0.001 per cm of sprint and nothing for walking. The player is rested, so Afterfall adds nothing.
        double cost = now.cost - probe.cost, least = (now.sprintCm - probe.sprintCm) * 0.001;
        if (cost < least - 0.02) fault("too little hunger in " + way + ", " + cost + " instead of " + least);
        if (cost > least + 0.02) findings.add(way + " cost " + (cost - least) + " more hunger than Minecraft alone");
        log("way {} good={} ran={} reloaded={} ranOn={} aimed={} fired={} stayed={} resumed={} sprintCm={} hunger={} least={} notes={}", way,
                probe.good(), probe.ran, probe.reloaded, probe.ranOn, probe.aimed, probe.fired, probe.stayed, probe.resumed,
                now.sprintCm - probe.sprintCm, cost, least, probe.notes);
        log("trace {} {}", way, probe.trace);
        done.put(way, probe);
        move(false);
        wantAim = false;
        // After the last way only to become calm, so that nothing is still on its way at the end.
        if (way == Way.AIM_AFTER) begin(Way.AIM_DURING, player, now);
        else next(Step.CALMING, player, now);
    }

    private static String shoot(LocalPlayer player) {
        var answer = String.valueOf(IClientPlayerGunOperator.fromLocalPlayer(player).shoot());
        if (answer.equals("SUCCESS")) paid++;
        return answer;
    }

    /** All that has to be true at the end. Every failed point is named. */
    private static void judge(Minecraft mc, LocalPlayer player, There now) {
        move(false);
        wantAim = false;
        keys(mc);
        int started = events.get(3), finished = events.get(4), rounds = loaded(now.items.get(HELD));
        // One pull, fire and post on the server and one pull on the client for each paid shot. The rest of the client is only noted.
        for (int i : new int[] {0, 1, 2, 5}) check(events.get(i) == paid, "not " + paid + " whole shots, " + text());
        check(started == finished && started <= reloads, "not every reload began and ended once, " + text());
        check(bullets.get() == paid, "projectiles " + bullets.get() + " for " + paid + " shots");
        check(unready.get() == 0, "the server fired without aim, while sprinting or while reloading");
        check(lost == null, "rounds were not conserved, " + lost);
        check(rounds + now.items.get(ROUNDS).getCount() == ALL - paid, "wrong number of rounds, " + rounds + " loaded and "
                + now.items.get(ROUNDS).getCount() + " loose after " + paid + " shots");
        for (int i = 0; i < now.items.size(); i++) {
            check(ItemStack.matches(now.items.get(i), player.getInventory().getItem(i)), "client and server differ in slot " + i);
            if (i != HELD && i != ROUNDS) check(ItemStack.matches(now.items.get(i), before.get(i)), "slot " + i + " changed");
        }
        if (good(Way.AIM_AFTER)) check(reloadAnswer.equals("IS_RELOADING"), "a shot during the reload was answered with " + reloadAnswer);
        if (longestCoolDown == 0) findings.add("the cooldown was too short to be seen in any server tick");
        log("shots={} reloads={} whileReloading={} projectiles={} events={} rounds={} loose={} of {} capacity={} longestCoolDown={}ms", paid,
                finished, reloadAnswer, bullets.get(), text(), rounds, now.items.get(ROUNDS).getCount(), ALL, capacity, longestCoolDown);
        quit(mc);
    }

    private static boolean good(Way each) {
        return done.containsKey(each) && done.get(each).good();
    }

    /** The same calls as the pause menu. The second one returns when the server has saved and ended. */
    private static void quit(Minecraft mc) {
        stage = Stage.CLOSING;
        mc.level.disconnect();
        mc.disconnect(new TitleScreen());
        require(stopped, "the server did not end");
        check(bullets.get() <= paid, "another round flew while leaving");
        var works = done.keySet().stream().filter(SprintReloadCheck::good).toList();
        log("end good={} findings={} faults={}", works, findings, faults);
        log("{}", !faults.isEmpty() ? "FAILED"
                : works.size() == Way.values().length ? "PASS reloaded in a sprint, aimed, fired and sprinted again, in both ways"
                : works.isEmpty() ? "NEITHER way worked" : "ONLY " + works);
        stage = Stage.CLOSED;
        mc.stop();
    }

    private static void next(Step to, LocalPlayer player, There now) {
        waited = calm = 0;
        step = to;
        marks.clear();
        since = Util.getMillis();
        sinceTick = now.tick;
        stepCm = now.sprintCm;
        place = player.position();
    }

    /** The mark goes away again when the point stops being true, so it is the start of the unbroken time up to the end. */
    private static void expect(String name, boolean on, There now) {
        if (!on) marks.remove(name);
        else marks.putIfAbsent(name, waited + "t/" + (Util.getMillis() - since) + "ms/" + (now.tick - sinceTick) + "s");
    }

    private static void end(LocalPlayer player, There now, Side here) {
        log("timing {} {} {} blocks={} in {} ticks/{}ms, client {} server {}", way, step, marks, player.position().distanceTo(place), waited,
                Util.getMillis() - since, here, now.side);
    }

    private static boolean settled(boolean now, int ticks) {
        calm = now ? calm + 1 : 0;
        return calm >= ticks;
    }

    private static void patience(Minecraft mc, LocalPlayer player, Side here, There now) {
        require(waited < PATIENCE, "stuck, " + state(mc, player, here, now));
    }

    /** While reloading: with sprint, with aim, with neither. Otherwise as in the sprint to aim check. */
    private static char letter(Side side) {
        if (side.reloading) return side.sprinting ? 'R' : side.aiming ? 'q' : 'r';
        return side.sprinting ? side.aiming ? 'X' : 'S' : side.sprintTime > 0 ? side.aiming ? 't' : 's'
                : side.progress >= 0.99F ? 'A' : side.aiming || side.progress > 0.01F ? 'a' : '.';
    }

    /** Whether both sides hold this slot and exactly the same item. */
    private static boolean agreed(LocalPlayer player, There now, int slot) {
        return now.slot == slot && player.getInventory().selected == slot
                && ItemStack.matches(now.items.get(slot), player.getMainHandItem());
    }

    /** Magazine and chamber. */
    private static int loaded(ItemStack stack) {
        return stack.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : -1;
    }

    private static String text() {
        var all = new StringBuilder();
        for (int i = 0; i < events.length(); i++) all.append(i == 0 ? "" : "/").append(events.get(i));
        return all.toString();
    }

    private static String state(Minecraft mc, LocalPlayer player, Side here, There now) {
        return step + " after " + waited + ", client " + here + " slot " + player.getInventory().selected + " ground " + player.onGround()
                + " active " + mc.isWindowActive() + " screen " + mc.screen + ", server " + now.side + " " + now.phase + " slot " + now.slot
                + " draw " + now.draw + " draws " + now.draws + " shoot " + now.shoot + " bolting " + now.bolting + " events " + text();
    }

    private static void check(boolean ok, String reason) {
        if (!ok) fault(reason);
    }

    private static void fault(String reason) {
        if (!faults.contains(reason)) faults.add(reason);
    }

    /** The client's own aim, and the synchronised sprint time and reload that TaCZ's client asks before a shot. */
    private static Side here(LocalPlayer player) {
        var gun = IClientPlayerGunOperator.fromLocalPlayer(player);
        var operator = IGunOperator.fromLivingEntity(player);
        return new Side(player.isSprinting(), operator.getSynSprintTime(), gun.isAim(), gun.getClientAimingProgress(1),
                operator.getSynReloadState().getStateType().isReloading());
    }

    // Server thread

    private static void equip(ServerPlayer player) {
        require(player.server.isSingleplayer() && !player.server.isPublished(), "not a closed single-player world");
        require(AfterfallConfig.ALPHA1_OUTBREAK.get(), "Afterfall's hunger rules are off");
        var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
        capacity = data.getAmmoAmount();
        // Two reloads and one shot between them, and some rounds have to stay loose.
        require(capacity > LOADED && SPARE > capacity - LOADED + 1 && data.getFireModeSet().contains(FireMode.SEMI),
                GUN + " does not suit this check, " + capacity);
        times(data);
        var inventory = player.getInventory();
        inventory.setItem(HELD, GunItemBuilder.create().setId(GUN).setAmmoCount(LOADED).setAmmoInBarrel(true)
                .setFireMode(FireMode.SEMI).build().copy());
        inventory.setItem(EMPTY, ItemStack.EMPTY);
        var loose = AmmoItemBuilder.create().setId(data.getAmmoId()).setCount(SPARE).build().copy();
        require(loose.getCount() == SPARE && SPARE <= loose.getMaxStackSize(), "the loose rounds do not fit one slot");
        ammo = loose.getItem();
        inventory.setItem(ROUNDS, loose);
        equipped = true;
    }

    /** The gun's own times, to compare the measured ones with. Their names are not known for sure, so only for the log. */
    private static void times(Object data) {
        for (var method : data.getClass().getMethods()) {
            var name = method.getName().toLowerCase(Locale.ROOT);
            if (method.getParameterCount() != 0 || !name.startsWith("get")
                    || !name.contains("aim") && !name.contains("sprint") && !name.contains("reload")) continue;
            try {
                log("gun {}={}", method.getName(), method.invoke(data));
            } catch (ReflectiveOperationException e) {
                log("gun {} unreadable", method.getName());
            }
        }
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
        long draw = operator.getDataHolder().drawTimestamp, shoot = operator.getSynShootCoolDown();
        if (draw != lastDraw) draws++;
        lastDraw = draw;
        if (events.get(1) > 0 && shoot > longestCoolDown) longestCoolDown = shoot;
        var phase = operator.getSynReloadState().getStateType();
        var items = items(player.getInventory());
        if (equipped) count(items, server.getTickCount(), phase.toString());
        var food = player.getFoodData();
        there = new There(server.getTickCount(), new Side(player.isSprinting(), operator.getSynSprintTime(), operator.getSynIsAiming(),
                operator.getSynAimingProgress(), phase.isReloading()), phase.toString(), player.getInventory().selected, items,
                operator.getSynDrawCoolDown(), shoot, operator.getSynIsBolting(), draws,
                food.getExhaustionLevel() + 4 * (5 - food.getSaturationLevel() + 20 - food.getFoodLevel()),
                player.getStats().getValue(Stats.CUSTOM.get(Stats.SPRINT_ONE_CM)));
    }

    /** Every round, loaded, loose or fired, in every tick. Shot event and round may lie a tick apart, a third tick may not. */
    private static void count(List<ItemStack> items, int tick, String phase) {
        int loose = 0, gun = loaded(items.get(HELD)), fired = events.get(1);
        for (var stack : items) if (stack.is(ammo)) loose += stack.getCount();
        off = gun + loose + fired == ALL ? 0 : off + 1;
        if (off == 3 && lost == null)
            lost = gun + " loaded, " + loose + " loose and " + fired + " fired of " + ALL + " at tick " + tick + " in " + phase;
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

    // Observers. They only count what happens.

    @SubscribeEvent public static void pulled(GunShootEvent event) { count(0, event.getLogicalSide(), event.getShooter()); }

    @SubscribeEvent
    public static void fired(GunFireEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER && event.getShooter() instanceof Player player) {
            var operator = IGunOperator.fromLivingEntity(player);
            if (!operator.getSynIsAiming() || player.isSprinting() || operator.getSynSprintTime() > 0
                    || operator.getSynReloadState().getStateType().isReloading()) unready.incrementAndGet();
        }
        count(1, event.getLogicalSide(), event.getShooter());
    }

    @SubscribeEvent public static void posted(GunFirePostEvent event) { count(2, event.getLogicalSide(), event.getShooter()); }

    @SubscribeEvent public static void reloadStarted(GunReloadEvent event) { count(3, event.getLogicalSide(), event.getEntity()); }

    @SubscribeEvent public static void reloadEnded(GunFinishReloadEvent event) { count(4, event.getLogicalSide(), event.getEntity()); }

    @SubscribeEvent
    public static void joined(EntityJoinLevelEvent event) {
        if (stage == Stage.TITLE || event.getLevel().isClientSide() || !(event.getEntity() instanceof Projectile round)) return;
        var type = BuiltInRegistries.ENTITY_TYPE.getKey(round.getType());
        log("projectile {}", type);
        if (type.getNamespace().equals("tacz")) bullets.incrementAndGet();
    }

    private static void count(int what, LogicalSide side, LivingEntity who) {
        if (stage == Stage.RUNNING && who instanceof Player) events.incrementAndGet(side == LogicalSide.SERVER ? what : what + 5);
    }

    private static void log(String text, Object... with) {
        LogUtils.getLogger().info("AF5 sprint reload " + text, with);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 sprint reload at " + stage + ": " + reason);
    }
}
