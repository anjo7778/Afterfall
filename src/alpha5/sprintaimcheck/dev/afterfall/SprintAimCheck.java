package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunFirePostEvent;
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
 * Minecraft's ordinary sprint into TaCZ's aim and back, in a new single-player world, as a baseline before any sprint mod. Measures on
 * client and integrated server when the sprint ends, when TaCZ is ready and when the sprint is back. Only for a hosted runner.
 *
 * <p>The only input are three {@link KeyMapping}s set inside this client: Minecraft's forward and sprint keys and TaCZ's aim key, as
 * proven in AD3. Shots are TaCZ's public client method. Neither sprint nor aim is ever set, and no event is made up.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class SprintAimCheck {
    private static final String WORLD = "sprint-aim-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    /** Rounds in the magazine, one more is in the chamber, and loose rounds that nobody may touch. */
    private static final int LOADED = 10, SPARE = 9;
    private static final int HELD = 0, EMPTY = 8, ROUNDS = 9;
    /** Ticks: calm before a way, unbroken sprint before it counts, ready before the shot, aimed after it. */
    private static final int CALM = 20, RUN = 20, STEADY = 10, AFTER = 20;
    /** Ticks for one change, to become calm or drawn, and for the whole check. */
    private static final int LIMIT = 100, PATIENCE = 400, CLIENT = 20 * 60 * 6;

    private enum Stage { TITLE, RUNNING, CLOSING, CLOSED }

    private enum Step { JOINING, HOLSTER, DRAWING, CALMING, SPRINTING, TO_AIM, FIRED, TO_SPRINT }

    /** Aim while the movement keys stay down, or let go of one before the other. The second shows what a player can always do. */
    private enum Way { OVERLAP, APART }

    /** One side's player. The sprint time is TaCZ's own, which blocks a shot. */
    private record Side(boolean sprinting, float sprintTime, boolean aiming, float progress) {
        private boolean stopped() { return !sprinting && sprintTime <= 0; }

        private boolean ready() { return stopped() && aiming && progress >= 0.99F; }

        private boolean lowered() { return !aiming && progress <= 0.01F; }
    }

    /** The server's player after its tick. */
    private record There(int tick, Side side, int slot, List<ItemStack> items, long draw, long shoot, boolean busy, int draws,
                         double cost, int sprintCm) {}

    /** What one way did. */
    private static final class Probe {
        private final StringBuilder trace = new StringBuilder();
        private final List<String> notes = new ArrayList<>();
        private boolean ran, aimed, fired, stayed = true, resumed;
        private double cost;
        private int sprintCm;

        private boolean good() { return ran && aimed && fired && stayed && resumed; }
    }

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile There there;
    private static volatile boolean equipped, stopped;
    private static volatile long longestCoolDown;
    /** Pulls, fires and posts, first on the server, then on the client. Never reset, so that no other shot is missed. */
    private static final AtomicIntegerArray events = new AtomicIntegerArray(6);
    private static final AtomicInteger bullets = new AtomicInteger(), unready = new AtomicInteger();

    // Server thread
    private static long lastDraw;
    private static int draws;

    // Client thread
    private static Step step = Step.JOINING;
    private static int clientTicks, waited, calm, paid, sinceTick, stepCm;
    private static long since;
    private static boolean asked, wantForward, wantSprint, wantAim;
    private static String sprintAnswer = "not asked";
    private static KeyMapping aim;
    private static Way way;
    private static Probe probe;
    private static Vec3 place = Vec3.ZERO;
    private static List<ItemStack> before = List.of();
    /** Since when each point has been true without a break: client ticks, milliseconds and server ticks after the step began. */
    private static final Map<String, String> marks = new LinkedHashMap<>();
    private static final Map<Way, Probe> done = new LinkedHashMap<>();
    private static final List<String> faults = new ArrayList<>(), findings = new ArrayList<>();

    private SprintAimCheck() {}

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
                if (!settled(agreed(player, now, HELD) && now.draws > 0 && now.draw == 0 && !now.busy, STEADY)) return;
                before = now.items;
                begin(Way.OVERLAP, player, now);
            }
            case CALMING -> {
                boolean rest = here.stopped() && now.side.stopped() && here.lowered() && now.side.lowered() && now.shoot == 0
                        && now.draw == 0 && !now.busy && player.onGround() && player.position().distanceTo(place) < 0.001;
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
                expect("sprint client", here.sprinting, now);
                expect("sprint server", now.side.sprinting, now);
                if (here.aiming || now.side.aiming) fault("aimed without the key, " + way);
                if (settled(here.sprinting && now.side.sprinting, RUN)) {
                    probe.ran = here.sprintTime > 0 && now.side.sprintTime > 0;
                    if (!probe.ran) probe.notes.add("TaCZ has no sprint time after " + RUN + " ticks of sprint");
                    end(player, now, here);
                    if (way == Way.OVERLAP) {
                        wantAim = true;
                    } else {
                        // Only here, so that the refusal cannot disturb the measured end of the sprint in the other way.
                        sprintAnswer = shoot(player);
                        move(false);
                    }
                    next(Step.TO_AIM, player, now);
                } else if (waited >= LIMIT) {
                    giveUp("no steady sprint", mc, player, here, now);
                }
            }
            case TO_AIM -> {
                // Apart: the aim key only when both sides have stopped and TaCZ's sprint time is over.
                if (here.stopped() && now.side.stopped()) wantAim = true;
                expect("aim key", wantAim, now);
                expect("sprint off client", !here.sprinting, now);
                expect("sprint off server", !now.side.sprinting, now);
                expect("sprint time over client", here.sprintTime <= 0, now);
                expect("sprint time over server", now.side.sprintTime <= 0, now);
                expect("aim client", here.aiming, now);
                expect("aim server", now.side.aiming, now);
                expect("full client", here.progress >= 0.99F, now);
                expect("full server", now.side.progress >= 0.99F, now);
                boolean ready = here.ready() && now.side.ready();
                expect("ready", ready, now);
                if (settled(ready && now.shoot == 0, STEADY)) {
                    probe.aimed = true;
                    end(player, now, here);
                    var answer = shoot(player);
                    probe.fired = answer.equals("SUCCESS");
                    if (!probe.fired) probe.notes.add("TaCZ did not fire when ready, " + answer);
                    next(Step.FIRED, player, now);
                } else if (waited >= LIMIT) {
                    giveUp("not ready to fire aimed", mc, player, here, now);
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
                // Apart: the movement keys only when both sides have lowered the gun.
                if (here.lowered() && now.side.lowered()) move(true);
                expect("move keys", wantForward, now);
                expect("aim off client", !here.aiming, now);
                expect("aim off server", !now.side.aiming, now);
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
        log("way {} good={} ran={} aimed={} fired={} stayed={} resumed={} sprintCm={} hunger={} least={} notes={}", way, probe.good(),
                probe.ran, probe.aimed, probe.fired, probe.stayed, probe.resumed, now.sprintCm - probe.sprintCm, cost, least, probe.notes);
        log("trace {} {}", way, probe.trace);
        done.put(way, probe);
        move(false);
        wantAim = false;
        // After the last way only to become calm, so that nothing is still on its way at the end.
        if (way == Way.OVERLAP) begin(Way.APART, player, now);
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
        // One pull, fire and post on the server and one pull on the client for each paid shot. The rest of the client is only noted.
        check(text().startsWith((paid + "/").repeat(4)), "not " + paid + " whole shots, " + text());
        check(bullets.get() == paid, "projectiles " + bullets.get() + " for " + paid + " shots");
        check(unready.get() == 0, "the server fired without aim or while sprinting");
        check(loaded(before.get(HELD)) == LOADED + 1 && loaded(now.items.get(HELD)) == LOADED + 1 - paid,
                "wrong number of rounds in the gun");
        for (int i = 0; i < now.items.size(); i++) {
            check(ItemStack.matches(now.items.get(i), player.getInventory().getItem(i)), "client and server differ in slot " + i);
            if (i != HELD) check(ItemStack.matches(now.items.get(i), before.get(i)), "slot " + i + " changed");
        }
        if (good(Way.APART)) check(sprintAnswer.equals("IS_SPRINTING"), "a shot while sprinting was answered with " + sprintAnswer);
        if (longestCoolDown == 0) findings.add("the cooldown was too short to be seen in any server tick");
        log("shots={} whileSprinting={} projectiles={} events={} rounds={} to {} spare={} longestCoolDown={}ms", paid, sprintAnswer,
                bullets.get(), text(), loaded(before.get(HELD)), loaded(now.items.get(HELD)), now.items.get(ROUNDS).getCount(),
                longestCoolDown);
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
        boolean overlap = good(Way.OVERLAP), apart = good(Way.APART);
        log("end good={} findings={} faults={}", done.keySet().stream().filter(SprintAimCheck::good).toList(), findings, faults);
        log("{}", !faults.isEmpty() ? "FAILED"
                : overlap && apart ? "PASS sprint to aim and back, with the keys held together and one after the other"
                : apart ? "ONLY APART works when one key is let go before the other, not with the keys held together"
                : overlap ? "ONLY OVERLAP works with the keys held together, not one after the other"
                : "NO HANDOFF in either way");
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
        log("timing {} {} {} blocks={} in {} ticks, client {} server {}", way, step, marks, player.position().distanceTo(place), waited,
                here, now.side);
    }

    private static boolean settled(boolean now, int ticks) {
        calm = now ? calm + 1 : 0;
        return calm >= ticks;
    }

    private static void patience(Minecraft mc, LocalPlayer player, Side here, There now) {
        require(waited < PATIENCE, "stuck, " + state(mc, player, here, now));
    }

    /** Sprint and aim together, sprint, sprint time left, fully aimed, partly aimed, none of it. */
    private static char letter(Side side) {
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
                + " active " + mc.isWindowActive() + " grabbed " + mc.mouseHandler.isMouseGrabbed() + " screen " + mc.screen
                + ", server " + now.side + " slot " + now.slot + " draw " + now.draw + " draws " + now.draws + " shoot " + now.shoot
                + " busy " + now.busy;
    }

    private static void check(boolean ok, String reason) {
        if (!ok) fault(reason);
    }

    private static void fault(String reason) {
        if (!faults.contains(reason)) faults.add(reason);
    }

    /** The client's own aim, and the synchronised sprint time that TaCZ's client asks before a shot. */
    private static Side here(LocalPlayer player) {
        var gun = IClientPlayerGunOperator.fromLocalPlayer(player);
        return new Side(player.isSprinting(), IGunOperator.fromLivingEntity(player).getSynSprintTime(), gun.isAim(),
                gun.getClientAimingProgress(1));
    }

    // Server thread

    private static void equip(ServerPlayer player) {
        require(player.server.isSingleplayer() && !player.server.isPublished(), "not a closed single-player world");
        require(AfterfallConfig.ALPHA1_OUTBREAK.get(), "Afterfall's hunger rules are off");
        var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
        require(data.getAmmoAmount() >= LOADED && data.getFireModeSet().contains(FireMode.SEMI), GUN + " does not suit this check");
        times(data);
        var inventory = player.getInventory();
        inventory.setItem(HELD, GunItemBuilder.create().setId(GUN).setAmmoCount(LOADED).setAmmoInBarrel(true)
                .setFireMode(FireMode.SEMI).build().copy());
        inventory.setItem(EMPTY, ItemStack.EMPTY);
        inventory.setItem(ROUNDS, AmmoItemBuilder.create().setId(data.getAmmoId()).setCount(SPARE).build().copy());
        equipped = true;
    }

    /** The gun's own times, to compare the measured ones with. Their names are not known for sure, so only for the log. */
    private static void times(Object data) {
        for (var method : data.getClass().getMethods()) {
            var name = method.getName().toLowerCase(Locale.ROOT);
            if (method.getParameterCount() != 0 || !name.startsWith("get") || !name.contains("aim") && !name.contains("sprint")) continue;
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
        var food = player.getFoodData();
        there = new There(server.getTickCount(), new Side(player.isSprinting(), operator.getSynSprintTime(), operator.getSynIsAiming(),
                operator.getSynAimingProgress()), player.getInventory().selected, items(player.getInventory()),
                operator.getSynDrawCoolDown(), shoot, operator.getSynReloadState().getStateType().isReloading()
                || operator.getSynIsBolting(), draws,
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

    // Observers. They only count what happens.

    @SubscribeEvent public static void pulled(GunShootEvent event) { count(0, event.getLogicalSide(), event.getShooter()); }

    @SubscribeEvent
    public static void fired(GunFireEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER && event.getShooter() instanceof Player player) {
            var operator = IGunOperator.fromLivingEntity(player);
            if (!operator.getSynIsAiming() || player.isSprinting() || operator.getSynSprintTime() > 0) unready.incrementAndGet();
        }
        count(1, event.getLogicalSide(), event.getShooter());
    }

    @SubscribeEvent public static void posted(GunFirePostEvent event) { count(2, event.getLogicalSide(), event.getShooter()); }

    @SubscribeEvent
    public static void joined(EntityJoinLevelEvent event) {
        if (stage == Stage.TITLE || event.getLevel().isClientSide() || !(event.getEntity() instanceof Projectile round)) return;
        var type = BuiltInRegistries.ENTITY_TYPE.getKey(round.getType());
        log("projectile {}", type);
        if (type.getNamespace().equals("tacz")) bullets.incrementAndGet();
    }

    private static void count(int what, LogicalSide side, LivingEntity shooter) {
        if (stage == Stage.RUNNING && shooter instanceof Player) events.incrementAndGet(side == LogicalSide.SERVER ? what : what + 3);
    }

    private static void log(String text, Object... with) {
        LogUtils.getLogger().info("AF5 sprint aim " + text, with);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 sprint aim at " + stage + ": " + reason);
    }
}
