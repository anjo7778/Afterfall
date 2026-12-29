package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.api.item.gun.FireMode;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * ParCool's crawl next to TaCZ under a ceiling one block high, in a new single-player world: in, the key let go inside, out, and normal
 * walking on flat ground, with an empty hand and with a real gun. At the end TaCZ's own aim and one shot. Only for a hosted runner.
 *
 * <p>Needs the two settings the script writes: ParCool's crawl without learning, and TaCZ's own prone without a key. The only input are
 * registered mappings, set inside this client. No key event is made up, nothing goes through the operating system, and no pose is set.
 * What ParCool does is read by the {@link ProneRival} of row TP1.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class LowClearCheck {
    private static final String WORLD = "low-clear-" + UUID.randomUUID(), CRAWL_KEY = "key.parcool.crawl",
            PRONE_KEY = "key.tacz.crawl.desc", CRAWL = "CRAWL";
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final int LOADED = 10, HELD = 0, EMPTY = 8;
    /** Ticks: unbroken before a change counts, calm between ways, a short disagreement of the two sides. */
    private static final int STEADY = 10, CALM = 20, LAG = 2;
    /** Ticks for one change, for the way through, to become calm, and for the whole check. */
    private static final int LIMIT = 60, THROUGH = 300, RECOVER = 400, CLIENT = 20 * 60 * 8;
    /** Blocks of the ceiling along the way, and half the width of a player. */
    private static final int CEILING = 7;
    private static final double HALF = 0.3;

    private enum Stage { TITLE, RUNNING, CLOSING, CLOSED }

    private enum Step { JOINING, RESTING, ACTING }

    /** The key is let go under the ceiling, or only outside. The shot comes last, because its recoil turns the player a little. */
    private enum Way {
        HAND_RELEASE, GUN_THROUGH, GUN_RELEASE;

        private int slot() { return this == HAND_RELEASE ? EMPTY : HELD; }
    }

    /** One side's player. Blocked means that the body is inside a block, choking that the eyes are. */
    private record Side(Pose pose, Pose forced, float height, boolean ground, boolean sprinting, float sprintTime, boolean aiming,
                        float progress, boolean prone, boolean blocked, boolean choking, Set<String> doing, Vec3 place) {
        private boolean low() { return pose == Pose.SWIMMING && height < 1; }

        private boolean crawling() { return low() && doing.contains(CRAWL); }

        private boolean up() { return pose == Pose.STANDING && height > 1.7F && ground && !doing.contains(CRAWL); }

        private boolean ready() { return aiming && progress >= 0.99F && sprintTime <= 0; }

        private boolean lowered() { return !aiming && progress <= 0.01F; }
    }

    /** The server's player after its tick. */
    private record There(Side side, int slot, List<ItemStack> items, long draw, long shoot, boolean busy, int draws, double cost,
                         int sprintCm, float health) {}

    /** One step of a way. Done has to hold for some ticks, always from the first to the last one. */
    private record Phase(String name, Runnable start, BooleanSupplier done, int steady, int limit, BooleanSupplier always, Runnable end) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile There there;
    private static volatile boolean equipped, stopped;
    /** Where the ceiling of the running way begins, set after it has been built. */
    private static volatile BlockPos ceiling;
    private static final AtomicInteger fired = new AtomicInteger();
    /** Every tick in which a side was in a block or in TaCZ's prone. None is allowed, not even one. */
    private static final Set<String> wrong = new ConcurrentSkipListSet<>();

    // Server thread
    private static long lastDraw;
    private static int draws;

    // Client thread
    private static Step step = Step.JOINING;
    private static int clientTicks, waited, calm, broken, paid, index;
    private static boolean asked, stuck, wantForward, wantCrawl, wantAim;
    private static KeyMapping crawl, aim;
    private static Way way;
    private static List<Phase> phases = List.of();
    private static Side here;
    private static There now, first;
    private static Vec3 fromHere = Vec3.ZERO, fromThere = Vec3.ZERO;
    private static final StringBuilder trace = new StringBuilder();
    private static final List<String> notes = new ArrayList<>(), faults = new ArrayList<>(), findings = new ArrayList<>();
    private static final Map<Way, Boolean> done = new EnumMap<>(Way.class);
    /** For how many ticks without a break ParCool has done something else than the crawl while the player was low. */
    private static final Map<String, Integer> beside = new TreeMap<>();

    private LowClearCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (stage == Stage.CLOSED || stage == Stage.CLOSING) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        if (stage == Stage.RUNNING) {
            play(mc);
            if (stage == Stage.RUNNING) keys(mc);
        } else if (mc.screen instanceof TitleScreen title) {
            for (var id : List.of("tacz", "parcool", "neoforge"))
                log("mod {} version={}", id, ModList.get().getModContainerById(id).orElseThrow().getModInfo().getVersion());
            crawl = key(mc, CRAWL_KEY);
            aim = aimKey(mc);
            require(!crawl.isUnbound(), "ParCool's crawl has no key");
            require(key(mc, PRONE_KEY).isUnbound(), "TaCZ's own prone still has a key");
            log("key {} on {} shared with {}", CRAWL_KEY, crawl.saveString(), Arrays.stream(mc.options.keyMappings)
                    .filter(each -> each != crawl && each.getKey().equals(crawl.getKey())).map(KeyMapping::getName).toList());
            create(mc, title);
        }
    }

    // Keys

    private static KeyMapping key(Minecraft mc, String name) {
        for (var each : mc.options.keyMappings) if (each.getName().equals(name)) return each;
        throw new IllegalStateException("AF5 clear: no key " + name);
    }

    /** As in the passed row SA2. */
    private static KeyMapping aimKey(Minecraft mc) {
        var found = Arrays.stream(mc.options.keyMappings).filter(each -> {
            var name = each.getName().toLowerCase(Locale.ROOT);
            return (name + " " + each.getCategory().toLowerCase(Locale.ROOT)).contains("tacz")
                    && List.of(name.split("[^a-z]+")).contains("aim");
        }).toList();
        require(found.size() == 1, "not one TaCZ aim key, " + found.stream().map(KeyMapping::getName).toList());
        return found.getFirst();
    }

    /** Before Minecraft and the mods read the keys. */
    @SubscribeEvent
    public static void start(ClientTickEvent.Pre event) {
        if (stage != Stage.RUNNING || step != Step.ACTING) return;
        if (Minecraft.getInstance().options.keyUp.isDown() != wantForward || crawl.isDown() != wantCrawl || aim.isDown() != wantAim)
            fault("a key was not as set, " + way);
    }

    /** Again in every tick, because Minecraft lets go of all keys when a screen opens. */
    private static void keys(Minecraft mc) {
        mc.options.keyUp.setDown(wantForward);
        aim.setDown(wantAim);
        // The whole button, so that every mapping on it hears it as in play.
        KeyMapping.set(crawl.getKey(), wantCrawl);
    }

    private static void press() {
        wantCrawl = true;
        KeyMapping.click(crawl.getKey());
    }

    // Course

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
        now = there;
        if (player == null || mc.gameMode == null || now == null) return;
        require(player.isAlive(), "the player died");
        var gun = IClientPlayerGunOperator.fromLocalPlayer(player);
        here = side(player, gun.isAim(), gun.getClientAimingProgress(1), clientProne(gun));
        waited++;
        if (step != Step.JOINING) {
            if (mc.screen != null) fault("a screen opened, " + mc.screen);
            strict("client", here);
        }
        switch (step) {
            case JOINING -> {
                if (!asked) {
                    asked = true;
                    var server = mc.getSingleplayerServer();
                    server.execute(() -> equip(server.getPlayerList().getPlayers().getFirst()));
                }
                require(waited < RECOVER, "stuck while joining, screen " + mc.screen);
                if (!equipped || waited < 60 || mc.screen != null) return;
                first = now;
                rest(mc, Way.HAND_RELEASE);
            }
            case RESTING -> {
                if (!notes.isEmpty()) {
                    if (!settled(both(Side::up), CALM) && waited < RECOVER) return;
                    // Low under the ceiling is right, low with room above is not.
                    stuck = !both(Side::up) && !covered();
                    judge(mc, player);
                    return;
                }
                boolean ready = both(Side::up) && both(Side::lowered) && both(side -> !side.sprinting) && now.shoot == 0
                        && holds(player, way.slot()) && (way.slot() == EMPTY || now.draws > 0 && now.draw == 0 && !now.busy);
                if (settled(ready, CALM)) {
                    if (done.size() == Way.values().length) {
                        judge(mc, player);
                        return;
                    }
                    phases = phases(mc, way);
                    notes.clear();
                    beside.clear();
                    trace.setLength(0);
                    ceiling = null;
                    log("way {} begins, {}", way, state(player));
                    begin(0);
                } else if (waited >= RECOVER) {
                    stuck = !both(Side::up);
                    if (!stuck) fault("not calm before or after " + way + ", " + state(player));
                    judge(mc, player);
                }
            }
            case ACTING -> act(mc, player);
        }
    }

    /** After the last way once more with the same slot, so that a player who stays low at the end is noticed. */
    private static void rest(Minecraft mc, Way following) {
        wantForward = wantCrawl = wantAim = false;
        // No later way may find a click that nobody has taken.
        for (var each : mc.options.keyMappings) if (each.getKey().equals(crawl.getKey())) while (each.consumeClick()) { }
        if (way == null || way.slot() != following.slot()) select(mc, following.slot());
        way = following;
        next(Step.RESTING);
    }

    private static void begin(int phase) {
        index = phase;
        next(Step.ACTING);
        trace.append(' ').append(phases.get(phase).name).append(':');
        phases.get(phase).start.run();
    }

    private static void act(Minecraft mc, LocalPlayer player) {
        watch();
        var phase = phases.get(index);
        broken = phase.always.getAsBoolean() ? 0 : broken + 1;
        if (broken > LAG) {
            notes.add(phase.name + " did not hold after " + waited + ", " + state(player));
        } else if (settled(phase.done.getAsBoolean(), phase.steady)) {
            phase.end.run();
            log("phase {} {} ticks={} blocks={} client={} server={}", way, phase.name, waited, moved(), here, now.side);
            if (index + 1 < phases.size()) {
                begin(index + 1);
                return;
            }
        } else if (waited >= phase.limit) {
            notes.add(phase.name + " not reached, " + state(player));
        } else {
            return;
        }
        done.put(way, notes.isEmpty());
        log("way {} good={} notes={}", way, notes.isEmpty(), notes);
        log("trace {}{}", way, trace);
        if (!notes.isEmpty()) {
            // Nothing after that would be a clean test, so the other ways count as not run. First let go and see whether the player gets up.
            wantForward = wantCrawl = wantAim = false;
            next(Step.RESTING);
            return;
        }
        int following = way.ordinal() + 1;
        rest(mc, following < Way.values().length ? Way.values()[following] : way);
    }

    // The ways

    private static List<Phase> phases(Minecraft mc, Way way) {
        var all = new ArrayList<Phase>();
        all.add(free("build", () -> build(mc), () -> ceiling != null && mc.level.getBlockState(ceiling).is(Blocks.SMOOTH_STONE)
                && mc.level.getBlockState(ceiling.south(CEILING - 1)).is(Blocks.SMOOTH_STONE), 100, () -> {}));
        // The control: nobody gets in standing.
        all.add(new Phase("blocked", () -> wantForward = true, () -> waited >= 60, 1, 80, () -> both(Side::up), () -> {
            wantForward = false;
            note(moved() > 1 && both(side -> side.place.z < ceiling.getZ()), "the ceiling does not stop a standing player");
        }));
        all.add(free("down", LowClearCheck::press, () -> both(Side::crawling), LIMIT, () -> {}));
        all.add(new Phase("enter", () -> wantForward = true, () -> both(side -> side.place.z > ceiling.getZ() + 3), 1, THROUGH,
                () -> both(Side::crawling), () -> wantForward = false));
        if (way == Way.GUN_THROUGH) {
            all.add(new Phase("leave", () -> wantForward = true, () -> both(side -> side.place.z > end() + 1), 1, THROUGH,
                    () -> both(Side::crawling), () -> wantForward = wantCrawl = false));
        } else {
            // There is no room to stand. Whoever keeps the player low, low it has to be.
            all.add(new Phase("let go inside", () -> wantCrawl = false, () -> waited >= 40, 1, 60, () -> both(Side::low),
                    () -> findings.add(way + " let go inside: ParCool does " + here.doing + "/" + now.side.doing + ", forced pose "
                            + here.forced + "/" + now.side.forced)));
            all.add(new Phase("leave", () -> wantForward = true, () -> both(side -> side.place.z > end() + 1), 1, THROUGH,
                    () -> both(side -> side.low() || side.place.z > end() + HALF - 0.05), () -> wantForward = false));
        }
        all.add(free("stand", () -> {}, () -> both(Side::up), LIMIT, () -> {
            if (here.forced != null || now.side.forced != null)
                findings.add(way + " leaves a forced pose, " + here.forced + "/" + now.side.forced);
        }));
        all.add(new Phase("walk", () -> wantForward = true, () -> waited >= 20, 1, 40, () -> both(Side::up), () -> {
            wantForward = false;
            note(moved() > 2, "does not walk normally outside");
        }));
        if (way == Way.GUN_RELEASE) {
            all.add(free("aim", () -> wantAim = true, () -> both(Side::up) && both(Side::ready) && now.shoot == 0, 100, () -> {
                var answer = String.valueOf(IClientPlayerGunOperator.fromLocalPlayer(mc.player).shoot());
                if (answer.equals("SUCCESS")) paid++;
                note(answer.equals("SUCCESS"), "no shot after the crawl, " + answer);
            }));
            all.add(new Phase("shot", () -> {}, () -> waited >= 20 && now.shoot == 0, 1, 100, () -> both(Side::ready), () -> wantAim = false));
            all.add(free("lower", () -> {}, () -> both(Side::lowered), LIMIT, () -> {}));
        }
        return all;
    }

    private static Phase free(String name, Runnable start, BooleanSupplier until, int limit, Runnable end) {
        return new Phase(name, start, until, STEADY, limit, () -> true, end);
    }

    private static boolean both(Predicate<Side> what) {
        return what.test(here) && what.test(now.side);
    }

    private static void note(boolean ok, String text) {
        if (!ok) notes.add(text);
    }

    private static double end() {
        return ceiling.getZ() + CEILING;
    }

    /** Whether a side is still under the ceiling, where staying low is right. */
    private static boolean covered() {
        return ceiling != null && !both(side -> side.place.z > end() + HALF || side.place.z < ceiling.getZ() - HALF);
    }

    /** The shorter way of the two sides since the phase began. */
    private static double moved() {
        return Math.min(here.place.subtract(fromHere).horizontalDistance(), now.side.place.subtract(fromThere).horizontalDistance());
    }

    /** Both crawl, both low without ParCool, client only, server only, up. */
    private static void watch() {
        boolean c = here.low(), s = now.side.low();
        trace.append(both(Side::crawling) ? 'B' : c && s ? 'l' : c ? 'c' : s ? 's' : '.');
        if (!c && !s) {
            beside.clear();
            return;
        }
        var others = new TreeMap<String, Integer>();
        for (var side : List.of(here, now.side)) for (var each : side.doing) if (!each.equals(CRAWL)) others.put(each, 1);
        beside.keySet().retainAll(others.keySet());
        others.keySet().forEach(each -> {
            // One press, one action. A short rest of an earlier one is allowed.
            if (beside.merge(each, 1, Integer::sum) == STEADY + 1) notes.add("ParCool also does " + each);
        });
    }

    /** On the side's own thread, in every tick. Each side's body and place belong to the same moment, so no lag is excused. */
    private static void strict(String name, Side side) {
        if (side.blocked) wrong.add(name + " in a block");
        if (side.choking) wrong.add(name + " suffocates");
        if (side.prone) wrong.add(name + " in TaCZ's own prone");
    }

    // The end

    private static void judge(Minecraft mc, LocalPlayer player) {
        wantForward = wantCrawl = wantAim = false;
        keys(mc);
        wrong.forEach(LowClearCheck::fault);
        check(now.health >= first.health, "the player was hurt, " + now.health);
        check(fired.get() == paid, fired.get() + " rounds fired for " + paid + " shots");
        check(loaded(first.items.get(HELD)) == LOADED + 1 && loaded(now.items.get(HELD)) == LOADED + 1 - paid, "wrong number of rounds");
        for (int i = 0; i < now.items.size(); i++) {
            check(ItemStack.matches(now.items.get(i), player.getInventory().getItem(i)), "client and server differ in slot " + i);
            if (i != HELD) check(ItemStack.matches(now.items.get(i), first.items.get(i)), "slot " + i + " changed");
        }
        // Minecraft charges 0.001 per cm of sprint and nothing for walking or crawling.
        double cost = now.cost - first.cost, least = (now.sprintCm - first.sprintCm) * 0.001;
        check(cost >= least - 0.02, "too little hunger, " + cost + " instead of " + least);
        if (cost > least + 0.02) findings.add("cost " + (cost - least) + " more hunger than Minecraft alone");
        log("shots={} hunger={} least={} health={} unreadable={} last {}", paid, cost, least, now.health, ProneRival.unreadable(), state(player));
        quit(mc);
    }

    /** The same calls as the pause menu. The second one returns when the server has saved and ended. */
    private static void quit(Minecraft mc) {
        stage = Stage.CLOSING;
        mc.level.disconnect();
        mc.disconnect(new TitleScreen());
        require(stopped, "the server did not end");
        boolean all = done.size() == Way.values().length && !done.containsValue(false);
        log("end ways={} findings={} faults={}", done, findings, faults);
        log("{}", stuck ? "STUCK the player stays low where there is room"
                : !faults.isEmpty() ? "FAILED"
                : !all ? "NOT CLEAR see ways"
                : "PASS crawled under the ceiling, stayed low inside and walked on outside, with and without a gun");
        stage = Stage.CLOSED;
        mc.stop();
    }

    // Help

    private static void next(Step to) {
        waited = calm = broken = 0;
        step = to;
        fromHere = here.place;
        fromThere = now.side.place;
    }

    private static boolean settled(boolean on, int ticks) {
        calm = on ? calm + 1 : 0;
        return calm >= ticks;
    }

    /** Whether both sides hold this slot and exactly the same item. */
    private static boolean holds(LocalPlayer player, int slot) {
        return now.slot == slot && player.getInventory().selected == slot
                && ItemStack.matches(now.items.get(slot), player.getMainHandItem());
    }

    /** Magazine and chamber. */
    private static int loaded(ItemStack stack) {
        return stack.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : -1;
    }

    private static String state(LocalPlayer player) {
        return step + " after " + waited + ", client " + here + " slot " + player.getInventory().selected + ", server " + now.side + " slot "
                + now.slot + " draw " + now.draw + " draws " + now.draws + " shoot " + now.shoot + " busy " + now.busy + " ceiling " + ceiling;
    }

    private static void check(boolean ok, String reason) {
        if (!ok) fault(reason);
    }

    private static void fault(String reason) {
        if (!faults.contains(reason)) faults.add(reason);
    }

    // Reading, each side on its own thread

    private static Side side(Player player, boolean aiming, float progress, boolean prone) {
        // A little smaller, because a body that only touches a block is not inside it.
        boolean blocked = !player.level().noCollision(player, player.getBoundingBox().deflate(1.0E-4));
        return new Side(player.getPose(), player.getForcedPose(), player.getBbHeight(), player.onGround(), player.isSprinting(),
                IGunOperator.fromLivingEntity(player).getSynSprintTime(), aiming, progress, prone, blocked, player.isInWall(),
                ProneRival.doing(player), player.position());
    }

    /** A public question of TaCZ's client operator. Its name is not known here for sure. Without one the answer is no. */
    private static boolean clientProne(IClientPlayerGunOperator gun) {
        try {
            for (var each : IClientPlayerGunOperator.class.getMethods())
                if (each.getParameterCount() == 0 && each.getReturnType() == boolean.class
                        && each.getName().toLowerCase(Locale.ROOT).contains("crawl") && (Boolean) each.invoke(gun)) return true;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("AF5 clear: TaCZ's client", e);
        }
        return false;
    }

    /** A public field of TaCZ's record on the server, as in PC1. */
    private static boolean serverProne(Object data) {
        try {
            for (var field : data.getClass().getFields())
                if (field.getType() == boolean.class && !Modifier.isStatic(field.getModifiers())
                        && field.getName().toLowerCase(Locale.ROOT).contains("crawl") && field.getBoolean(data)) return true;
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("AF5 clear: TaCZ's record", e);
        }
        return false;
    }

    // Server thread

    private static void equip(ServerPlayer player) {
        require(player.server.isSingleplayer() && !player.server.isPublished(), "not a closed single-player world");
        require(AfterfallConfig.ALPHA1_OUTBREAK.get(), "Afterfall's hunger rules are off");
        require(Math.abs(Mth.wrapDegrees(player.getYRot())) < 0.5F, "the player does not look south, " + player.getYRot());
        var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
        require(data.getAmmoAmount() >= LOADED && data.getFireModeSet().contains(FireMode.SEMI), GUN + " does not suit this check");
        player.getInventory().setItem(HELD, GunItemBuilder.create().setId(GUN).setAmmoCount(LOADED).setAmmoInBarrel(true)
                .setFireMode(FireMode.SEMI).build().copy());
        player.getInventory().setItem(EMPTY, ItemStack.EMPTY);
        equipped = true;
    }

    /** A ceiling one block above the ground, a few blocks ahead, in this throwaway world. The ground itself stays flat. */
    private static void build(Minecraft mc) {
        var server = mc.getSingleplayerServer();
        server.execute(() -> {
            var player = server.getPlayerList().getPlayers().getFirst();
            var at = player.blockPosition().above().south(4);
            for (int x = -3; x <= 3; x++) for (int z = 0; z < CEILING; z++)
                player.serverLevel().setBlockAndUpdate(at.offset(x, 0, z), Blocks.SMOOTH_STONE.defaultBlockState());
            ceiling = at;
        });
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
        var food = player.getFoodData();
        var side = side(player, operator.getSynIsAiming(), operator.getSynAimingProgress(), serverProne(operator.getDataHolder()));
        if (equipped) strict("server", side);
        there = new There(side, player.getInventory().selected, items(player.getInventory()), operator.getSynDrawCoolDown(),
                operator.getSynShootCoolDown(), operator.getSynReloadState().getStateType().isReloading() || operator.getSynIsBolting(), draws,
                food.getExhaustionLevel() + 4 * (5 - food.getSaturationLevel() + 20 - food.getFoodLevel()),
                player.getStats().getValue(Stats.CUSTOM.get(Stats.SPRINT_ONE_CM)), player.getHealth());
    }

    private static List<ItemStack> items(Inventory inventory) {
        var all = new ArrayList<ItemStack>();
        for (int i = 0; i < inventory.getContainerSize(); i++) all.add(inventory.getItem(i).copy());
        return all;
    }

    @SubscribeEvent
    public static void posted(GunFirePostEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER && event.getShooter() instanceof Player) fired.incrementAndGet();
    }

    @SubscribeEvent
    public static void ended(ServerStoppedEvent event) {
        stopped = true;
    }

    private static void log(String text, Object... with) {
        LogUtils.getLogger().info("AF5 clear " + text, with);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 clear at " + stage + ": " + reason);
    }
}
