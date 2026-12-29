package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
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
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.item.ItemEntity;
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
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * What MountUseCheck leaves open: a pack with two real guns lies on the ground while the world is closed, once thrown away by the player
 * and once after dying in the middle of drawing, with the world left from the death screen.
 *
 * <p>Three stacks exist, the pack, a loose gun and loose rounds. Player and ground together must hold exactly these in every tick.
 * Dropping, dying, respawning and picking up are Minecraft's own, with its ordinary rules. The check only moves the player to the items.
 * Nobody judges pictures. Only for a hosted runner, in a new world of its own.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class PackDropCheck {
    private static final String WORLD = "pack-drop-" + UUID.randomUUID();
    private static final ResourceLocation GUN = tacz("aug"), SIGHT = tacz("sight_exp3");
    /** Slot in the hand, always empty, where the loose gun and the rounds start, the worn pack, and the end of the inventory. */
    private static final int HAND = 8, THIRD = 0, ROUNDS = 10, CHEST = 38, CURSOR = 41;
    /** In Minecraft's inventory menu: the worn pack, and a click next to the window, which drops what the cursor holds. */
    private static final int MENU_CHEST = 6, OUTSIDE = -999;
    /** In the magazines. Every gun has one more in the chamber. */
    private static final int FIRST = 17, SECOND = 5, LAST = 9, LOOSE = 40;
    /** Ticks of drawing before death, of calm, and longer than drawing (40) and than a dead body stays (20). */
    private static final int MIDDLE = 10, CALM = 20, LONG = 60, PATIENCE = 600, CLIENT = 20 * 60 * 9;

    private enum Act { DROP, COLLECT, PUT_ON, DIE, RESPAWN, LEAVE, FINISH }

    /** What happens in each opening of the world. */
    private static final List<List<Act>> PLAN = List.of(List.of(Act.DROP), List.of(Act.COLLECT, Act.PUT_ON, Act.DIE),
            List.of(Act.RESPAWN, Act.COLLECT, Act.LEAVE), List.of(Act.FINISH));

    private enum Stage { TITLE, RUNNING, CLOSING, REOPEN, CLOSED }

    private enum Step { JOINING, READY, RUNNING }

    /** The server's player, with the inventory and then the cursor, and all items on the ground. */
    private record There(int slot, List<ItemStack> items, List<ItemStack> ground, boolean fresh, boolean alive, boolean active, boolean busy) {
        boolean empty() { return items.stream().allMatch(ItemStack::isEmpty); }

        List<ItemStack> all() { return Stream.concat(items.stream(), ground.stream()).filter(each -> !each.isEmpty()).toList(); }

        boolean worn() { return ItemStack.matches(items.get(CHEST), pack); }

        /** Only the pack lies on the ground, and the player still has the rest. */
        boolean dropped() { return ground.size() == 1 && ItemStack.matches(ground.getFirst(), pack) && same(all()); }

        /** Everything lies on the ground. */
        boolean strewn() { return empty() && same(ground); }

        /** The player has everything. */
        boolean kept() { return ground.isEmpty() && same(all()); }
    }

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile There there, before;
    /** Whole: in this opening all three have been seen. After a return Minecraft loads the items on the ground a little later. */
    private static volatile boolean equipped, stopped, whole, diedDrawing;
    private static volatile int opening = 1;
    private static volatile ItemStack pack, third, rounds;
    /** How the player came back, and the first tick in which something was wrong. */
    private static volatile String rejoined, lost;
    /** Only to ask after the end of a world whether its action is gone. */
    private static volatile ServerPlayer last;

    // Client thread
    private static Step step = Step.JOINING;
    private static int clientTicks, waited, calm, act, middle, missed;
    private static boolean asked, killed;
    private static final List<String> faults = new ArrayList<>();

    private PackDropCheck() {}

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
        // No mob may pick anything up here.
        rules.getRule(GameRules.RULE_MOBGRIEFING).set(false, null);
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
        stopped = whole = false;
        act = 0;
        next(Step.JOINING);
        stage = Stage.RUNNING;
        mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 pack drop: refused"); });
    }

    private static void play(Minecraft mc) {
        var player = mc.player;
        var now = there;
        if (player == null || mc.gameMode == null || now == null) return;
        waited++;
        var what = PLAN.get(opening - 1).get(act);
        boolean mayBeDead = what == Act.DIE || what == Act.RESPAWN;
        if (!now.alive && !mayBeDead) {
            giveUp(mc, now, "the player died");
            return;
        }
        boolean expected = mayBeDead && (mc.screen instanceof DeathScreen || mc.screen instanceof ReceivingLevelScreen);
        if (step != Step.JOINING && mc.screen != null && !expected) {
            giveUp(mc, now, "a screen opened, " + mc.screen);
            return;
        }
        switch (step) {
            case JOINING -> {
                if (!asked) {
                    asked = true;
                    var server = mc.getSingleplayerServer();
                    server.execute(() -> equip(server.getPlayerList().getPlayers().getFirst()));
                }
                // Dead players come back to the death screen. The wait is longer than drawing, so one that went on would have ended.
                boolean shown = opening == 3 ? mc.screen instanceof DeathScreen : mc.screen == null;
                if (!equipped || !whole || waited < LONG || !shown) {
                    if (waited >= PATIENCE) giveUp(mc, now, whole ? "stuck while joining, " + mc.screen : "items missing after the return");
                    return;
                }
                if (opening > 1) {
                    check("equal".equals(rejoined), "opening " + opening + ": " + rejoined);
                    check(!now.active && now.alive == (opening != 3) && switch (opening) {
                        case 2 -> now.dropped();
                        case 3 -> now.strewn();
                        default -> now.kept();
                    }, "opening " + opening + ": not as it was left, ground " + now.ground);
                }
                prepare(mc);
            }
            case READY -> {
                if (settled(now.slot == HAND && player.getInventory().selected == HAND && agreed(player, now) && calm(player, now), CALM)) {
                    next(Step.RUNNING);
                    start(mc, player, now, what);
                } else if (waited >= PATIENCE) {
                    giveUp(mc, now, "not ready");
                }
            }
            case RUNNING -> run(mc, player, now, what);
        }
    }

    private static void start(Minecraft mc, LocalPlayer player, There now, Act what) {
        switch (what) {
            case DROP -> move(mc, player, MENU_CHEST, OUTSIDE);
            case PUT_ON -> {
                int slot = IntStream.range(0, 36).filter(i -> ItemStack.matches(now.items.get(i), pack)).findFirst().orElse(-1);
                if (slot < 0) giveUp(mc, now, "the pack is not in the inventory");
                // The menu counts the hotbar last.
                else move(mc, player, slot < 9 ? 36 + slot : slot, MENU_CHEST);
            }
            case DIE -> press(mc, "draw_1");
            // What the button on the death screen calls.
            case RESPAWN -> player.respawn();
            case LEAVE -> quit(mc, false);
            case FINISH -> judge(mc, now);
            case COLLECT -> { }
        }
    }

    private static void run(Minecraft mc, LocalPlayer player, There now, Act what) {
        boolean calm = calm(player, now) && agreed(player, now);
        boolean done = switch (what) {
            // Soon, so that the pack cannot be picked up yet when the world closes.
            case DROP -> {
                if (settled(calm && now.dropped(), 2)) quit(mc, false);
                yield false;
            }
            case COLLECT -> {
                if (waited % 10 == 1) mc.getSingleplayerServer().execute(() -> approach(mc.getSingleplayerServer().getPlayerList().getPlayers().getFirst()));
                yield settled(calm && now.kept(), CALM);
            }
            case PUT_ON -> settled(calm && now.worn() && now.kept(), CALM);
            case DIE -> {
                if (now.active) middle++;
                if (middle >= MIDDLE && !killed) {
                    killed = true;
                    var server = mc.getSingleplayerServer();
                    server.execute(() -> {
                        var victim = server.getPlayerList().getPlayers().getFirst();
                        diedDrawing = PackActions.active(victim) && ItemStack.matches(victim.getInventory().getItem(CHEST), pack);
                        // An ordinary death with all its events, not only a removal.
                        victim.kill();
                    });
                }
                if (settled(killed && !now.alive && !now.active && now.strewn() && mc.screen instanceof DeathScreen, LONG)) quit(mc, false);
                yield false;
            }
            case RESPAWN -> settled(calm && now.alive && player.isAlive() && mc.screen == null, CALM);
            case LEAVE, FINISH -> false;
        };
        if (stage != Stage.RUNNING) return;
        if (done) {
            log("opening {} done {}", opening, what);
            act++;
            prepare(mc);
        } else if (waited >= PATIENCE) {
            giveUp(mc, now, "did not get there");
        }
    }

    /** All that has to be true at the end. The three stacks themselves are compared in every tick. */
    private static void judge(Minecraft mc, There now) {
        check(now.kept(), "at the end the player has " + now.items + " and the ground " + now.ground);
        var found = now.items.stream().filter(PackMounts::loaded).findFirst().orElse(ItemStack.EMPTY);
        int loose = now.items.stream().filter(each -> ItemStack.isSameItemSameComponents(each, rounds)).mapToInt(ItemStack::getCount).sum();
        int single = now.items.stream().mapToInt(PackDropCheck::loaded).filter(count -> count >= 0).sum();
        log("total openings={} stacks={} ground={} first={} second={} third={} loose={}", opening, now.all().size(), now.ground.size(),
                loaded(PackMounts.gun(found, 0)), loaded(PackMounts.gun(found, 1)), single, loose);
        quit(mc, true);
    }

    private static void giveUp(Minecraft mc, There now, String reason) {
        fault("opening " + opening + " " + PLAN.get(opening - 1).get(act) + ": " + reason + ", " + step + " after " + waited + ", server slot "
                + now.slot + " alive " + now.alive + " active " + now.active + " busy " + now.busy + " items " + now.all().size() + " ground "
                + now.ground + " pack " + now.items.get(CHEST).getComponentsPatch() + " screen " + mc.screen);
        quit(mc, true);
    }

    /** The same calls as the pause menu and the death screen. The second one returns when the server has ended. */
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
            boolean hit = then != null && switch (opening) {
                case 1 -> then.alive && then.dropped() && then.fresh;
                case 2 -> !then.alive && then.strewn() && diedDrawing;
                default -> then.alive && then.kept();
            };
            if (!hit) missed++;
            log("leave {} hit={} alive={} ground={}", opening, hit, then == null ? "?" : then.alive, then == null ? "?" : then.ground.size());
            mc.setScreen(new TitleScreen());
            // Only now, because the client keeps running while it waits for the server.
            stage = Stage.REOPEN;
            return;
        }
        check(lost == null, "" + lost);
        log("end faults={}", faults);
        log("{}", !faults.isEmpty() ? "FAILED" : missed > 0 ? "INCONCLUSIVE " + missed + " of 3 exits missed their moment"
                : "PASS nothing lost or doubled on the ground or by death, visuals not judged");
        stage = Stage.CLOSED;
        mc.stop();
    }

    /** Selects the empty slot, then waits until both sides are calm. */
    private static void prepare(Minecraft mc) {
        next(Step.READY);
        var server = mc.getSingleplayerServer();
        server.execute(() -> {
            var player = server.getPlayerList().getPlayers().getFirst();
            player.getInventory().selected = HAND;
            player.connection.send(new ClientboundSetCarriedItemPacket(HAND));
        });
    }

    /** The way a pressed key takes inside the game. Once. */
    private static void press(Minecraft mc, String name) {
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

    /** Whether both sides hold exactly the same in every slot and on the cursor. */
    private static boolean agreed(LocalPlayer player, There now) {
        return ItemStack.matches(now.items.get(CURSOR), player.containerMenu.getCarried())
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

    /** The three stacks without those in the list, or null if the list has one too many or a changed one. */
    private static List<ItemStack> missing(List<ItemStack> have) {
        var left = new ArrayList<>(List.of(pack, third, rounds));
        for (var each : have) {
            int at = IntStream.range(0, left.size()).filter(i -> ItemStack.matches(left.get(i), each)).findFirst().orElse(-1);
            if (at < 0) return null;
            left.remove(at);
        }
        return left;
    }

    private static boolean same(List<ItemStack> have) {
        var left = missing(have);
        return left != null && left.isEmpty();
    }

    // Server thread

    private static void equip(ServerPlayer player) {
        require(player.server.isSingleplayer() && !player.server.isPublished(), "not a closed single-player world");
        require(AfterfallConfig.ALPHA5_LOGISTICS.get(), "alpha5Logistics is off");
        require(!player.server.getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY), "keepInventory is on");
        require(PackHost.current() instanceof TaczPackHost, "another host");
        require(PackActions.ticks(PackHost.current(), PackActions.Action.DRAW) < LONG, "drawing takes longer than this check waits");
        var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
        require(data.getAmmoAmount() > FIRST, GUN + " does not suit this check, " + data.getAmmoAmount());
        var type = AttachmentType.valueOf("SCOPE");
        var sights = new EnumMap<AttachmentType, ResourceLocation>(AttachmentType.class);
        sights.put(type, SIGHT);
        var first = GunItemBuilder.create().setId(GUN).setAmmoCount(FIRST).setAmmoInBarrel(true).setFireMode(FireMode.SEMI)
                .putAllVirtualAttachment(sights).build().copy();
        require(SIGHT.equals(((AbstractGunItem) first.getItem()).getAttachmentId(first, type)), "the sight is missing");
        var kind = PackMounts.Pack.EXPEDITION;
        var full = TrialPacks.create(kind);
        for (var gun : List.of(first, gun(SECOND)))
            require(PackMounts.stow(full, kind, gun.copy(), PackHost.current().size(gun)), "a gun does not fit the pack");
        pack = full.copy();
        third = gun(LAST);
        rounds = AmmoItemBuilder.create().setId(data.getAmmoId()).setCount(1).build().copyWithCount(LOOSE);
        require(rounds.getMaxStackSize() >= LOOSE, "the loose rounds do not fit one slot");
        var inventory = player.getInventory();
        inventory.setItem(THIRD, third.copy());
        inventory.setItem(ROUNDS, rounds.copy());
        inventory.setItem(CHEST, pack.copy());
        equipped = true;
    }

    private static ItemStack gun(int magazine) {
        return GunItemBuilder.create().setId(GUN).setAmmoCount(magazine).setAmmoInBarrel(true).setFireMode(FireMode.SEMI).build().copy();
    }

    /** Puts the player on the next item that may be picked up. Minecraft does the rest. */
    private static void approach(ServerPlayer player) {
        for (var entity : player.serverLevel().getAllEntities())
            if (entity instanceof ItemEntity item && item.isAlive() && !item.hasPickUpDelay()) {
                player.teleportTo(item.getX(), item.getY(), item.getZ());
                return;
            }
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || stage != Stage.RUNNING && stage != Stage.CLOSING) return;
        var players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        var player = players.getFirst();
        last = player;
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
        var ground = new ArrayList<ItemStack>();
        boolean fresh = false;
        for (var entity : player.serverLevel().getAllEntities())
            if (entity instanceof ItemEntity item && item.isAlive()) {
                ground.add(item.getItem().copy());
                fresh |= item.hasPickUpDelay();
            }
        return new There(player.getInventory().selected, items, ground, fresh, player.isAlive(), PackActions.active(player),
                operator.getSynReloadState().getStateType().isReloading() || operator.getSynIsBolting());
    }

    /** Only the player. The ground is compared when it is loaded. */
    private static String compare(There then, There now) {
        if (then == null) return "unknown, nothing was noted on leaving";
        if (now.active) return "an action runs by itself";
        if (then.alive != now.alive) return "alive was " + then.alive + " and is " + now.alive;
        for (int i = 0; i < now.items.size(); i++) if (!ItemStack.matches(then.items.get(i), now.items.get(i)))
            return "slot " + i + " was " + then.items.get(i) + " " + then.items.get(i).getComponentsPatch() + " and is " + now.items.get(i) + " "
                    + now.items.get(i).getComponentsPatch();
        return "equal";
    }

    /** In every tick. Never one too many, and once all have been seen never one too few. */
    private static void count(There now) {
        var left = missing(now.all());
        if (left != null && left.isEmpty()) whole = true;
        else if (lost == null && (left == null || whole))
            lost = "opening " + opening + (left == null ? ": one too many or changed, " : ": missing " + left + ", ") + now.all() + ", ground " + now.ground;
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
        event.getServer().getPlayerList().getPlayers().forEach(PackDropCheck::note);
    }

    private static void note(ServerPlayer player) {
        if (stage != Stage.CLOSING || before != null) return;
        last = player;
        before = look(player);
    }

    @SubscribeEvent
    public static void ended(ServerStoppedEvent event) {
        stopped = true;
    }

    private static void log(String text, Object... with) {
        LogUtils.getLogger().info("AF5 pack drop " + text, with);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 pack drop at " + stage + ": " + reason);
    }
}
