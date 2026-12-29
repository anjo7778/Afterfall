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
import java.util.List;
import java.util.Locale;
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
 * A standing player holds TaCZ's own aim key, fires one paid round and lets the key go, in a new single-player world. Client and
 * integrated server both have to aim, stay aimed through the shot and stop. Only for a hosted runner.
 *
 * <p>The only input for aiming is TaCZ's {@link KeyMapping}, set inside this client. TaCZ's aim method is never called, because AD1
 * showed that it does not last without the key. The shot is TaCZ's public client method. No input goes through the operating
 * system, no input event is made up, and no state of TaCZ is set.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class AdsKeyCheck {
    private static final String WORLD = "ads-key-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    /** Rounds in the magazine, one more is in the chamber, and loose rounds that nobody may touch. */
    private static final int LOADED = 10, SPARE = 9;
    private static final int HELD = 0, EMPTY = 8, ROUNDS = 9;
    /** Ticks: calm before the draw, ready before the key, steady aim before the shot, still aimed after it, off at the end. */
    private static final int CALM = 20, READY = 10, STEADY = 10, AFTER = 30, OFF = 5;
    /** Ticks until both sides have to aim or have to stop, for one other step, and for the whole check. */
    private static final int LIMIT = 60, PATIENCE = 400, CLIENT = 20 * 60 * 6;

    private enum Stage { TITLE, RUNNING, CLOSING, CLOSED }

    private enum Step { JOINING, HOLSTER, DRAWING, AIMING, FIRED, RELEASED }

    /** The server's player after its tick. */
    private record There(int slot, List<ItemStack> items, boolean aiming, float progress, long draw, long shoot, boolean busy,
                         float sprintTime, boolean sprinting, int draws, Vec3 place) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile There there;
    private static volatile boolean equipped, stopped, aimedAtFire;
    /** Pulls, fires and posts, first on the server, then on the client. Never reset, so that no other shot is missed. */
    private static final AtomicIntegerArray events = new AtomicIntegerArray(6);
    private static final AtomicInteger bullets = new AtomicInteger();

    // Server thread
    private static long lastDraw;
    private static int draws;

    // Client thread
    private static Step step = Step.JOINING;
    private static int clientTicks, waited, calm;
    private static int held, heldAtStart, inactive, ungrabbed;
    private static boolean asked, aimed, released;
    private static String answer = "not asked";
    private static KeyMapping key;
    private static Vec3 place;
    private static List<ItemStack> before = List.of();
    private static final StringBuilder trace = new StringBuilder();
    private static final List<String> faults = new ArrayList<>();

    private AdsKeyCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (stage == Stage.CLOSED || stage == Stage.CLOSING) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        if (stage == Stage.RUNNING) {
            play(mc);
        } else if (mc.screen instanceof TitleScreen title) {
            for (var id : List.of("tacz", "neoforge"))
                log("mod {} version={}", id, ModList.get().getModContainerById(id).orElseThrow().getModInfo().getVersion());
            key = aimKey(mc);
            create(mc, title);
        }
    }

    /** Before Minecraft and TaCZ read the keys. Asking right after setting it would prove nothing. */
    @SubscribeEvent
    public static void start(ClientTickEvent.Pre event) {
        if ((step == Step.AIMING || step == Step.FIRED) && key.isDown()) heldAtStart++;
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
        var aim = found.getFirst();
        log("key {} on {} default={}", aim.getName(), aim.saveString(), aim.isDefault());
        return aim;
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
        var gun = IClientPlayerGunOperator.fromLocalPlayer(player);
        boolean client = gun.isAim(), both = client && now.aiming;
        require(player.isAlive(), "the player died");
        require(++waited < PATIENCE, "stuck, " + state(mc, player, now));
        check(!player.isSprinting() && !now.sprinting && now.sprintTime <= 0, "the player sprinted");
        switch (step) {
            case JOINING -> {
                if (!asked) {
                    asked = true;
                    var server = mc.getSingleplayerServer();
                    server.execute(() -> equip(server.getPlayerList().getPlayers().getFirst()));
                }
                if (!equipped || waited < 3 * CALM || mc.screen != null) return;
                next(Step.HOLSTER);
                select(mc, EMPTY);
            }
            case HOLSTER -> {
                if (!settled(agreed(player, now, EMPTY), CALM)) return;
                next(Step.DRAWING);
                select(mc, HELD);
            }
            case DRAWING -> {
                check(!client && !now.aiming, "aimed without the key");
                if (!settled(agreed(player, now, HELD) && now.draws > 0 && now.draw == 0 && !now.busy, READY)) return;
                check(bullets.get() == 0 && text().equals("0/0/0/0/0/0"), "a shot before the key");
                before = now.items;
                place = player.position();
                log("ready, {}", state(mc, player, now));
                key.setDown(true);
                next(Step.AIMING);
            }
            case AIMING -> {
                hold(mc, client, now);
                check(player.position().distanceTo(place) <= 0.01, "the player moved before the shot");
                if (settled(full(gun, now, both), STEADY) && now.shoot == 0) {
                    aimed = true;
                    log("aimed after {} ticks, progress client={} server={}", held, gun.getClientAimingProgress(1), now.progress);
                    answer = String.valueOf(gun.shoot());
                    next(Step.FIRED);
                } else if (waited >= LIMIT) {
                    fault("never aimed on both sides");
                    letGo();
                }
            }
            case FIRED -> {
                hold(mc, client, now);
                check(both, "stopped aiming before the key was let go");
                if (waited < AFTER) return;
                check(full(gun, now, both), "not fully aimed after the shot");
                letGo();
            }
            case RELEASED -> {
                trace.append(letter(client, now.aiming));
                check(!key.isDown(), "the key is still down");
                released = settled(!client && !now.aiming && gun.getClientAimingProgress(1) <= 0.01F && now.progress <= 0.01F, OFF);
                if (!released && waited < LIMIT) return;
                judge(mc, player, now);
            }
        }
    }

    /** As with a held button. Minecraft lets go of all keys when a screen opens. */
    private static void hold(Minecraft mc, boolean client, There now) {
        held++;
        trace.append(letter(client, now.aiming));
        if (!mc.isWindowActive()) inactive++;
        if (!mc.mouseHandler.isMouseGrabbed()) ungrabbed++;
        check(mc.screen == null, "a screen opened, " + mc.screen);
        key.setDown(true);
    }

    private static void letGo() {
        key.setDown(false);
        trace.append('|');
        next(Step.RELEASED);
    }

    private static boolean full(IClientPlayerGunOperator gun, There now, boolean both) {
        return both && gun.getClientAimingProgress(1) >= 0.99F && now.progress >= 0.99F;
    }

    /** All that has to be true at the end. Every failed point is named. */
    private static void judge(Minecraft mc, LocalPlayer player, There now) {
        check(released, "aiming did not end on both sides, " + state(mc, player, now));
        check(heldAtStart == held, "the key was not held all the time");
        check("SUCCESS".equals(answer), "TaCZ did not fire, " + answer);
        check(aimedAtFire, "the server did not aim when it fired");
        // One pull, fire and post on the server, one pull on the client. The rest of the client is only noted.
        check(text().startsWith("1/1/1/1/"), "not one shot, " + text());
        check(bullets.get() == 1, "projectiles " + bullets.get());
        check(loaded(before.get(HELD)) == LOADED + 1 && loaded(now.items.get(HELD)) == LOADED, "wrong number of rounds in the gun");
        for (int i = 0; i < now.items.size(); i++) {
            check(ItemStack.matches(now.items.get(i), player.getInventory().getItem(i)), "client and server differ in slot " + i);
            if (i != HELD) check(ItemStack.matches(now.items.get(i), before.get(i)), "slot " + i + " changed");
        }
        log("trace {}", trace);
        log("aimed={} released={} held={} of {} answer={} aimedAtFire={} projectiles={} events={} rounds={} to {} spare={} inactive={} ungrabbed={}",
                aimed, released, heldAtStart, held, answer, aimedAtFire, bullets.get(), text(), loaded(before.get(HELD)),
                loaded(now.items.get(HELD)), now.items.get(ROUNDS).getCount(), inactive, ungrabbed);
        quit(mc);
    }

    /** The same calls as the pause menu. The second one returns when the server has saved and ended. */
    private static void quit(Minecraft mc) {
        stage = Stage.CLOSING;
        mc.level.disconnect();
        mc.disconnect(new TitleScreen());
        require(stopped, "the server did not end");
        check(bullets.get() <= 1, "another round flew while leaving");
        if (faults.isEmpty()) log("PASS aimed by TaCZ's key, one paid shot, let go, on client and server");
        else log("FAILED {}", faults);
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

    /** Neither, client only, server only, both. */
    private static char letter(boolean client, boolean server) {
        return client ? server ? 'B' : 'c' : server ? 's' : '.';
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

    private static String state(Minecraft mc, LocalPlayer player, There now) {
        return step + ", client slot " + player.getInventory().selected + " " + player.getMainHandItem() + " aim "
                + IClientPlayerGunOperator.fromLocalPlayer(player).isAim() + " using " + player.isUsingItem() + " ground "
                + player.onGround() + " active " + mc.isWindowActive() + " grabbed " + mc.mouseHandler.isMouseGrabbed() + " screen "
                + mc.screen + ", server slot " + now.slot + " " + now.items.get(now.slot) + " aim " + now.aiming + " " + now.progress
                + " draw " + now.draw + " draws " + now.draws + " shoot " + now.shoot + " busy " + now.busy + " sprint " + now.sprintTime;
    }

    private static void check(boolean ok, String reason) {
        if (!ok) fault(reason);
    }

    private static void fault(String reason) {
        if (!faults.contains(reason)) faults.add(reason);
    }

    // Server thread

    private static void equip(ServerPlayer player) {
        require(player.server.isSingleplayer() && !player.server.isPublished(), "not a closed single-player world");
        var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
        require(data.getAmmoAmount() >= LOADED && data.getFireModeSet().contains(FireMode.SEMI), GUN + " does not suit this check");
        var inventory = player.getInventory();
        inventory.setItem(HELD, GunItemBuilder.create().setId(GUN).setAmmoCount(LOADED).setAmmoInBarrel(true)
                .setFireMode(FireMode.SEMI).build().copy());
        inventory.setItem(EMPTY, ItemStack.EMPTY);
        inventory.setItem(ROUNDS, AmmoItemBuilder.create().setId(data.getAmmoId()).setCount(SPARE).build().copy());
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
        there = new There(player.getInventory().selected, items(player.getInventory()), operator.getSynIsAiming(),
                operator.getSynAimingProgress(), operator.getSynDrawCoolDown(), operator.getSynShootCoolDown(),
                operator.getSynReloadState().getStateType().isReloading() || operator.getSynIsBolting(), operator.getSynSprintTime(),
                player.isSprinting(), draws, player.position());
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
        if (event.getLogicalSide() == LogicalSide.SERVER) aimedAtFire = IGunOperator.fromLivingEntity(event.getShooter()).getSynIsAiming();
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
        LogUtils.getLogger().info("AF5 ads key " + text, with);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 ads key at " + stage + ": " + reason);
    }
}
