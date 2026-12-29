package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunReloadEvent;
import com.tacz.guns.api.item.IAmmo;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.api.item.gun.FireMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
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
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * One single-player world is left three times: during a refill of the held magazine, while a gun is being fed, and while a native reload
 * finishes. After each return everything has to be as it was, nothing may still run, and refill and reload have to work again.
 *
 * <p>The way in and out and the example slots are those of DirectReloadCheck, the host is a real UtilityHost. The first two exits open the
 * pause menu first, as a player does. The third is left at once, because TaCZ counts milliseconds and could finish during the pause.
 *
 * <p>Our own mapping is pressed inside the client and TaCZ's public client method reloads. No state is forced. Only for a hosted runner.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class UtilityLeaveCheck {
    private static final String WORLD = "utility-leave-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    /** Guns in the first slots, each with one round more in the chamber. */
    private static final int GUNS = 3, LOADED = 10;
    private static final int HELD = 5, EMPTY = 8, ROUNDS = 10, STACKS = 2, LOOSE = 40, INVENTORY = 41;
    /** The magazine starts empty and takes more than all refills move, so no refill ends by itself. */
    private static final int BOXED = 60, FULL = 40, MOVED = 3, ENOUGH = 8;
    private static final int CALM = 20, BEGIN = 60, PAUSE = 5, RELOAD = 300, PATIENCE = 400, CLIENT = 20 * 60 * 9;

    /** One thing to do with one slot. With a moment, the world is left in it. */
    private record Task(int slot, String leaveIn, boolean pause) {
        static Task whole(int slot) { return new Task(slot, null, false); }
    }

    /** What happens in each opening of the world. */
    private static final List<List<Task>> PLAN = List.of(
            List.of(new Task(HELD, "REFILL", true)),
            List.of(Task.whole(HELD), new Task(0, "FEEDING", true)),
            List.of(Task.whole(HELD), Task.whole(0), new Task(1, "FINISHING", false)),
            // The last gun reloads in any case, even if TaCZ had already loaded the second one before the exit.
            List.of(Task.whole(HELD), Task.whole(1), Task.whole(2)));

    private enum Stage { TITLE, RUNNING, CLOSING, REOPEN, CLOSED }

    private enum Step { JOINING, HOLSTER, DRAWING, REFILLING, RELOADING, PAUSING }

    /** Utility slot 0 is the first slot of the player's ender chest: unknown to TaCZ, and saved with the player by Minecraft. */
    private static final class Host extends UtilityHost {
        @Override int utilitySlots(ServerPlayer player) { return 1; }

        @Override ItemStack utility(ServerPlayer player, int index) { return player.getEnderChestInventory().getItem(index).copy(); }

        @Override void utility(ServerPlayer player, int index, ItemStack stack) { player.getEnderChestInventory().setItem(index, stack.copy()); }

        /** The body of TaczPackHost.busy. */
        @Override
        boolean weaponBusy(ServerPlayer player) {
            var operator = IGunOperator.fromLivingEntity(player);
            return operator.getSynReloadState().getStateType().isReloading() || operator.getSynIsBolting();
        }

        @Override boolean manualLoading(ServerPlayer player) { return false; }

        @Override
        public void sync(ServerPlayer player) {
            syncs.incrementAndGet();
            player.inventoryMenu.broadcastChanges();
        }

        @Override public boolean round(ItemStack stack) { return stack.getItem() instanceof IAmmo; }

        /** A bottle, so that TaCZ cannot take the magazine for ammunition. */
        @Override public boolean magazine(ItemStack stack) { return stack.is(Items.GLASS_BOTTLE); }

        @Override
        public void load(ItemStack magazine, ItemStack loose) {
            int inside = inside(magazine);
            if (inside >= FULL || loose.isEmpty()) return;
            magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(loose.copyWithCount(inside + 1))));
            loose.shrink(1);
        }

        /** Not judged here. */
        @Override public long grams(ItemStack stack) { return 0; }
    }

    @EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class Setup {
        private Setup() {}

        @SubscribeEvent
        public static void setup(FMLCommonSetupEvent event) {
            event.enqueueWork(() -> PackHost.install(new Host()));
        }
    }

    /** The server's player. Items are the inventory and then the carton. */
    private record There(int slot, List<ItemStack> items, boolean active, String reload, boolean busy, long draw, int draws) {
        int boxed() { return ReserveBox.count(items.get(INVENTORY)); }
    }

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile There there, before;
    private static volatile boolean equipped, stopped;
    private static volatile int opening = 1, capacity, longestGap;
    /** How the player came back, and the first tick in which something was wrong. */
    private static volatile String rejoined, lost;
    /** Only to ask after the end of a world whether its job is gone. */
    private static volatile ServerPlayer last;
    private static final AtomicInteger reloads = new AtomicInteger(), shots = new AtomicInteger(), syncs = new AtomicInteger();

    // Server thread, one server after the other
    private static long lastDraw;
    private static int draws, gap, lastBoxed;

    // Client thread
    private static Step step = Step.JOINING;
    private static int clientTicks, waited, calm, task, boxedBefore, reloadsBefore, missed;
    private static boolean asked;
    private static KeyMapping refillHeld;
    private static final List<String> faults = new ArrayList<>();

    private UtilityLeaveCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (stage == Stage.CLOSED || stage == Stage.CLOSING) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        if (stage == Stage.RUNNING) {
            play(mc);
        } else if (mc.screen instanceof TitleScreen title) {
            if (stage == Stage.REOPEN) {
                if (mc.getSingleplayerServer() == null) reopen(mc);
                return;
            }
            refillHeld = Arrays.stream(mc.options.keyMappings).filter(each -> each.getName().equals("key.afterfall.pack.refill_held"))
                    .findFirst().orElseThrow();
            create(mc, title);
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
        lastDraw = draws = gap = task = 0;
        next(Step.JOINING);
        stage = Stage.RUNNING;
        mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 utility leave: refused"); });
    }

    private static void play(Minecraft mc) {
        var player = mc.player;
        var now = there;
        if (player == null || mc.gameMode == null || now == null) return;
        require(player.isAlive(), "the player died");
        waited++;
        if (step == Step.PAUSING) {
            if (waited >= PAUSE) quit(mc, false);
            return;
        }
        if (step != Step.JOINING && mc.screen != null) {
            giveUp(mc, now, "a screen opened, " + mc.screen);
            return;
        }
        // Both sides, so a reload that only the client still shows is noticed as well.
        boolean calmNow = !IGunOperator.fromLivingEntity(player).getSynReloadState().getStateType().isReloading() && !now.busy && !now.active;
        var plan = PLAN.get(opening - 1);
        if (task == plan.size()) {
            // Only the last opening gets here.
            judge(mc, player, now);
            return;
        }
        var todo = plan.get(task);
        int moved = boxedBefore - now.boxed();
        switch (step) {
            case JOINING -> {
                if (!asked) {
                    asked = true;
                    var server = mc.getSingleplayerServer();
                    server.execute(() -> equip(server.getPlayerList().getPlayers().getFirst()));
                }
                if (!equipped || waited < BEGIN || mc.screen != null) {
                    require(waited < PATIENCE, "stuck while joining");
                    return;
                }
                if (opening > 1) check("equal".equals(rejoined), "opening " + opening + ": " + rejoined);
                next(Step.HOLSTER);
                select(mc, EMPTY);
            }
            // Also shows that nothing of the last step or the last world goes on.
            case HOLSTER -> {
                if (settled(agreed(player, now, EMPTY) && calmNow)) {
                    next(Step.DRAWING);
                    select(mc, todo.slot);
                } else if (waited >= PATIENCE) {
                    giveUp(mc, now, "the hand did not become empty and calm");
                }
            }
            case DRAWING -> {
                boolean gun = todo.slot != HELD;
                if (settled(agreed(player, now, todo.slot) && calmNow && (!gun || now.draws > 0 && now.draw == 0))) {
                    if (!gun) {
                        boxedBefore = now.boxed();
                        next(Step.REFILLING);
                        // The way a pressed key takes inside the game. Once.
                        KeyMapping.click(refillHeld.getKey());
                    } else if (todo.leaveIn == null && loaded(now.items.get(todo.slot)) == capacity + 1) {
                        log("opening {} gun {} was full already", opening, todo.slot);
                        done(mc);
                    } else {
                        reloadsBefore = reloads.get();
                        next(Step.RELOADING);
                        IClientPlayerGunOperator.fromLocalPlayer(player).reload();
                    }
                } else if (waited >= PATIENCE) {
                    giveUp(mc, now, "slot " + todo.slot + " was not ready");
                }
            }
            case REFILLING -> {
                if (now.active && moved >= MOVED) {
                    if (todo.leaveIn != null) {
                        leave(mc, todo);
                    } else {
                        log("opening {} refill works moved={}", opening, moved);
                        done(mc);
                    }
                } else if (waited >= BEGIN + ENOUGH * PackActions.REFILL_TICKS) {
                    giveUp(mc, now, "the refill did not run");
                }
            }
            case RELOADING -> {
                boolean begun = reloads.get() > reloadsBefore;
                if (todo.leaveIn != null && now.reload.endsWith("_" + todo.leaveIn)) {
                    leave(mc, todo);
                } else if (todo.leaveIn == null && settled(begun && calmNow && agreed(player, now, todo.slot)
                        && loaded(now.items.get(todo.slot)) == capacity + 1)) {
                    log("opening {} reload works gun={}", opening, todo.slot);
                    done(mc);
                } else if (!begun && waited >= BEGIN || waited >= RELOAD) {
                    giveUp(mc, now, begun ? "the reload did not get there" : "the reload did not begin");
                }
            }
            case PAUSING -> { }
        }
    }

    private static void done(Minecraft mc) {
        task++;
        next(Step.HOLSTER);
        select(mc, EMPTY);
    }

    private static void leave(Minecraft mc, Task todo) {
        if (todo.pause) {
            next(Step.PAUSING);
            mc.pauseGame(false);
        } else {
            quit(mc, false);
        }
    }

    private static void giveUp(Minecraft mc, There now, String reason) {
        fault("opening " + opening + " task " + task + ": " + reason + ", " + step + " after " + waited + ", server slot " + now.slot
                + " active " + now.active + " reload " + now.reload + " draw " + now.draw + " draws " + now.draws);
        quit(mc, true);
    }

    /** All that has to be true at the end. Every failed point is named. */
    private static void judge(Minecraft mc, LocalPlayer player, There now) {
        // The last task asked for an empty hand, so wait until both sides have it.
        if (!settled(agreed(player, now, EMPTY) && !now.busy && !now.active)) {
            if (waited >= PATIENCE) giveUp(mc, now, "not calm at the end");
            return;
        }
        for (int i = 0; i < GUNS; i++) check(loaded(now.items.get(i)) == capacity + 1, "gun " + i + " has " + loaded(now.items.get(i)));
        check(loose(now.items) == STACKS * LOOSE - GUNS * (capacity - LOADED), "loose rounds " + loose(now.items));
        check(syncs.get() == BOXED - now.boxed(), "syncs " + syncs.get() + " for " + (BOXED - now.boxed()));
        for (int i = 0; i < INVENTORY; i++)
            if (i >= GUNS && i != HELD && (i < ROUNDS || i >= ROUNDS + STACKS)) check(now.items.get(i).isEmpty(), "slot " + i + " has " + now.items.get(i));
        log("total openings={} reloads={} shots={} syncs={} carton={} magazine={} loose={} longestGap={}", opening, reloads.get(), shots.get(),
                syncs.get(), now.boxed(), inside(now.items.get(HELD)), loose(now.items), longestGap);
        quit(mc, true);
    }

    /** The same calls as the pause menu. The second one returns when the server has saved and ended. */
    private static void quit(Minecraft mc, boolean end) {
        before = null;
        stage = Stage.CLOSING;
        mc.level.disconnect();
        mc.disconnect(new TitleScreen());
        require(stopped, "the server did not end");
        // The server thread is over, so its map can be read here.
        check(last != null && !PackActions.active(last), "opening " + opening + ": a refill outlived its world");
        last = null;
        check(before != null, "opening " + opening + ": nothing was noted on leaving");
        if (!end) {
            var todo = PLAN.get(opening - 1).get(task);
            boolean hit = before != null && (todo.slot == HELD ? before.active : before.reload.endsWith("_" + todo.leaveIn));
            if (!hit) missed++;
            log("leave {} moment={} hit={} active={} reload={} carton={} magazine={} gun={} loose={}", opening, todo.leaveIn, hit,
                    before == null ? "?" : before.active, before == null ? "?" : before.reload, before == null ? "?" : before.boxed(),
                    before == null ? "?" : inside(before.items.get(HELD)),
                    before == null || todo.slot == HELD ? "-" : loaded(before.items.get(todo.slot)), before == null ? "?" : loose(before.items));
            mc.setScreen(new TitleScreen());
            // Only now, because the client keeps running while it waits for the server.
            stage = Stage.REOPEN;
            return;
        }
        check(shots.get() == 0, "shots " + shots.get());
        check(lost == null, "" + lost);
        log("end faults={}", faults);
        log("{}", !faults.isEmpty() ? "FAILED" : missed > 0 ? "INCONCLUSIVE " + missed + " of 3 exits missed their moment"
                : "PASS nothing lost, doubled or left running after three exits");
        stage = Stage.CLOSED;
        mc.stop();
    }

    private static void next(Step to) {
        waited = calm = 0;
        step = to;
    }

    private static boolean settled(boolean now) {
        calm = now ? calm + 1 : 0;
        return calm > CALM;
    }

    /** Whether both sides hold this slot, and exactly the same in every slot of the inventory. */
    private static boolean agreed(LocalPlayer player, There now, int slot) {
        return now.slot == slot && player.getInventory().selected == slot && IntStream.range(0, INVENTORY)
                .allMatch(i -> ItemStack.matches(now.items.get(i), player.getInventory().getItem(i)));
    }

    private static void check(boolean ok, String reason) {
        if (!ok) fault(reason);
    }

    private static void fault(String reason) {
        if (!faults.contains(reason)) faults.add(reason);
    }

    // Each place by itself. A sum over all would hide a round that moved to the wrong one.

    /** Magazine and chamber. */
    private static int loaded(ItemStack stack) {
        return stack.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : -1;
    }

    private static int inside(ItemStack magazine) {
        return magazine.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne().getCount();
    }

    private static int loose(List<ItemStack> items) {
        return IntStream.range(ROUNDS, ROUNDS + STACKS).map(slot -> items.get(slot).getCount()).sum();
    }

    // Server thread

    private static void equip(ServerPlayer player) {
        require(player.server.isSingleplayer() && !player.server.isPublished(), "not a closed single-player world");
        require(AfterfallConfig.ALPHA5_LOGISTICS.get(), "alpha5Logistics is off");
        require(PackHost.current() instanceof Host, "another host");
        var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
        capacity = data.getAmmoAmount();
        require(capacity > LOADED && GUNS * (capacity - LOADED) <= STACKS * LOOSE, GUN + " does not suit this check, " + capacity);
        var inventory = player.getInventory();
        for (int i = 0; i < GUNS; i++) inventory.setItem(i, GunItemBuilder.create().setId(GUN).setAmmoCount(LOADED).setAmmoInBarrel(true)
                .setFireMode(FireMode.SEMI).build().copy());
        var round = AmmoItemBuilder.create().setId(data.getAmmoId()).setCount(1).build().copy();
        require(round.getMaxStackSize() >= LOOSE, "the loose rounds do not fit one slot");
        for (int i = 0; i < STACKS; i++) inventory.setItem(ROUNDS + i, round.copyWithCount(LOOSE));
        inventory.setItem(HELD, new ItemStack(Items.GLASS_BOTTLE));
        var box = ReserveBox.empty(0);
        for (int i = 0; i < BOXED; i++) ReserveBox.put(box, round.copy());
        require(ReserveBox.count(box) == BOXED, "the carton took " + ReserveBox.count(box));
        player.getEnderChestInventory().setItem(0, box);
        lastBoxed = BOXED;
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
        if (server.isDedicatedServer() || stage != Stage.RUNNING && stage != Stage.CLOSING) return;
        var players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        var player = players.getFirst();
        last = player;
        long draw = IGunOperator.fromLivingEntity(player).getDataHolder().drawTimestamp;
        if (draw != lastDraw) draws++;
        lastDraw = draw;
        var now = look(player);
        // The first tick after coming back.
        if (stage == Stage.RUNNING && opening > 1 && rejoined == null) {
            rejoined = compare(before, now);
            log("rejoin {} {} carton={} magazine={} loose={}", opening, rejoined, now.boxed(), inside(now.items.get(HELD)), loose(now.items));
        }
        if (equipped) count(now);
        there = now;
    }

    private static There look(ServerPlayer player) {
        var operator = IGunOperator.fromLivingEntity(player);
        var items = new ArrayList<ItemStack>();
        for (int i = 0; i < INVENTORY; i++) items.add(player.getInventory().getItem(i).copy());
        items.add(player.getEnderChestInventory().getItem(0).copy());
        var state = operator.getSynReloadState().getStateType();
        return new There(player.getInventory().selected, items, PackActions.active(player), String.valueOf(state),
                state.isReloading() || operator.getSynIsBolting(), operator.getSynDrawCoolDown(), draws);
    }

    private static String compare(There then, There now) {
        if (then == null) return "unknown, nothing was noted on leaving";
        if (now.active) return "a refill runs by itself";
        if (now.busy) return "TaCZ is still busy, " + now.reload;
        for (int i = 0; i < now.items.size(); i++) if (!ItemStack.matches(then.items.get(i), now.items.get(i)))
            return (i < INVENTORY ? "slot " + i : "the carton") + " was " + then.items.get(i) + " and is " + now.items.get(i);
        return "equal";
    }

    private static void count(There now) {
        int boxed = now.boxed(), magazine = inside(now.items.get(HELD)), own = loose(now.items);
        for (int i = 0; i < GUNS; i++) own += loaded(now.items.get(i));
        var where = " in opening " + opening + ", reload " + now.reload;
        // The refill writes both in one call, so not even one tick may differ.
        if (boxed + magazine != BOXED && lost == null) lost = "carton " + boxed + " and magazine " + magazine + where;
        if (now.busy && boxed != lastBoxed && lost == null) lost = "a round was refilled while TaCZ was busy" + where;
        lastBoxed = boxed;
        // As in the other reload checks a third tick is too long. It starts again at 0 after coming back.
        gap = own == GUNS * (LOADED + 1) + STACKS * LOOSE ? 0 : gap + 1;
        if (gap > longestGap) longestGap = gap;
        if (gap == 3 && lost == null) lost = "TaCZ's own rounds are " + own + where;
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
        event.getServer().getPlayerList().getPlayers().forEach(UtilityLeaveCheck::note);
    }

    private static void note(ServerPlayer player) {
        if (stage != Stage.CLOSING || before != null) return;
        last = player;
        before = look(player);
    }

    @SubscribeEvent
    public static void reloadStarted(GunReloadEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER && event.getEntity() instanceof ServerPlayer) reloads.incrementAndGet();
    }

    @SubscribeEvent
    public static void fired(GunFireEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER) shots.incrementAndGet();
    }

    @SubscribeEvent
    public static void ended(ServerStoppedEvent event) {
        stopped = true;
    }

    private static void log(String text, Object... with) {
        LogUtils.getLogger().info("AF5 utility leave " + text, with);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 utility leave at " + stage + ": " + reason);
    }
}
