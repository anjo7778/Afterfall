package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunReloadEvent;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.api.item.gun.FireMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * What PackClientCheck leaves open: the world is left in the middle of drawing, the loaded pack is taken off in the middle of drawing and
 * lies in the inventory over a restart, and a gun that comes off the pack is fired, reloaded and stowed again by TaCZ's own ways.
 *
 * <p>Two guns of the same model, which only differ in sight and rounds, so a mix-up is seen. Our mappings are pressed inside the client,
 * the pack is moved by Minecraft's own inventory click, and TaCZ's public client methods fire and reload. No state is forced. Nobody
 * judges pictures or animations. Only for a hosted runner, in a new world of its own.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class MountUseCheck {
    private static final String WORLD = "mount-use-" + UUID.randomUUID();
    private static final ResourceLocation GUN = tacz("aug"), SIGHT = tacz("sight_exp3");
    /** Hotbar slot in which guns are drawn, where the pack lies when it is off, loose rounds, and the end of the inventory. */
    private static final int HAND = 8, OFF = 20, ROUNDS = 10, CHEST = 38, CURSOR = 41;
    /** The same places in Minecraft's inventory menu, which counts the armor from the head. */
    private static final int MENU_CHEST = 6, MENU_OFF = OFF;
    /** In the magazines. Both guns have one more in the chamber. */
    private static final int FIRST = 17, SECOND = 5, LOOSE = 40;
    /** Ticks of drawing before it is interrupted, of calm, and longer than drawing takes, which is 40. */
    private static final int MIDDLE = 10, CALM = 20, LONG = 60, PATIENCE = 400, CLIENT = 20 * 60 * 9;

    /** One thing to do, and the hotbar slot it is done with. */
    private enum Act {
        STOW_FIRST(0), STOW_SECOND(1), DRAW_AND_LEAVE(HAND), DRAW_AND_TAKE_OFF(HAND), DRAW_WITHOUT_PACK(HAND), LEAVE(HAND), PUT_ON(HAND),
        DRAW_SECOND(HAND), FIRE(HAND), RELOAD(HAND), STOW_USED(HAND), DRAW_FIRST(HAND);

        final int slot;

        Act(int slot) {
            this.slot = slot;
        }
    }

    /** What happens in each opening of the world. */
    private static final List<List<Act>> PLAN = List.of(
            List.of(Act.STOW_FIRST, Act.STOW_SECOND, Act.DRAW_AND_LEAVE),
            List.of(Act.DRAW_AND_TAKE_OFF, Act.DRAW_WITHOUT_PACK, Act.LEAVE),
            List.of(Act.PUT_ON, Act.DRAW_SECOND, Act.FIRE, Act.RELOAD, Act.STOW_USED, Act.DRAW_FIRST));

    private enum Stage { TITLE, RUNNING, CLOSING, REOPEN, CLOSED }

    private enum Step { JOINING, READY, RUNNING }

    /** The server's player. Items are the inventory and then the cursor. */
    private record There(int slot, List<ItemStack> items, boolean active, boolean busy, long draw, int draws) {
        ItemStack hand() { return items.get(slot); }

        /** Whether the pack in this slot holds exactly these two. */
        boolean pack(int at, ItemStack first, ItemStack second) {
            return PackMounts.loaded(items.get(at)) && ItemStack.matches(PackMounts.gun(items.get(at), 0), first)
                    && ItemStack.matches(PackMounts.gun(items.get(at), 1), second);
        }

        /** Every gun, in a slot, on the cursor or on a pack. */
        List<ItemStack> guns() {
            return items.stream().flatMap(each -> Stream.concat(Stream.of(each), PackMounts.guns(each).stream()))
                    .filter(each -> each.getItem() instanceof AbstractGunItem).toList();
        }

        int loose() { return items.get(ROUNDS).getCount(); }
    }

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile There there, before;
    private static volatile boolean equipped, stopped;
    private static volatile int opening = 1, capacity;
    private static volatile ItemStack first, second;
    /** How the player came back, and the first tick in which something was wrong. */
    private static volatile String rejoined, lost;
    /** Only to ask after the end of a world whether its action is gone. */
    private static volatile ServerPlayer last;
    private static final AtomicInteger shots = new AtomicInteger(), reloads = new AtomicInteger();

    // Server thread, one server after the other
    private static long lastDraw;
    private static int draws, gap;

    // Client thread
    private static Step step = Step.JOINING;
    private static int clientTicks, waited, calm, act, middle, missed;
    private static boolean asked, moved, seenActive;
    /** The second gun after it was fired and reloaded. */
    private static ItemStack used = ItemStack.EMPTY;
    private static final List<String> faults = new ArrayList<>();

    private MountUseCheck() {}

    private static ResourceLocation tacz(String name) {
        return ResourceLocation.fromNamespaceAndPath("tacz", name);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (stage == Stage.CLOSED || stage == Stage.CLOSING) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        if (stage == Stage.RUNNING) {
            play(mc);
        } else if (mc.screen instanceof TitleScreen title) {
            if (stage == Stage.TITLE) create(mc, title);
            else if (mc.getSingleplayerServer() == null) reopen(mc);
        }
    }

    private static void create(Minecraft mc, TitleScreen title) {
        stage = Stage.RUNNING;
        var rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        rules.getRule(GameRules.RULE_DOINSOMNIA).set(false, null);
        rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
        var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false, rules, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(5L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                        .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
    }

    /** No server runs yet. Only this check's own notes start again, no item is touched. */
    private static void reopen(Minecraft mc) {
        opening++;
        there = null;
        rejoined = null;
        stopped = false;
        lastDraw = draws = gap = act = 0;
        next(Step.JOINING);
        stage = Stage.RUNNING;
        mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 mount use: refused"); });
    }

    private static void play(Minecraft mc) {
        var player = mc.player;
        var now = there;
        if (player == null || mc.gameMode == null || now == null) return;
        require(player.isAlive(), "the player died");
        waited++;
        if (step != Step.JOINING && mc.screen != null) {
            giveUp(mc, now, "a screen opened, " + mc.screen);
            return;
        }
        var plan = PLAN.get(opening - 1);
        switch (step) {
            case JOINING -> {
                if (!asked) {
                    asked = true;
                    var server = mc.getSingleplayerServer();
                    server.execute(() -> equip(server.getPlayerList().getPlayers().getFirst()));
                }
                // Longer than drawing takes, so a draw that went on by itself would have ended.
                if (!equipped || waited < LONG || mc.screen != null) {
                    require(waited < PATIENCE, "stuck while joining");
                    return;
                }
                if (opening > 1) {
                    check("equal".equals(rejoined), "opening " + opening + ": " + rejoined);
                    check(now.pack(opening == 2 ? CHEST : OFF, first, second) && now.hand().isEmpty() && !now.active,
                            "opening " + opening + ": something went on by itself");
                }
                prepare(mc, plan.getFirst());
            }
            case READY -> {
                if (settled(agreed(player, now, plan.get(act).slot) && calm(player, now) && now.draw == 0, CALM)) {
                    next(Step.RUNNING);
                    start(mc, player, now, plan.get(act));
                } else if (waited >= PATIENCE) {
                    giveUp(mc, now, "not ready");
                }
            }
            case RUNNING -> run(mc, player, now, plan);
        }
    }

    private static void start(Minecraft mc, LocalPlayer player, There now, Act what) {
        middle = 0;
        moved = seenActive = false;
        switch (what) {
            case STOW_FIRST, STOW_SECOND -> press(mc, "stow");
            case STOW_USED -> {
                used = now.hand().copy();
                press(mc, "stow");
            }
            case DRAW_AND_LEAVE, DRAW_AND_TAKE_OFF, DRAW_WITHOUT_PACK, DRAW_FIRST -> press(mc, "draw_1");
            case DRAW_SECOND -> press(mc, "draw_2");
            case PUT_ON -> move(mc, player, MENU_OFF, MENU_CHEST);
            case RELOAD -> IClientPlayerGunOperator.fromLocalPlayer(player).reload();
            case FIRE -> { }
            case LEAVE -> quit(mc, false);
        }
    }

    private static void run(Minecraft mc, LocalPlayer player, There now, List<Act> plan) {
        var what = plan.get(act);
        if (now.active) {
            middle++;
            seenActive = true;
        }
        boolean calm = calm(player, now) && agreed(player, now, what.slot);
        // TaCZ's client has noticed the gun that appeared in the hand, and drawing it is over.
        boolean drawn = calm && now.draws > 0 && now.draw == 0;
        boolean done = switch (what) {
            case STOW_FIRST -> settled(calm && seenActive && now.hand().isEmpty() && now.pack(CHEST, first, ItemStack.EMPTY), CALM);
            case STOW_SECOND -> settled(calm && seenActive && now.hand().isEmpty() && now.pack(CHEST, first, second), CALM);
            case DRAW_AND_LEAVE -> {
                if (middle >= MIDDLE) quit(mc, false);
                yield false;
            }
            case DRAW_AND_TAKE_OFF -> {
                if (middle >= MIDDLE && !moved) {
                    moved = true;
                    check(now.active && now.pack(CHEST, first, second), "the draw was over before the pack was taken off");
                    move(mc, player, MENU_CHEST, MENU_OFF);
                }
                yield settled(calm && moved && now.items.get(CHEST).isEmpty() && now.hand().isEmpty() && now.pack(OFF, first, second), LONG);
            }
            case DRAW_WITHOUT_PACK -> {
                check(!seenActive, "a draw started without a worn pack");
                yield settled(calm && now.items.get(CHEST).isEmpty() && now.hand().isEmpty() && now.pack(OFF, first, second), LONG);
            }
            case PUT_ON -> settled(calm && now.items.get(OFF).isEmpty() && now.pack(CHEST, first, second), CALM);
            case DRAW_SECOND -> settled(drawn && ItemStack.matches(now.hand(), second) && now.pack(CHEST, first, ItemStack.EMPTY), CALM);
            case FIRE -> {
                // Once a tick until TaCZ takes it. One pull of a semi-automatic gun is one shot.
                if (!moved) moved = String.valueOf(IClientPlayerGunOperator.fromLocalPlayer(player).shoot()).equals("SUCCESS");
                yield settled(calm && moved && shots.get() == 1 && loaded(now.hand()) == SECOND && now.pack(CHEST, first, ItemStack.EMPTY), CALM);
            }
            case RELOAD -> settled(calm && reloads.get() == 1 && loaded(now.hand()) == capacity + 1 && now.pack(CHEST, first, ItemStack.EMPTY), CALM);
            case STOW_USED -> settled(calm && seenActive && now.hand().isEmpty() && now.pack(CHEST, first, used), CALM);
            case DRAW_FIRST -> settled(drawn && ItemStack.matches(now.hand(), first) && now.pack(CHEST, ItemStack.EMPTY, used), CALM);
            case LEAVE -> false;
        };
        if (stage != Stage.RUNNING) return;
        if (done) {
            log("opening {} done {} draws={}", opening, what, now.draws);
            if (++act < plan.size()) prepare(mc, plan.get(act));
            else judge(mc, now);
        } else if (waited >= PATIENCE) {
            giveUp(mc, now, "did not get there");
        }
    }

    /** All that has to be true at the end. Every failed point is named. */
    private static void judge(Minecraft mc, There now) {
        check(loaded(now.hand()) == FIRST + 1 && loaded(used) == capacity + 1, "guns have " + loaded(now.hand()) + " and " + loaded(used));
        check(now.loose() == LOOSE - (capacity + 1 - SECOND), "loose rounds " + now.loose());
        for (int i = 0; i < now.items.size(); i++)
            if (i != HAND && i != ROUNDS && i != CHEST) check(now.items.get(i).isEmpty(), "slot " + i + " has " + now.items.get(i));
        log("total openings={} first={} second={} loose={} shots={} reloads={}", opening, loaded(now.hand()), loaded(used), now.loose(),
                shots.get(), reloads.get());
        quit(mc, true);
    }

    private static void giveUp(Minecraft mc, There now, String reason) {
        fault("opening " + opening + " " + PLAN.get(opening - 1).get(act) + ": " + reason + ", " + step + " after " + waited + ", server slot "
                + now.slot + " hand " + now.hand() + " active " + now.active + " busy " + now.busy + " draw " + now.draw + " draws " + now.draws
                + " shots " + shots.get() + " reloads " + reloads.get() + " pack " + now.items.get(CHEST).getComponentsPatch());
        quit(mc, true);
    }

    /** The same calls as the pause menu, without the menu, which would stop the server's ticks. The second one returns when it has ended. */
    private static void quit(Minecraft mc, boolean end) {
        before = null;
        stage = Stage.CLOSING;
        mc.level.disconnect();
        mc.disconnect(new TitleScreen());
        require(stopped, "the server did not end");
        // The server thread is over, so its map can be read here.
        check(last != null && !PackActions.active(last), "opening " + opening + ": an action outlived its world");
        last = null;
        var then = before;
        check(then != null, "opening " + opening + ": nothing was noted on leaving");
        if (!end) {
            boolean hit = then != null && then.hand().isEmpty()
                    && (opening == 1 ? then.active && then.pack(CHEST, first, second) : !then.active && then.pack(OFF, first, second));
            if (!hit) missed++;
            log("leave {} hit={} active={}", opening, hit, then == null ? "?" : then.active);
            mc.setScreen(new TitleScreen());
            // Only now, because the client keeps running while it waits for the server.
            stage = Stage.REOPEN;
            return;
        }
        check(lost == null, "" + lost);
        log("end faults={}", faults);
        log("{}", !faults.isEmpty() ? "FAILED" : missed > 0 ? "INCONCLUSIVE " + missed + " of 2 exits missed their moment"
                : "PASS both guns kept, and the drawn one works, visuals not judged");
        stage = Stage.CLOSED;
        mc.stop();
    }

    /** Selects the slot, then waits until both sides are calm. */
    private static void prepare(Minecraft mc, Act what) {
        next(Step.READY);
        var server = mc.getSingleplayerServer();
        server.execute(() -> {
            var player = server.getPlayerList().getPlayers().getFirst();
            if (player.getInventory().selected == what.slot) return;
            player.getInventory().selected = what.slot;
            player.connection.send(new ClientboundSetCarriedItemPacket(what.slot));
        });
    }

    /** The way a pressed key takes inside the game. Once. */
    private static void press(Minecraft mc, String name) {
        mc.getSingleplayerServer().execute(() -> draws = 0);
        var mapping = Arrays.stream(mc.options.keyMappings).filter(each -> each.getName().equals("key.afterfall.pack." + name))
                .findFirst().orElseThrow();
        KeyMapping.click(mapping.getKey());
    }

    /** What two left clicks in the inventory screen send. */
    private static void move(Minecraft mc, LocalPlayer player, int from, int to) {
        for (int slot : new int[] {from, to})
            mc.gameMode.handleInventoryMouseClick(player.inventoryMenu.containerId, slot, 0, ClickType.PICKUP, player);
    }

    private static void next(Step to) {
        waited = calm = 0;
        step = to;
    }

    private static boolean settled(boolean now, int ticks) {
        calm = now ? calm + 1 : 0;
        return calm > ticks;
    }

    /** Neither side reloads, and no action of ours runs. */
    private static boolean calm(LocalPlayer player, There now) {
        return !IGunOperator.fromLivingEntity(player).getSynReloadState().getStateType().isReloading() && !now.busy && !now.active;
    }

    /** Whether both sides hold this slot, and exactly the same in every slot and on the cursor. */
    private static boolean agreed(LocalPlayer player, There now, int slot) {
        return now.slot == slot && player.getInventory().selected == slot && ItemStack.matches(now.items.get(CURSOR), player.containerMenu.getCarried())
                && IntStream.range(0, CURSOR).allMatch(i -> ItemStack.matches(now.items.get(i), player.getInventory().getItem(i)));
    }

    private static void check(boolean ok, String reason) {
        if (!ok) fault(reason);
    }

    private static void fault(String reason) {
        if (!faults.contains(reason)) faults.add(reason);
    }

    /** Magazine and chamber. */
    private static int loaded(ItemStack stack) {
        return stack.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : -1;
    }

    // Server thread

    private static void equip(ServerPlayer player) {
        require(player.server.isSingleplayer() && !player.server.isPublished(), "not a closed single-player world");
        require(AfterfallConfig.ALPHA5_LOGISTICS.get(), "alpha5Logistics is off");
        require(PackHost.current() instanceof TaczPackHost, "another host");
        require(PackActions.ticks(PackHost.current(), PackActions.Action.DRAW) < LONG, "drawing takes longer than this check waits");
        var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
        capacity = data.getAmmoAmount();
        require(capacity > FIRST && capacity + 1 - SECOND <= LOOSE, GUN + " does not suit this check, " + capacity);
        var type = AttachmentType.valueOf("SCOPE");
        var sights = new EnumMap<AttachmentType, ResourceLocation>(AttachmentType.class);
        sights.put(type, SIGHT);
        first = GunItemBuilder.create().setId(GUN).setAmmoCount(FIRST).setAmmoInBarrel(true).setFireMode(FireMode.SEMI)
                .putAllVirtualAttachment(sights).build().copy();
        second = GunItemBuilder.create().setId(GUN).setAmmoCount(SECOND).setAmmoInBarrel(true).setFireMode(FireMode.SEMI).build().copy();
        require(SIGHT.equals(((AbstractGunItem) first.getItem()).getAttachmentId(first, type)) && !ItemStack.matches(first, second),
                "the guns are not different");
        var round = AmmoItemBuilder.create().setId(data.getAmmoId()).setCount(1).build().copy();
        require(round.getMaxStackSize() >= LOOSE, "the loose rounds do not fit one slot");
        var inventory = player.getInventory();
        inventory.setItem(Act.STOW_FIRST.slot, first.copy());
        inventory.setItem(Act.STOW_SECOND.slot, second.copy());
        inventory.setItem(ROUNDS, round.copyWithCount(LOOSE));
        inventory.setItem(CHEST, TrialPacks.create(PackMounts.Pack.EXPEDITION));
        equipped = true;
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || stage != Stage.RUNNING && stage != Stage.CLOSING) return;
        var players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        var player = players.getFirst();
        last = player;
        long draw = IGunOperator.fromLivingEntity(player).getDataHolder().drawTimestamp;
        // Only with a gun in the hand. What TaCZ does with an empty one is not asked here.
        if (draw != lastDraw && player.getMainHandItem().getItem() instanceof AbstractGunItem) draws++;
        lastDraw = draw;
        var now = look(player);
        // The first tick after coming back.
        if (stage == Stage.RUNNING && opening > 1 && rejoined == null) {
            rejoined = compare(before, now);
            log("rejoin {} {}", opening, rejoined);
        }
        if (equipped) count(now);
        there = now;
    }

    private static There look(ServerPlayer player) {
        var operator = IGunOperator.fromLivingEntity(player);
        var items = new ArrayList<ItemStack>();
        for (int i = 0; i < CURSOR; i++) items.add(player.getInventory().getItem(i).copy());
        items.add(player.containerMenu.getCarried().copy());
        return new There(player.getInventory().selected, items, PackActions.active(player),
                operator.getSynReloadState().getStateType().isReloading() || operator.getSynIsBolting(), operator.getSynDrawCoolDown(), draws);
    }

    private static String compare(There then, There now) {
        if (then == null) return "unknown, nothing was noted on leaving";
        if (now.active) return "an action runs by itself";
        for (int i = 0; i < now.items.size(); i++) if (!ItemStack.matches(then.items.get(i), now.items.get(i)))
            return "slot " + i + " was " + then.items.get(i) + " " + then.items.get(i).getComponentsPatch() + " and is " + now.items.get(i) + " "
                    + now.items.get(i).getComponentsPatch();
        return "equal";
    }

    /** In every tick. A gun changes its place in one call, so not even one tick may show another number of them. */
    private static void count(There now) {
        var guns = now.guns();
        if (guns.size() != 2 && lost == null) lost = guns.size() + " guns in opening " + opening;
        int rounds = now.loose() + guns.stream().mapToInt(MountUseCheck::loaded).sum(), wanted = FIRST + SECOND + 2 + LOOSE - shots.get();
        // As in the reload checks a third tick is too long.
        gap = rounds == wanted ? 0 : gap + 1;
        if (gap == 3 && lost == null) lost = rounds + " rounds instead of " + wanted + " in opening " + opening;
    }

    // Observers. They only note what happens.

    /** Before anybody else cleans up and before the player is saved. After this it does not tick again. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void left(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) note(player);
    }

    /** If the server ends before it has noticed that the player left. Its last tick is over. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void stopping(ServerStoppingEvent event) {
        event.getServer().getPlayerList().getPlayers().forEach(MountUseCheck::note);
    }

    private static void note(ServerPlayer player) {
        if (stage != Stage.CLOSING || before != null) return;
        last = player;
        before = look(player);
    }

    @SubscribeEvent
    public static void fired(GunFireEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER) shots.incrementAndGet();
    }

    @SubscribeEvent
    public static void reloadStarted(GunReloadEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER && event.getEntity() instanceof ServerPlayer) reloads.incrementAndGet();
    }

    @SubscribeEvent
    public static void ended(ServerStoppedEvent event) {
        stopped = true;
    }

    private static void log(String text, Object... with) {
        LogUtils.getLogger().info("AF5 mount use " + text, with);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 mount use at " + stage + ": " + reason);
    }
}
