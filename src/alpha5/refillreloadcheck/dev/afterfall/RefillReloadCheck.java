package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunFinishReloadEvent;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunReloadEvent;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.api.item.gun.FireMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * A native TaCZ reload while "refill all" is running, in a new single-player world. RF1 could not show this, because TaCZ does not tick
 * the player of a GameTest. The refill has to stop before it takes another round out of the box. Only for a hosted runner.
 *
 * <p>For each of three guns: one press of our own refill mapping inside the client, then one call of TaCZ's public client method for a
 * reload, as in the passed sprint reload check. Nothing else is pressed, no state is forced and no round is set after the start.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class RefillReloadCheck {
    private static final String WORLD = "refill-reload-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    /** One gun for each case, in the first slots. Each has one round more in the chamber. */
    private static final int CASES = 3, LOADED = 10, BOXED = 60, LOOSE = 40;
    private static final int MAGAZINE = 4, EMPTY = 8, BOX = 9, ROUNDS = 10, MORE = 11;
    /** Rounds refilled before the reload, and after how many it comes even if the wanted moment was not seen. */
    private static final int MOVED = 3, ENOUGH = 6;
    /** Ticks of calm, until the refill or the reload has to begin, for a reload, for any other step, and for the whole check. */
    private static final int CALM = 20, BEGIN = 60, RELOAD = 300, PATIENCE = 400, CLIENT = 20 * 60 * 6;

    private enum Stage { TITLE, RUNNING, CLOSING, CLOSED }

    private enum Step { JOINING, HOLSTER, DRAWING, REFILLING, RELOADING, AFTER }

    /** The server's player after its tick. */
    private record There(int tick, int slot, List<ItemStack> items, boolean active, int lastRound, boolean reloading, boolean bolting,
                         long draw, int draws) {}

    /** The server in the moment TaCZ starts the reload. The next round of the refill is due in so many ticks, 1 is the closest. */
    private record Cut(int tick, int box, int magazine, boolean active, int due) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile There there;
    private static volatile Cut cut;
    private static volatile boolean equipped, stopped;
    private static volatile int capacity, stoppedAfter = -1, longestGap;
    /** The first tick in which rounds were wrong, and the first round taken after a reload had begun. */
    private static volatile String lost, extra;
    /** On the server only, never reset. */
    private static final AtomicInteger refills = new AtomicInteger(), started = new AtomicInteger(), finished = new AtomicInteger(),
            shots = new AtomicInteger();

    // Server thread
    private static long lastDraw;
    private static int draws, lastBox = BOXED, lastRound, gap;
    private static boolean wasActive;

    // Client thread
    private static Step step = Step.JOINING;
    private static int clientTicks, waited, calm, current, boxBefore, closest;
    private static boolean asked, seenReloading;
    private static KeyMapping refill;
    private static final List<String> faults = new ArrayList<>();

    private RefillReloadCheck() {}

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
            refill = Arrays.stream(mc.options.keyMappings).filter(each -> each.getName().equals("key.afterfall.pack.refill_all"))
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

    private static void play(Minecraft mc) {
        var player = mc.player;
        var now = there;
        if (player == null || mc.gameMode == null || now == null) return;
        require(player.isAlive(), "the player died");
        waited++;
        boolean reloading = IGunOperator.fromLivingEntity(player).getSynReloadState().getStateType().isReloading();
        boolean calmNow = !reloading && !now.reloading && !now.bolting && !now.active;
        if (step != Step.JOINING && mc.screen != null) {
            giveUp(mc, player, now, "a screen opened, " + mc.screen);
            return;
        }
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
                next(Step.HOLSTER);
                select(mc, EMPTY);
            }
            case HOLSTER -> {
                if (settled(agreed(player, now, EMPTY) && calmNow)) {
                    next(Step.DRAWING);
                    select(mc, current);
                } else if (waited >= PATIENCE) {
                    giveUp(mc, player, now, "the hand did not become empty");
                }
            }
            case DRAWING -> {
                if (settled(agreed(player, now, current) && calmNow && now.draws > 0 && now.draw == 0 && cut == null)) {
                    boxBefore = box(now.items);
                    seenReloading = false;
                    next(Step.REFILLING);
                    // The way a pressed key takes inside the game. Once.
                    KeyMapping.click(refill.getKey());
                } else if (waited >= PATIENCE) {
                    giveUp(mc, player, now, "the gun was not drawn");
                }
            }
            case REFILLING -> {
                int moved = boxBefore - box(now.items);
                // Right before the next round is due. The server may be a tick further, so the event below says what was really hit.
                boolean last = now.tick - now.lastRound == PackActions.REFILL_TICKS - 1;
                if (now.active && (moved >= MOVED && last || moved >= ENOUGH)) {
                    next(Step.RELOADING);
                    IClientPlayerGunOperator.fromLocalPlayer(player).reload();
                } else if (waited >= BEGIN + ENOUGH * PackActions.REFILL_TICKS) {
                    giveUp(mc, player, now, "the refill did not run");
                }
            }
            case RELOADING -> {
                seenReloading |= reloading;
                if (started.get() == current && waited >= BEGIN) giveUp(mc, player, now, "the reload did not begin");
                else if (finished.get() > current && calmNow && agreed(player, now, current)) next(Step.AFTER);
                else if (waited >= RELOAD) giveUp(mc, player, now, "the reload did not end");
            }
            case AFTER -> {
                // Long enough for four more rounds, if the refill went on by itself.
                if (settled(agreed(player, now, current) && calmNow)) finish(mc, player, now);
                else if (waited >= PATIENCE) giveUp(mc, player, now, "not calm after the reload");
            }
        }
    }

    private static void finish(Minecraft mc, LocalPlayer player, There now) {
        var at = cut;
        int gun = loaded(now.items.get(current)), box = box(now.items), magazine = inside(now.items);
        log("case {} due={} active={} moved={} box={}->{} magazine={}->{} stoppedAfter={} gun={} loose={} clientReloading={}", current, at.due,
                at.active, boxBefore - at.box, at.box, box, at.magazine, magazine, stoppedAfter, gun, loose(now.items), seenReloading);
        check(at.active, "case " + current + ": no refill was running when the reload began, so it proves nothing");
        check(box == at.box && magazine == at.magazine, "case " + current + ": box or magazine changed after the reload began");
        check(seenReloading, "case " + current + ": the client never showed the reload");
        for (int i = 0; i < CASES; i++)
            check(loaded(now.items.get(i)) == (i <= current ? capacity : LOADED) + 1, "case " + current + ": gun " + i + " has "
                    + loaded(now.items.get(i)));
        if (at.active && at.due == 1) closest++;
        if (++current == CASES) {
            judge(mc, player, now);
            return;
        }
        next(Step.HOLSTER);
        select(mc, EMPTY);
    }

    private static void giveUp(Minecraft mc, LocalPlayer player, There now, String reason) {
        fault("case " + current + ": " + reason + ", " + step + " after " + waited + ", server slot " + now.slot + " active " + now.active
                + " reloading " + now.reloading + " draw " + now.draw + " draws " + now.draws + ", window active " + mc.isWindowActive());
        judge(mc, player, now);
    }

    /** All that has to be true at the end. Every failed point is named. */
    private static void judge(Minecraft mc, LocalPlayer player, There now) {
        check(refills.get() == CASES, "refills " + refills.get());
        check(started.get() == CASES && finished.get() == CASES, "reloads " + started.get() + " begun and " + finished.get() + " ended");
        check(shots.get() == 0, "shots " + shots.get());
        check(lost == null, "rounds were not conserved, " + lost);
        check(extra == null, "a round was taken after the reload had begun, " + extra);
        for (int i = 0; i < now.items.size(); i++) {
            var item = now.items.get(i);
            check(ItemStack.matches(item, player.getInventory().getItem(i)), "client and server differ in slot " + i);
            if (i >= CASES && i != MAGAZINE && i != BOX && i != ROUNDS && i != MORE) check(item.isEmpty(), "slot " + i + " has " + item);
        }
        log("total refills={} reloads={}/{} shots={} box={} magazine={} loose={} longestGap={} closest={}", refills.get(), started.get(),
                finished.get(), shots.get(), box(now.items), inside(now.items), loose(now.items), longestGap, closest);
        quit(mc);
    }

    /** The same calls as the pause menu. The second one returns when the server has saved and ended. */
    private static void quit(Minecraft mc) {
        stage = Stage.CLOSING;
        mc.level.disconnect();
        mc.disconnect(new TitleScreen());
        require(stopped, "the server did not end");
        log("end faults={}", faults);
        log("{}", !faults.isEmpty() ? "FAILED"
                : closest == 0 ? "INCONCLUSIVE no reload began right before the next round" : "PASS a native reload stops the refill first");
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

    /** Whether both sides hold this slot, and exactly the same in every slot. */
    private static boolean agreed(LocalPlayer player, There now, int slot) {
        if (now.slot != slot || player.getInventory().selected != slot) return false;
        for (int i = 0; i < now.items.size(); i++)
            if (!ItemStack.matches(now.items.get(i), player.getInventory().getItem(i))) return false;
        return true;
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

    private static int box(List<ItemStack> items) {
        return ReserveBox.count(items.get(BOX));
    }

    private static int inside(List<ItemStack> items) {
        return items.get(MAGAZINE).getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne().getCount();
    }

    private static int loose(List<ItemStack> items) {
        return items.get(ROUNDS).getCount() + items.get(MORE).getCount();
    }

    // Server thread

    private static void equip(ServerPlayer player) {
        require(player.server.isSingleplayer() && !player.server.isPublished(), "not a closed single-player world");
        require(AfterfallConfig.ALPHA5_LOGISTICS.get(), "alpha5Logistics is off");
        require(PackHost.current() instanceof TaczPackHost, "another host");
        var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
        capacity = data.getAmmoAmount();
        require(capacity > LOADED && CASES * (capacity - LOADED) <= 2 * LOOSE, GUN + " does not suit this check, " + capacity);
        // The magazine must never be full before the last reload, or the refill would end by itself.
        require(CASES * (ENOUGH + 2) < FieldMagazine.CAPACITY, "the magazine is too small");
        var inventory = player.getInventory();
        for (int i = 0; i < CASES; i++) inventory.setItem(i, GunItemBuilder.create().setId(GUN).setAmmoCount(LOADED).setAmmoInBarrel(true)
                .setFireMode(FireMode.SEMI).build().copy());
        var round = AmmoItemBuilder.create().setId(data.getAmmoId()).setCount(1).build().copy();
        require(round.getMaxStackSize() >= LOOSE, "the loose rounds do not fit one slot");
        inventory.setItem(ROUNDS, round.copyWithCount(LOOSE));
        inventory.setItem(MORE, round.copyWithCount(LOOSE));
        inventory.setItem(MAGAZINE, new ItemStack(BuiltInRegistries.ITEM.get(PackMounts.id("field_magazine"))));
        var box = ReserveBox.empty(0);
        for (int i = 0; i < BOXED; i++) ReserveBox.put(box, round.copy());
        require(ReserveBox.count(box) == BOXED, "the box took " + ReserveBox.count(box));
        inventory.setItem(BOX, box);
        equipped = true;
    }

    /** Minecraft's own packet for another hotbar slot. TaCZ's client then notices the gun and draws it by itself. */
    private static void select(Minecraft mc, int slot) {
        var server = mc.getSingleplayerServer();
        server.execute(() -> {
            var player = server.getPlayerList().getPlayers().getFirst();
            draws = 0;
            cut = null;
            stoppedAfter = -1;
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
        int tick = server.getTickCount();
        long draw = operator.getDataHolder().drawTimestamp;
        if (draw != lastDraw) draws++;
        lastDraw = draw;
        var items = items(player.getInventory());
        boolean active = PackActions.active(player);
        if (active && !wasActive) refills.incrementAndGet();
        wasActive = active;
        if (equipped) count(items, tick, active);
        there = new There(tick, player.getInventory().selected, items, active, lastRound,
                operator.getSynReloadState().getStateType().isReloading(), operator.getSynIsBolting(), operator.getSynDrawCoolDown(), draws);
    }

    private static void count(List<ItemStack> items, int tick, boolean active) {
        int box = box(items), magazine = inside(items), guns = loose(items);
        for (int i = 0; i < CASES; i++) guns += loaded(items.get(i));
        if (box != lastBox) lastRound = tick;
        lastBox = box;
        // The refill writes both in one call, so not even one tick may differ.
        if (box + magazine != BOXED && lost == null) lost = "box " + box + " and magazine " + magazine + " at tick " + tick;
        // Whether TaCZ takes and loads in the same tick is only measured. As in the sprint reload check a third tick is too long.
        gap = guns == CASES * (LOADED + 1) + 2 * LOOSE ? 0 : gap + 1;
        if (gap > longestGap) longestGap = gap;
        if (gap == 3 && lost == null) lost = "guns and loose rounds are " + guns + " at tick " + tick;
        var at = cut;
        if (at == null) return;
        if (!active && stoppedAfter < 0) stoppedAfter = tick - at.tick;
        if (box != at.box && extra == null) extra = "box " + at.box + " to " + box + ", " + (tick - at.tick) + " ticks later, due=" + at.due;
    }

    private static List<ItemStack> items(Inventory inventory) {
        var all = new ArrayList<ItemStack>();
        for (int i = 0; i < inventory.getContainerSize(); i++) all.add(inventory.getItem(i).copy());
        return all;
    }

    // Observers. They only note what happens.

    @SubscribeEvent
    public static void reloadStarted(GunReloadEvent event) {
        if (stage != Stage.RUNNING || event.getLogicalSide() != LogicalSide.SERVER || !(event.getEntity() instanceof ServerPlayer player)) return;
        started.incrementAndGet();
        var items = items(player.getInventory());
        int tick = player.server.getTickCount();
        cut = new Cut(tick, box(items), inside(items), PackActions.active(player), lastRound + PackActions.REFILL_TICKS - tick);
    }

    @SubscribeEvent
    public static void reloadEnded(GunFinishReloadEvent event) {
        if (stage == Stage.RUNNING && event.getLogicalSide() == LogicalSide.SERVER && event.getEntity() instanceof ServerPlayer)
            finished.incrementAndGet();
    }

    @SubscribeEvent
    public static void fired(GunFireEvent event) {
        if (stage == Stage.RUNNING && event.getLogicalSide() == LogicalSide.SERVER) shots.incrementAndGet();
    }

    @SubscribeEvent
    public static void ended(ServerStoppedEvent event) {
        stopped = true;
    }

    private static void log(String text, Object... with) {
        LogUtils.getLogger().info("AF5 refill reload " + text, with);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 refill reload at " + stage + ": " + reason);
    }
}
