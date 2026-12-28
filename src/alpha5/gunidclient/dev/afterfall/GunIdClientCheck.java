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
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Two equal TaCZ guns in the hands of a real single-player client, one with an ID and one without. The client draws, fires and
 * reloads them with TaCZ's own client methods, over two ordinary exits and rejoins. Both have to behave alike and stay equal
 * except for the ID, and client and server have to agree on the gun in the hand. A third gun gets its ID while it is held.
 *
 * <p>Uses no keys or mouse, changes no screen, animation or TaCZ setting, and judges nothing that can only be seen. Only for a
 * hosted runner. It creates its own world in a new folder and saves only by leaving it in the ordinary way.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GunIdClientCheck {
    private static final String WORLD = "gun-id-client-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final int OPENINGS = 3, LOADED = 10, SPARE = 9;
    /** An empty hotbar slot between two guns, so that each is drawn anew, and an inventory slot for loose rounds. */
    private static final int EMPTY = 8, ROUNDS = 9;
    /** Ticks for one step, of calm in each step, and for the whole check on the client. */
    private static final int PATIENCE = 1200, CALM = 60, CLIENT = 20 * 60 * 10;

    private enum Stage { TITLE, RUNNING, QUIT, CLOSING, REOPEN, CLOSED }

    /** SHOT and RELOADED only wait, so that the last events of both sides have arrived. */
    private enum Phase { JOINING, EMPTY_HAND, DRAWING, MARKING, SHOOTING, SHOT, RELOADING, RELOADED, LAST }

    /** By hotbar slot. */
    private enum Gun { MARKED, PLAIN, LATE }

    private enum Ask { NOTHING, SHOOT, RELOAD }

    /** What the client holds, copied on its own thread. */
    private record Hand(int slot, ItemStack stack) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, checked, saved;
    private static volatile boolean leaving;
    private static volatile Ask ask = Ask.NOTHING;
    private static volatile String answer;
    private static volatile Hand hand;
    /** Pulls, fires, posts, reloads and finished reloads, first on the server, then on the client. */
    private static final AtomicIntegerArray events = new AtomicIntegerArray(10);

    // Client thread
    private static int clientTicks;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static Phase phase = Phase.JOINING;
    private static int waited, turn, draws;
    private static long lastDraw;
    private static boolean seen;
    private static UUID id, lateId;
    private static final Map<Gun, String> behavior = new EnumMap<>(Gun.class);
    private static final Map<Gun, Integer> drawn = new EnumMap<>(Gun.class);
    /** The guns when the last opening ended. */
    private static final Map<Gun, ItemStack> before = new EnumMap<>(Gun.class);

    private GunIdClientCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        var now = stage;
        if (now == Stage.CLOSED || now == Stage.CLOSING) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        switch (now) {
            case TITLE -> {
                if (mc.screen instanceof TitleScreen title) create(mc, title);
            }
            case RUNNING -> play(mc);
            case QUIT -> quit(mc);
            case REOPEN -> {
                if (!(mc.screen instanceof TitleScreen) || mc.getSingleplayerServer() != null) return;
                leaving = false;
                opening++;
                begin();
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 client id: refused"); });
            }
            default -> { }
        }
    }

    /** TaCZ's own client methods, which its keys call as well. They send TaCZ's own packets to the server. */
    private static void play(Minecraft mc) {
        if (mc.player == null) return;
        hand = new Hand(mc.player.getInventory().selected, mc.player.getMainHandItem().copy());
        if (ask == Ask.NOTHING || mc.screen != null) return;
        var operator = IClientPlayerGunOperator.fromLocalPlayer(mc.player);
        if (ask == Ask.SHOOT) {
            answer = String.valueOf(operator.shoot());
        } else {
            operator.reload();
            answer = "asked";
        }
        ask = Ask.NOTHING;
    }

    private static void create(Minecraft mc, TitleScreen title) {
        begin();
        var rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
        var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                rules, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(5L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                        .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
    }

    /** No server runs yet. */
    private static void begin() {
        phase = Phase.JOINING;
        waited = turn = draws = 0;
        lastDraw = 0;
        seen = false;
        hand = null;
        behavior.clear();
        drawn.clear();
        stage = Stage.RUNNING;
    }

    /** The same calls as the pause menu. The second one returns when the server has saved and ended. */
    private static void quit(Minecraft mc) {
        stage = Stage.CLOSING;
        mc.level.disconnect();
        leaving = true;
        mc.disconnect(new TitleScreen());
        require(saved == opening, "the server ended without a checked opening");
        if (opening == OPENINGS) {
            stage = Stage.CLOSED;
            LogUtils.getLogger().info("AF5 client id PASS world reopened twice, visuals not judged");
            mc.stop();
            return;
        }
        mc.setScreen(new TitleScreen());
        // Only now, because the client keeps running while it waits for the server.
        stage = Stage.REOPEN;
    }

    // Server

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || stage != Stage.RUNNING) return;
        var players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        var player = players.getFirst();
        require(++waited < PATIENCE, "stuck, " + state(player));
        var operator = IGunOperator.fromLivingEntity(player);
        // The client asks for every draw. The server only notes the time.
        long draw = operator.getDataHolder().drawTimestamp;
        if (seen && draw != lastDraw) draws++;
        lastDraw = draw;
        if (!seen) {
            seen = true;
            if (opening == 1) equip(player);
            else for (var each : Gun.values()) require(ItemStack.matches(gun(player, each), before.get(each)),
                    each + " came back changed, " + before.get(each).getComponentsPatch() + " became "
                            + gun(player, each).getComponentsPatch());
        }
        if (waited < CALM) return;
        switch (phase) {
            case JOINING -> {
                if (!agreed(player)) return;
                LogUtils.getLogger().info("AF5 client id opening={} joined holding {} draws={}", opening,
                        player.getMainHandItem().isEmpty() ? "nothing" : Gun.values()[player.getInventory().selected], draws);
                select(player, EMPTY);
                next(Phase.EMPTY_HAND);
            }
            case EMPTY_HAND -> {
                if (!agreed(player)) return;
                if (turn == guns().size()) {
                    finish(player);
                    return;
                }
                var each = guns().get(turn);
                if (opening == 1 && each != Gun.LATE) player.getInventory().setItem(ROUNDS, rounds());
                draws = 0;
                for (int i = 0; i < events.length(); i++) events.set(i, 0);
                select(player, each.ordinal());
                next(Phase.DRAWING);
            }
            case DRAWING -> {
                if (!agreed(player) || draws == 0 || operator.getSynDrawCoolDown() != 0) return;
                var each = guns().get(turn);
                drawn.put(each, draws);
                if (opening == OPENINGS) {
                    done(player);
                } else if (opening == 1 && each == Gun.LATE) {
                    draws = 0;
                    // The gun in the hand, as a handover would mark it.
                    lateId = GunId.mark(player.getMainHandItem());
                    next(Phase.MARKING);
                } else {
                    request(Ask.SHOOT, Phase.SHOOTING);
                }
            }
            case MARKING -> {
                if (!agreed(player)) return;
                require(GunId.of(hand.stack).filter(lateId::equals).isPresent(), "the client does not know the new ID");
                require(draws == 0, "drawn again because of the ID");
                request(Ask.SHOOT, Phase.SHOOTING);
            }
            case SHOOTING -> {
                if (ask == Ask.NOTHING) next(Phase.SHOT);
            }
            case SHOT -> {
                if (!agreed(player)) return;
                require("SUCCESS".equals(answer), "did not fire, " + answer + ", " + state(player));
                require(text(0).equals("1/1/1/0/0"), "not one shot, " + state(player));
                if (opening == 1 && guns().get(turn) != Gun.LATE) request(Ask.RELOAD, Phase.RELOADING);
                else done(player);
            }
            case RELOADING -> {
                if (events.get(4) > 0 && !operator.getSynReloadState().getStateType().isReloading()) next(Phase.RELOADED);
            }
            case RELOADED -> {
                if (!agreed(player)) return;
                require(text(0).equals("1/1/1/1/1"), "not one reload, " + state(player));
                require(player.getInventory().getItem(ROUNDS).isEmpty(), "rounds left, " + player.getInventory().getItem(ROUNDS));
                done(player);
            }
            case LAST -> {
                if (!agreed(player)) return;
                for (var each : Gun.values()) before.put(each, gun(player, each).copy());
                leave();
            }
        }
    }

    /** The first opening ends with the unmarked gun in the hand, the second with the marked one. */
    private static List<Gun> guns() {
        return switch (opening) {
            case 1 -> List.of(Gun.MARKED, Gun.PLAIN, Gun.LATE);
            case 2 -> List.of(Gun.PLAIN, Gun.MARKED);
            default -> List.of(Gun.MARKED, Gun.PLAIN);
        };
    }

    private static void equip(ServerPlayer player) {
        require(player.server.isSingleplayer() && !player.server.isPublished(), "not a closed single-player world");
        var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
        require(data.getAmmoAmount() >= LOADED + SPARE && data.getFireModeSet().contains(FireMode.SEMI) && !data.hasHeatData(),
                GUN + " does not suit this check");
        for (var each : Gun.values()) player.getInventory().setItem(each.ordinal(), GunItemBuilder.create().setId(GUN)
                .setAmmoCount(LOADED).setAmmoInBarrel(true).setFireMode(FireMode.SEMI).build().copy());
        id = GunId.mark(gun(player, Gun.MARKED));
        require(ItemStack.matches(GunId.without(gun(player, Gun.MARKED)), gun(player, Gun.PLAIN)), "the guns are not equal");
        select(player, EMPTY);
    }

    private static ItemStack rounds() {
        return AmmoItemBuilder.create().setId(TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId())
                .setCount(SPARE).build();
    }

    /** Minecraft's own packet for another hotbar slot. TaCZ's client then notices the gun and draws it by itself. */
    private static void select(ServerPlayer player, int slot) {
        player.getInventory().selected = slot;
        player.connection.send(new ClientboundSetCarriedItemPacket(slot));
    }

    private static void request(Ask what, Phase then) {
        answer = null;
        ask = what;
        next(then);
    }

    private static void next(Phase to) {
        waited = 0;
        phase = to;
    }

    /** Whether the client holds the same slot and exactly the same item. */
    private static boolean agreed(ServerPlayer player) {
        var there = hand;
        return there != null && there.slot == player.getInventory().selected && ItemStack.matches(there.stack, player.getMainHandItem());
    }

    private static void done(ServerPlayer player) {
        behavior.put(guns().get(turn), "server=" + text(0) + " rounds=" + loaded(player.getMainHandItem()) + " client=" + text(5));
        turn++;
        select(player, EMPTY);
        next(Phase.EMPTY_HAND);
    }

    private static void finish(ServerPlayer player) {
        var marked = gun(player, Gun.MARKED);
        var plain = gun(player, Gun.PLAIN);
        require(behavior.get(Gun.MARKED).equals(behavior.get(Gun.PLAIN)) && drawn.get(Gun.MARKED).equals(drawn.get(Gun.PLAIN)),
                "the guns behave differently, " + behavior + ", draws " + drawn);
        require(GunId.of(marked).filter(id::equals).isPresent() && GunId.of(plain).isEmpty()
                && GunId.of(gun(player, Gun.LATE)).filter(lateId::equals).isPresent(), "an ID is gone or in the wrong place");
        require(ItemStack.matches(GunId.without(marked), plain), "the guns differ, with ID " + marked.getComponentsPatch()
                + ", without " + plain.getComponentsPatch());
        require(loaded(marked) == (opening == 1 ? LOADED + SPARE : LOADED + SPARE - 1) && loaded(gun(player, Gun.LATE)) == LOADED,
                "wrong number of rounds, " + loaded(marked) + " and " + loaded(gun(player, Gun.LATE)));
        LogUtils.getLogger().info("AF5 client id opening={} equal {} draws={}", opening, behavior.get(Gun.MARKED), drawn.get(Gun.MARKED));
        if (opening == 1) LogUtils.getLogger().info("AF5 client id marked in the hand, not drawn again, {}", behavior.get(Gun.LATE));
        if (opening < OPENINGS) select(player, (opening == 1 ? Gun.PLAIN : Gun.MARKED).ordinal());
        next(Phase.LAST);
    }

    private static ItemStack gun(ServerPlayer player, Gun gun) {
        return player.getInventory().getItem(gun.ordinal());
    }

    /** Magazine and chamber. */
    private static int loaded(ItemStack stack) {
        return stack.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : -1;
    }

    private static String text(int from) {
        return events.get(from) + "/" + events.get(from + 1) + "/" + events.get(from + 2) + "/" + events.get(from + 3) + "/"
                + events.get(from + 4);
    }

    private static String state(ServerPlayer player) {
        var there = hand;
        return phase + " turn " + turn + ", draws " + draws + ", server " + text(0) + " slot " + player.getInventory().selected + " "
                + player.getMainHandItem().getComponentsPatch() + ", client " + text(5) + " answer " + answer
                + (there == null ? "" : " slot " + there.slot + " " + there.stack.getComponentsPatch());
    }

    /** Waits for the client to leave, so that nothing ticks between the last comparison and the ordinary save on leaving. */
    private static void leave() {
        checked = opening;
        stage = Stage.QUIT;
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!leaving) {
            require(System.nanoTime() - limit < 0, "the client did not leave");
            LockSupport.parkNanos(1_000_000);
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        // Also called after a crash. Then this opening was not checked.
        saved = checked;
    }

    // Observers. They only count what TaCZ reports.

    @SubscribeEvent public static void pulled(GunShootEvent event) { count(0, event.getLogicalSide(), event.getShooter()); }

    @SubscribeEvent public static void fired(GunFireEvent event) { count(1, event.getLogicalSide(), event.getShooter()); }

    @SubscribeEvent public static void posted(GunFirePostEvent event) { count(2, event.getLogicalSide(), event.getShooter()); }

    @SubscribeEvent public static void reloading(GunReloadEvent event) { count(3, event.getLogicalSide(), event.getEntity()); }

    @SubscribeEvent public static void reloaded(GunFinishReloadEvent event) { count(4, event.getLogicalSide(), event.getEntity()); }

    private static void count(int what, LogicalSide side, LivingEntity shooter) {
        if (stage == Stage.RUNNING && shooter instanceof Player) events.incrementAndGet(side == LogicalSide.SERVER ? what : what + 5);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 client id at " + stage + " opening " + opening + ": " + reason);
    }
}
