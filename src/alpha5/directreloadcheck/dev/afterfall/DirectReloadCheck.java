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
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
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
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * RefillReloadCheck again, with the rounds coming out of small cartons that lie directly in utility slots, and with the world left and
 * opened again during a refill. A loose carton lies in the inventory all the time and must keep its rounds. Only for a hosted runner.
 *
 * <p>Case 0 to 2 and 4: "refill all" runs and TaCZ reloads natively. Case 3: the held magazine is refilled, the gun is selected instead
 * and reloads, and "refill all" is pressed during that reload. Between 3 and 4 the world is left while a refill runs.
 *
 * <p>Our own mappings are pressed inside the client and TaCZ's public client method reloads. No state is forced and no round is set after
 * the start. Loading loose rounds by hand is not part of this check. Only the stand-in of DirectSlotCheck covers it.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class DirectReloadCheck {
    private static final String WORLD = "direct-reload-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    /** One gun for each case, in the first slots. Each has one round more in the chamber. */
    private static final int CASES = 5, HELD_CASE = 3, LOADED = 10;
    private static final int HELD = 5, EMPTY = 8, LOOSE_BOX = 9, ROUNDS = 10, STACKS = 3, FIRST = 13, SECOND = 14, INVENTORY = 41;
    /** Example numbers, as in DirectSlotCheck. */
    private static final int UTILITY = 200, SLOTS = 4, VEST = 38;
    /** The first carton runs out during a case, so the refill has to find the second one and not the loose one. */
    private static final int SMALL = 5, BOXED = 60, DECOY = 40, LOOSE = 40;
    /** Rounds refilled before the interruption, and after how many it comes even if the wanted moment was not seen. */
    private static final int MOVED = 3, ENOUGH = 6;
    /** Ticks of calm, until something has to begin, of a reload after the refused key, for a reload, for a step, and for everything. */
    private static final int CALM = 20, BEGIN = 60, OVERLAP = 10, RELOAD = 300, PATIENCE = 400, CLIENT = 20 * 60 * 9;

    private enum Stage { TITLE, RUNNING, CLOSING, REOPEN, CLOSED }

    private enum Step { JOINING, HOLSTER, HOLDING, HELD_REFILL, DRAWING, REFILLING, RELOADING, AFTER, LEAVING }

    /**
     * The trial's slots and TaCZ's state. The utility slots are the first ones of the player's own ender chest: outside the inventory,
     * unknown to TaCZ, and saved with the player by Minecraft. A private build has its own slots and saves them itself.
     */
    private static final class Host extends TrialPacks.Host {
        /**
         * Equipped small cartons, never another one. The two magazines are listed so that there is a refill during which a gun can be
         * held at all. That is this check's choice, not a rule for the key. The held magazine of case 3 is not listed.
         */
        @Override
        public IntStream storage(ServerPlayer player) {
            int slots = worn(player).is(Items.IRON_CHESTPLATE) ? SLOTS : 0;
            return IntStream.concat(IntStream.range(UTILITY, UTILITY + slots)
                    .filter(slot -> read(player, slot).is(ReserveBox.empty(0).getItem())), IntStream.of(FIRST, SECOND));
        }

        @Override
        public ItemStack read(ServerPlayer player, int slot) {
            return slot < UTILITY ? super.read(player, slot) : player.getEnderChestInventory().getItem(slot - UTILITY).copy();
        }

        @Override
        public void write(ServerPlayer player, int slot, ItemStack stack) {
            if (slot < UTILITY) super.write(player, slot, stack);
            else player.getEnderChestInventory().setItem(slot - UTILITY, stack.copy());
        }

        @Override
        public void sync(ServerPlayer player) {
            super.sync(player);
            syncs.incrementAndGet();
        }

        /** The same two questions as TaczPackHost, which is left out because it installs itself. */
        @Override
        public boolean locked(ServerPlayer player) {
            var operator = IGunOperator.fromLivingEntity(player);
            return operator.getSynReloadState().getStateType().isReloading() || operator.getSynIsBolting();
        }

        /** No gun is stowed here. */
        @Override public Optional<PackMounts.Size> size(ItemStack gun) { return Optional.empty(); }
    }

    @EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class Setup {
        private Setup() {}

        @SubscribeEvent
        public static void setup(FMLCommonSetupEvent event) {
            event.enqueueWork(() -> PackHost.install(new Host()));
        }
    }

    /** The server's player after its tick. Items are the inventory, cartons the utility slots. */
    private record There(int tick, int slot, List<ItemStack> items, List<ItemStack> cartons, boolean active, int lastRound,
                         boolean reloading, boolean bolting, long draw, int draws) {}

    /** The server in the moment TaCZ starts the reload. The next round of the refill is due in so many ticks, 1 is the closest. */
    private record Cut(int tick, int boxed, int magazines, boolean active, int due) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile There there;
    private static volatile Cut cut;
    private static volatile boolean equipped, stopped;
    private static volatile int opening = 1, capacity, stoppedAfter = -1, longestGap, switched;
    /** Everything as the player left, and how it came back. */
    private static volatile List<ItemStack> before;
    private static volatile String rejoined;
    /** The first tick in which rounds were wrong, and the first round taken after a reload had begun. */
    private static volatile String lost, extra;
    /** On the server only, never reset. */
    private static final AtomicInteger refills = new AtomicInteger(), started = new AtomicInteger(), finished = new AtomicInteger(),
            shots = new AtomicInteger(), syncs = new AtomicInteger();

    // Server thread, one server after the other
    private static long lastDraw;
    private static int draws, lastBoxed, lastRound, gap;
    private static boolean wasActive;

    // Client thread
    private static Step step = Step.JOINING;
    private static int clientTicks, waited, calm, current, boxedBefore, closest, pressed;
    private static boolean asked, seenReloading, overlapped;
    private static KeyMapping refillAll, refillHeld;
    private static final List<String> faults = new ArrayList<>();

    private DirectReloadCheck() {}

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
                if (mc.getSingleplayerServer() != null) return;
                reopen(mc);
                return;
            }
            for (var id : List.of("tacz", "neoforge"))
                log("mod {} version={}", id, ModList.get().getModContainerById(id).orElseThrow().getModInfo().getVersion());
            refillAll = mapping(mc, "refill_all");
            refillHeld = mapping(mc, "refill_held");
            create(mc, title);
        }
    }

    private static KeyMapping mapping(Minecraft mc, String name) {
        return Arrays.stream(mc.options.keyMappings).filter(each -> each.getName().equals("key.afterfall.pack." + name))
                .findFirst().orElseThrow();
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
        opening = 2;
        there = null;
        cut = null;
        stoppedAfter = -1;
        stopped = false;
        lastDraw = draws = lastRound = gap = 0;
        wasActive = false;
        next(Step.JOINING);
        stage = Stage.RUNNING;
        mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 direct reload: refused"); });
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
        int moved = boxedBefore - boxed(now.cartons);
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
                    if (current > HELD_CASE && opening == 1) {
                        press(refillAll, now, Step.LEAVING);
                    } else {
                        next(current == HELD_CASE ? Step.HOLDING : Step.DRAWING);
                        select(mc, current == HELD_CASE ? HELD : current);
                    }
                } else if (waited >= PATIENCE) {
                    giveUp(mc, player, now, "the hand did not become empty");
                }
            }
            case HOLDING -> {
                if (settled(agreed(player, now, HELD) && calmNow)) press(refillHeld, now, Step.HELD_REFILL);
                else if (waited >= PATIENCE) giveUp(mc, player, now, "the magazine is not in the hand");
            }
            case HELD_REFILL -> {
                if (now.active && moved >= MOVED) {
                    next(Step.DRAWING);
                    select(mc, current);
                } else if (waited >= BEGIN + ENOUGH * PackActions.REFILL_TICKS) {
                    giveUp(mc, player, now, "the refill of the held magazine did not run");
                }
            }
            case DRAWING -> {
                if (settled(agreed(player, now, current) && calmNow && now.draws > 0 && now.draw == 0 && cut == null)) {
                    if (current == HELD_CASE) {
                        check(boxed(now.cartons) == switched, "the held refill took " + (switched - boxed(now.cartons))
                                + " more after another slot was selected");
                        reload(player);
                    } else {
                        press(refillAll, now, Step.REFILLING);
                    }
                } else if (waited >= PATIENCE) {
                    giveUp(mc, player, now, "the gun was not drawn");
                }
            }
            case REFILLING -> {
                // Right before the next round is due. The server may be a tick further, so the event below says what was really hit.
                boolean last = now.tick - now.lastRound == PackActions.REFILL_TICKS - 1;
                if (now.active && (moved >= MOVED && last || moved >= ENOUGH)) reload(player);
                else if (waited >= BEGIN + ENOUGH * PackActions.REFILL_TICKS) giveUp(mc, player, now, "the refill did not run");
            }
            case RELOADING -> {
                seenReloading |= reloading;
                if (current == HELD_CASE && reloading && now.reloading && pressed < 0) {
                    pressed = waited;
                    // Has to be refused. Pressed once, on purpose.
                    KeyMapping.click(refillAll.getKey());
                }
                if (pressed >= 0 && waited == pressed + OVERLAP) overlapped = now.reloading && !now.active;
                if (started.get() == current && waited >= BEGIN) giveUp(mc, player, now, "the reload did not begin");
                else if (finished.get() > current && calmNow && agreed(player, now, current)) next(Step.AFTER);
                else if (waited >= RELOAD) giveUp(mc, player, now, "the reload did not end");
            }
            case AFTER -> {
                // Long enough for four more rounds, if the refill went on by itself.
                if (settled(agreed(player, now, current) && calmNow)) finish(mc, player, now);
                else if (waited >= PATIENCE) giveUp(mc, player, now, "not calm after the reload");
            }
            case LEAVING -> {
                if (now.active && moved >= MOVED) {
                    log("leaving active={} moved={} cartons={} magazines={}", now.active, moved, boxed(now.cartons), magazines(now.items));
                    quit(mc, false);
                } else if (waited >= BEGIN + ENOUGH * PackActions.REFILL_TICKS) {
                    giveUp(mc, player, now, "no refill to leave during");
                }
            }
        }
    }

    /** The way a pressed key takes inside the game. Once. */
    private static void press(KeyMapping key, There now, Step then) {
        boxedBefore = boxed(now.cartons);
        next(then);
        KeyMapping.click(key.getKey());
    }

    private static void reload(LocalPlayer player) {
        seenReloading = overlapped = false;
        pressed = -1;
        next(Step.RELOADING);
        IClientPlayerGunOperator.fromLocalPlayer(player).reload();
    }

    private static void finish(Minecraft mc, LocalPlayer player, There now) {
        var at = cut;
        boolean held = current == HELD_CASE;
        int boxed = boxed(now.cartons), magazines = magazines(now.items);
        log("case {} route={} due={} active={} moved={} cartons={}->{} magazines={}->{} stoppedAfter={} gun={} loose={} decoy={} overlapped={}",
                current, held ? "held" : "all", at.due, at.active, boxedBefore - at.boxed, at.boxed, boxed, at.magazines, magazines,
                stoppedAfter, loaded(now.items.get(current)), loose(now.items), ReserveBox.count(now.items.get(LOOSE_BOX)), overlapped);
        if (held) {
            check(!at.active, "case " + current + ": the held refill still ran when the reload began");
            check(overlapped, "case " + current + ": the key did not fall into the reload, or a refill started, so it proves nothing");
        } else {
            check(at.active, "case " + current + ": no refill was running when the reload began, so it proves nothing");
            if (at.active && at.due == 1) closest++;
        }
        check(boxed == at.boxed && magazines == at.magazines, "case " + current + ": cartons or magazines changed after the reload began");
        check(seenReloading, "case " + current + ": the client never showed the reload");
        for (int i = 0; i < CASES; i++)
            check(loaded(now.items.get(i)) == (i <= current ? capacity : LOADED) + 1, "case " + current + ": gun " + i + " has "
                    + loaded(now.items.get(i)));
        if (++current == CASES) {
            judge(mc, player, now);
            return;
        }
        next(Step.HOLSTER);
        select(mc, EMPTY);
    }

    private static void giveUp(Minecraft mc, LocalPlayer player, There now, String reason) {
        fault("case " + current + " opening " + opening + ": " + reason + ", " + step + " after " + waited + ", server slot " + now.slot
                + " active " + now.active + " reloading " + now.reloading + " draw " + now.draw + " draws " + now.draws
                + ", window active " + mc.isWindowActive());
        judge(mc, player, now);
    }

    /** All that has to be true at the end. Every failed point is named. */
    private static void judge(Minecraft mc, LocalPlayer player, There now) {
        // One for each case, and the one during which the world was left.
        check(refills.get() == CASES + 1, "refills " + refills.get());
        check(started.get() == CASES && finished.get() == CASES, "reloads " + started.get() + " begun and " + finished.get() + " ended");
        check(shots.get() == 0, "shots " + shots.get());
        check(syncs.get() == SMALL + BOXED - boxed(now.cartons), "syncs " + syncs.get() + " for " + (SMALL + BOXED - boxed(now.cartons)));
        check(lost == null, "rounds were not conserved, " + lost);
        check(extra == null, "a round was taken after the reload had begun, " + extra);
        check("equal".equals(rejoined), "after the rejoin " + rejoined);
        var used = Set.of(HELD, LOOSE_BOX, ROUNDS, ROUNDS + 1, ROUNDS + 2, FIRST, SECOND, VEST);
        for (int i = 0; i < now.items.size(); i++) {
            var item = now.items.get(i);
            check(ItemStack.matches(item, player.getInventory().getItem(i)), "client and server differ in slot " + i);
            if (i >= CASES && !used.contains(i)) check(item.isEmpty(), "slot " + i + " has " + item);
        }
        log("total refills={} reloads={}/{} shots={} syncs={} cartons={} magazines={} loose={} decoy={} longestGap={} closest={}", refills.get(),
                started.get(), finished.get(), shots.get(), syncs.get(), boxed(now.cartons), magazines(now.items), loose(now.items),
                ReserveBox.count(now.items.get(LOOSE_BOX)), longestGap, closest);
        quit(mc, true);
    }

    /** The same calls as the pause menu. The second one returns when the server has saved and ended. */
    private static void quit(Minecraft mc, boolean end) {
        stage = Stage.CLOSING;
        mc.level.disconnect();
        mc.disconnect(new TitleScreen());
        require(stopped, "the server did not end");
        if (!end) {
            mc.setScreen(new TitleScreen());
            // Only now, because the client keeps running while it waits for the server.
            stage = Stage.REOPEN;
            return;
        }
        log("end faults={}", faults);
        log("{}", !faults.isEmpty() ? "FAILED" : closest == 0 ? "INCONCLUSIVE no reload began right before the next round"
                : "PASS a native reload stops the refill out of utility slots, also after a rejoin");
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

    private static int boxed(List<ItemStack> cartons) {
        return cartons.stream().mapToInt(ReserveBox::count).sum();
    }

    /** The two listed ones and the held one. */
    private static int magazines(List<ItemStack> items) {
        return IntStream.of(HELD, FIRST, SECOND).map(slot -> items.get(slot)
                .getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne().getCount()).sum();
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
        require(capacity > LOADED && CASES * (capacity - LOADED) <= STACKS * LOOSE, GUN + " does not suit this check, " + capacity);
        // Neither the magazines nor the cartons may end a refill by themselves.
        require(CASES * (ENOUGH + 2) < 2 * FieldMagazine.CAPACITY && (CASES + 1) * (ENOUGH + 2) < SMALL + BOXED, "too few rounds or room");
        var inventory = player.getInventory();
        for (int i = 0; i < CASES; i++) inventory.setItem(i, GunItemBuilder.create().setId(GUN).setAmmoCount(LOADED).setAmmoInBarrel(true)
                .setFireMode(FireMode.SEMI).build().copy());
        var round = AmmoItemBuilder.create().setId(data.getAmmoId()).setCount(1).build().copy();
        require(round.getMaxStackSize() >= LOOSE, "the loose rounds do not fit one slot");
        for (int i = 0; i < STACKS; i++) inventory.setItem(ROUNDS + i, round.copyWithCount(LOOSE));
        for (int slot : new int[] {HELD, FIRST, SECOND})
            inventory.setItem(slot, new ItemStack(BuiltInRegistries.ITEM.get(PackMounts.id("field_magazine"))));
        inventory.setItem(VEST, new ItemStack(Items.IRON_CHESTPLATE));
        inventory.setItem(LOOSE_BOX, carton(round, DECOY));
        player.getEnderChestInventory().setItem(0, carton(round, SMALL));
        player.getEnderChestInventory().setItem(2, carton(round, BOXED));
        lastBoxed = SMALL + BOXED;
        equipped = true;
    }

    private static ItemStack carton(ItemStack round, int count) {
        var box = ReserveBox.empty(0);
        for (int i = 0; i < count; i++) ReserveBox.put(box, round.copy());
        require(ReserveBox.count(box) == count, "the carton took " + ReserveBox.count(box));
        return box;
    }

    /** Minecraft's own packet for another hotbar slot. TaCZ's client then notices the gun and draws it by itself. */
    private static void select(Minecraft mc, int slot) {
        var server = mc.getSingleplayerServer();
        server.execute(() -> {
            var player = server.getPlayerList().getPlayers().getFirst();
            draws = 0;
            cut = null;
            stoppedAfter = -1;
            switched = boxed(cartons(player));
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
        var items = items(player);
        var cartons = cartons(player);
        boolean active = PackActions.active(player);
        if (opening == 2 && rejoined == null) {
            rejoined = compare(everything(player), active);
            log("rejoin {} cartons={} magazines={}", rejoined, boxed(cartons), magazines(items));
        }
        if (active && !wasActive) refills.incrementAndGet();
        wasActive = active;
        if (equipped) count(items, boxed(cartons), tick, active);
        there = new There(tick, player.getInventory().selected, items, cartons, active, lastRound,
                operator.getSynReloadState().getStateType().isReloading(), operator.getSynIsBolting(), operator.getSynDrawCoolDown(), draws);
    }

    private static String compare(List<ItemStack> now, boolean active) {
        var then = before;
        if (then == null) return "unknown, nothing was noted on leaving";
        if (active) return "a refill runs";
        for (int i = 0; i < now.size(); i++) if (!ItemStack.matches(then.get(i), now.get(i)))
            return (i < INVENTORY ? "slot " + i : "utility slot " + (i - INVENTORY)) + " was " + then.get(i) + " and is " + now.get(i);
        return "equal";
    }

    private static void count(List<ItemStack> items, int boxed, int tick, boolean active) {
        int magazines = magazines(items), guns = loose(items), decoy = ReserveBox.count(items.get(LOOSE_BOX));
        for (int i = 0; i < CASES; i++) guns += loaded(items.get(i));
        if (boxed != lastBoxed) lastRound = tick;
        lastBoxed = boxed;
        // The refill writes both in one call, so not even one tick may differ.
        if (boxed + magazines != SMALL + BOXED && lost == null) lost = "cartons " + boxed + " and magazines " + magazines + " at tick " + tick;
        if (decoy != DECOY && lost == null) lost = "the loose carton has " + decoy + " at tick " + tick;
        // Whether TaCZ takes and loads in the same tick is only measured. As in the refill reload check a third tick is too long.
        gap = guns == CASES * (LOADED + 1) + STACKS * LOOSE ? 0 : gap + 1;
        if (gap > longestGap) longestGap = gap;
        if (gap == 3 && lost == null) lost = "guns and loose rounds are " + guns + " at tick " + tick;
        var at = cut;
        if (at == null) return;
        if (!active && stoppedAfter < 0) stoppedAfter = tick - at.tick;
        if (boxed != at.boxed && extra == null)
            extra = "cartons " + at.boxed + " to " + boxed + ", " + (tick - at.tick) + " ticks later, due=" + at.due;
    }

    private static List<ItemStack> items(ServerPlayer player) {
        var all = new ArrayList<ItemStack>();
        for (int i = 0; i < INVENTORY; i++) all.add(player.getInventory().getItem(i).copy());
        return all;
    }

    private static List<ItemStack> cartons(ServerPlayer player) {
        return IntStream.range(0, SLOTS).mapToObj(i -> player.getEnderChestInventory().getItem(i).copy()).toList();
    }

    private static List<ItemStack> everything(ServerPlayer player) {
        var all = items(player);
        all.addAll(cartons(player));
        return all;
    }

    // Observers. They only note what happens.

    /** Before the player is saved. After this it does not tick again. */
    @SubscribeEvent
    public static void left(PlayerEvent.PlayerLoggedOutEvent event) {
        if (stage == Stage.CLOSING && opening == 1 && event.getEntity() instanceof ServerPlayer player) before = everything(player);
    }

    /** If the server ends before it has noticed that the player left. Its last tick is over. */
    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        if (stage != Stage.CLOSING || opening != 1) return;
        for (var player : event.getServer().getPlayerList().getPlayers()) before = everything(player);
    }

    @SubscribeEvent
    public static void reloadStarted(GunReloadEvent event) {
        if (stage != Stage.RUNNING || event.getLogicalSide() != LogicalSide.SERVER || !(event.getEntity() instanceof ServerPlayer player)) return;
        started.incrementAndGet();
        int tick = player.server.getTickCount();
        cut = new Cut(tick, boxed(cartons(player)), magazines(items(player)), PackActions.active(player),
                lastRound + PackActions.REFILL_TICKS - tick);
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
        LogUtils.getLogger().info("AF5 direct reload " + text, with);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 direct reload at " + stage + ": " + reason);
    }
}
