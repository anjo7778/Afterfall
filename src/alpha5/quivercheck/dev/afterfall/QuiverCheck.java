package dev.afterfall;

import com.korkuluk.standalonebow.CompoundBowItem;
import com.korkuluk.standalonebow.QuiverStorage;
import com.mojang.logging.LogUtils;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import top.theillusivec4.curios.api.CuriosApi;
import top.theillusivec4.curios.api.SlotContext;
import top.theillusivec4.curios.api.type.inventory.IDynamicStackHandler;

/**
 * Whether Tactical Military Bow shoots arrows from a quiver that is worn in its Curios slot, and whether every arrow stays accounted
 * for, including the one inside the bow. A real single-player client in a new world that is opened twice. Only for a hosted runner.
 *
 * <p>The player stands still and holds nothing but the bow. The bow is pulled through Minecraft's attack {@link KeyMapping} inside
 * this client, without input from the operating system. The bow's data is only read. TaCZ is loaded, but no gun is used. No shot from
 * a worn quiver ends as NOT PROVEN. It is an observation and not yet a fault of the mod.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class QuiverCheck {
    private static final String WORLD = "quiver-" + UUID.randomUUID(), SLOT = "tactical_quiver";
    private static final Map<String, String> VERSIONS = Map.of("tacz", "1.2.0", "tacticalmilitarybow", "1.0.6", "curios", "9.6.1");
    private static final int OPENINGS = 2, TOTAL = 4;
    private static final int BOW = 7, EMPTY = 8, ARROWS = 10, QUIVER = 11;
    /** Ticks of one pull, for the bow to load again, of one step and of the whole check on the client. */
    private static final int PULL = 60, AFTER = 40, LOADING = 200, PATIENCE = 400, CLIENT = 20 * 60 * 8;

    private enum Stage { TITLE, RUNNING, QUIT, CLOSING, REOPEN, CLOSED }

    private enum Ask { NOTHING, PULL, LOOSE }

    /** Where the arrows are. Only the loose ones are the positive control. */
    private enum Case { LOOSE, CARRIED, WORN, REOPENED }

    /** The client's player, copied on its own thread. */
    private record Seen(int slot, ItemStack hand, ItemStack arrows, ItemStack carried, ItemStack worn, ItemStack equipped, boolean active,
                        boolean grabbed, String screen) {}

    private record Step(String name, Consumer<ServerPlayer> start, Predicate<ServerPlayer> done) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, checked, saved;
    private static volatile boolean leaving;
    private static volatile Ask ask = Ask.NOTHING;
    private static volatile Seen seen;

    // Client thread
    private static int clientTicks;
    private static boolean pulling;

    // Client thread before the first world, afterwards only read
    private static Item bow, quiver, arrow;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static final ArrayDeque<Step> steps = new ArrayDeque<>();
    private static Step step;
    private static boolean joined;
    private static int waited, flown, chambered;
    private static final List<Projectile> loosed = new ArrayList<>();
    /** What the worn quiver held before it was taken off or the world was closed, and what the bow held. */
    private static List<ItemStack> held = List.of();
    private static int loadedBefore;
    private static final Set<Case> shot = new TreeSet<>();
    private static final Set<String> findings = new TreeSet<>();

    private QuiverCheck() {}

    // Client

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        var now = stage;
        if (now == Stage.CLOSED || now == Stage.CLOSING) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        switch (now) {
            case TITLE -> {
                if (!(mc.screen instanceof TitleScreen title)) return;
                present();
                create(mc, title);
            }
            case RUNNING -> play(mc);
            case QUIT -> quit(mc);
            case REOPEN -> {
                if (!(mc.screen instanceof TitleScreen) || mc.getSingleplayerServer() != null) return;
                leaving = false;
                opening++;
                begin();
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 quiver: refused"); });
            }
            default -> { }
        }
    }

    /** The mods are loaded for real, and exactly one item is the bow. Its ID is found, not expected. */
    private static void present() {
        VERSIONS.forEach((id, wanted) -> {
            var version = version(id);
            require(version.contains(wanted), "mod " + id + " has version " + version);
            log("mod {} version={}", id, version);
        });
        log("neoforge version={}", version("neoforge"));
        var bows = BuiltInRegistries.ITEM.stream().filter(item -> item instanceof CompoundBowItem).toList();
        require(bows.size() == 1, "not exactly one CompoundBowItem, " + bows.stream().map(QuiverCheck::id).toList());
        bow = bows.getFirst();
        quiver = beside("quiver");
        arrow = beside("normal_arrow");
        log("bow={} quiver={} arrow={}", id(bow), id(quiver), id(arrow));
    }

    private static String version(String id) {
        return ModList.get().getModContainerById(id).orElseThrow(() -> new IllegalStateException("AF5 quiver: mod " + id + " is not loaded"))
                .getModInfo().getVersion().toString();
    }

    /** An item under the same namespace as the bow. */
    private static Item beside(String name) {
        var key = ResourceLocation.fromNamespaceAndPath(id(bow).getNamespace(), name);
        require(BuiltInRegistries.ITEM.containsKey(key), "no item " + key + ", only " + BuiltInRegistries.ITEM.keySet().stream()
                .filter(other -> other.getNamespace().equals(key.getNamespace())).sorted().toList());
        return BuiltInRegistries.ITEM.get(key);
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
        steps.clear();
        step = null;
        joined = false;
        waited = 0;
        seen = null;
        ask = Ask.NOTHING;
        pulling = false;
        stage = Stage.RUNNING;
    }

    private static void play(Minecraft mc) {
        var player = mc.player;
        if (player == null) return;
        // Any screen stays, and the check then ends as stuck and names it.
        if (ask != Ask.NOTHING && mc.screen == null) {
            var button = mc.options.keyAttack.getKey();
            // The public calls with which Minecraft's MouseHandler passes a button on.
            KeyMapping.set(button, ask == Ask.PULL);
            if (ask == Ask.PULL) KeyMapping.click(button);
            // Other actions share the button. None may find this click later.
            else for (var key : mc.options.keyMappings) if (key.getKey().equals(button)) while (key.consumeClick()) { }
            pulling = ask == Ask.PULL;
            ask = Ask.NOTHING;
        }
        // Again in every tick, because Minecraft lets go of all keys when a screen opens or the window gets the mouse.
        if (pulling) mc.options.keyAttack.setDown(true);
        var inventory = player.getInventory();
        seen = new Seen(inventory.selected, player.getMainHandItem().copy(), inventory.getItem(ARROWS).copy(), inventory.getItem(QUIVER).copy(),
                worn(player).copy(), equipped(player).copy(), mc.isWindowActive(), mc.mouseHandler.isMouseGrabbed(), String.valueOf(mc.screen));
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
            log("{} shot={} findings={}", shot.contains(Case.WORN) && shot.contains(Case.REOPENED) ? "PASS" : "NOT PROVEN", shot, findings);
            mc.stop();
            return;
        }
        mc.setScreen(new TitleScreen());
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
        if (!joined) {
            joined = true;
            if (opening == 1) first(player);
            else second(player);
        }
        // Gone before they hit anything or can be picked up.
        loosed.forEach(Projectile::discard);
        require(player.isAlive(), "the player died");
        if (step == null) {
            step = steps.poll();
            if (step == null) {
                held = contents(worn(player));
                loadedBefore = loaded(player.getInventory().getItem(BOW));
                leave();
                return;
            }
            waited = 0;
            step.start.accept(player);
            return;
        }
        require(++waited < PATIENCE, "stuck, " + state(player));
        if (ask == Ask.NOTHING && step.done.test(player)) step = null;
    }

    private static void first(ServerPlayer player) {
        require(player.server.isSingleplayer() && !player.server.isPublished(), "not a closed single-player world");
        add("join", each -> select(each, EMPTY), QuiverCheck::settled);

        // Without this shot the rest says nothing about the quiver.
        add("lay out loose arrows", each -> {
            layOut(each);
            each.getInventory().setItem(ARROWS, new ItemStack(arrow, TOTAL));
        }, QuiverCheck::settled);
        pull(Case.LOOSE);

        add("lay out a carried quiver", each -> {
            layOut(each);
            each.getInventory().setItem(QUIVER, filled());
        }, each -> {
            if (!settled(each)) return false;
            require(worn(each).isEmpty() && equipped(each).isEmpty() && seen.equipped.isEmpty(), "a carried quiver counts as worn, " + state(each));
            return true;
        });
        pull(Case.CARRIED);

        add("put on", each -> {
            layOut(each);
            putOn(each, filled());
        }, QuiverCheck::wearing);
        pull(Case.WORN);

        add("take off", each -> {
            held = contents(worn(each));
            var taken = worn(each).copy();
            slot(each).setStackInSlot(0, ItemStack.EMPTY);
            each.getInventory().setItem(QUIVER, taken);
        }, each -> {
            if (!settled(each)) return false;
            require(worn(each).isEmpty() && equipped(each).isEmpty() && seen.equipped.isEmpty(), "still worn after taking off, " + state(each));
            require(same(contents(each.getInventory().getItem(QUIVER)), held), "taking off changed the quiver");
            conserved(each, "taking off");
            log("taken off, contents equal={}", held);
            return true;
        });
        add("put on again", each -> {
            var again = each.getInventory().getItem(QUIVER).copy();
            each.getInventory().setItem(QUIVER, ItemStack.EMPTY);
            putOn(each, again);
        }, each -> {
            if (!wearing(each)) return false;
            require(same(contents(worn(each)), held), "putting on changed the quiver");
            return true;
        });
    }

    private static void second(ServerPlayer player) {
        require(same(contents(worn(player)), held), "the worn quiver came back changed, " + contents(worn(player)) + " instead of " + held);
        require(loaded(player.getInventory().getItem(BOW)) == loadedBefore, "the bow came back with another load, " + state(player));
        conserved(player, "reopening");
        log("reopened worn={} loaded={}", held, loadedBefore);
        add("rejoin", each -> select(each, EMPTY), QuiverCheck::wearing);
        pull(Case.REOPENED);
        add("end", each -> { }, QuiverCheck::wearing);
    }

    /** Pulls once for a fixed time and lets go, then counts until the bow has loaded again. Ends with an empty hand. */
    private static void pull(Case which) {
        add("hold, " + which, player -> select(player, BOW), player -> settled(player) && conserves(player, 0));
        add("pull, " + which, player -> {
            loosed.clear();
            ask = Ask.PULL;
        }, player -> waited >= PULL);
        add("let go, " + which, player -> {
            chambered = loaded(player.getMainHandItem());
            log("pulled {} data={}", which, data(player.getMainHandItem()));
            ask = Ask.LOOSE;
        }, player -> {
            int fired = loosed.size();
            require(fired <= 1, fired + " projectiles from one pull, " + state(player));
            if (waited < AFTER) return false;
            if (!conserves(player, fired)) {
                // An arrow may be on its way into the bow.
                require(waited < LOADING, "arrows lost or doubled, " + state(player));
                return false;
            }
            flown += fired;
            log("shot {} projectiles={} chambered={} then loaded={} loose={} carried={} worn={} flown={} of {}", which, fired, chambered,
                    loaded(player.getMainHandItem()), loose(player), inside(player.getInventory().getItem(QUIVER)), inside(worn(player)),
                    flown, TOTAL);
            loosed.clear();
            if (fired == 1) {
                require(chambered == 1, "shot without a loaded arrow in the bow's data, so the count means nothing");
                shot.add(which);
            }
            require(which != Case.LOOSE || fired == 1, "no shot with loose arrows, so nothing can be said about the quiver");
            if (which == Case.CARRIED && fired == 1) findings.add("a carried quiver feeds the bow as well");
            if (which.compareTo(Case.WORN) >= 0 && fired == 0) findings.add("the bow does not fire from the worn quiver, " + which);
            return true;
        });
        add("put away, " + which, player -> select(player, EMPTY), player -> settled(player) && conserves(player, 0));
    }

    /** A new start: nothing of the bow mod but one new bow, and an empty hand. */
    private static void layOut(ServerPlayer player) {
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++)
            if (id(inventory.getItem(i).getItem()).getNamespace().equals(id(bow).getNamespace())) inventory.setItem(i, ItemStack.EMPTY);
        slot(player).setStackInSlot(0, ItemStack.EMPTY);
        inventory.setItem(BOW, new ItemStack(bow));
        select(player, EMPTY);
        require(loaded(inventory.getItem(BOW)) == 0, "a new bow is loaded");
        flown = 0;
    }

    private static ItemStack filled() {
        var stack = new ItemStack(quiver);
        var rest = QuiverStorage.insert(stack, new ItemStack(arrow, TOTAL));
        require(rest.isEmpty() && inside(stack) == TOTAL, "the quiver did not take " + TOTAL + " arrows");
        return stack;
    }

    // Curios

    /** By Curios' own rules, although not by a click in its screen. */
    private static void putOn(ServerPlayer player, ItemStack stack) {
        var slots = CuriosApi.getItemStackSlots(stack, player).keySet();
        require(slots.contains(SLOT), "the quiver does not belong into " + SLOT + ", only into " + slots);
        require(CuriosApi.isStackValid(new SlotContext(SLOT, player, 0, false, true), stack), "Curios refuses the quiver");
        require(worn(player).isEmpty(), "the slot is not empty");
        slot(player).setStackInSlot(0, stack);
    }

    /** Server and client see the quiver in the slot, the mod itself finds it there, and no arrow or quiver is left in the inventory. */
    private static boolean wearing(ServerPlayer player) {
        if (!settled(player)) return false;
        var there = worn(player);
        require(there.is(quiver) && ItemStack.matches(equipped(player), there) && ItemStack.matches(seen.equipped, there),
                "the mod does not see the quiver in the slot, " + state(player));
        require(loose(player) == 0 && player.getInventory().countItem(quiver) == 0, "something is left in the inventory, " + state(player));
        conserved(player, "putting on");
        return true;
    }

    private static Optional<IDynamicStackHandler> find(Player player) {
        return CuriosApi.getCuriosInventory(player).flatMap(all -> all.getStacksHandler(SLOT)).map(all -> all.getStacks())
                .filter(all -> all.getSlots() > 0);
    }

    private static IDynamicStackHandler slot(ServerPlayer player) {
        return find(player).orElseThrow(() -> new IllegalStateException("AF5 quiver: the player has no slot " + SLOT));
    }

    private static ItemStack worn(Player player) {
        return find(player).map(all -> all.getStackInSlot(0)).orElse(ItemStack.EMPTY);
    }

    /** What the bow mod itself takes for the worn quiver. */
    private static ItemStack equipped(Player player) {
        var stack = QuiverStorage.equipped(player);
        return stack == null ? ItemStack.EMPTY : stack;
    }

    // Arrows

    private static CompoundTag data(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
    }

    /** The arrow inside the bow. The hosted run has shown AmmoCount and ArrowType, and no AmmoCount in an empty bow. */
    private static int loaded(ItemStack stack) {
        if (!stack.is(bow)) return 0;
        var data = data(stack);
        int count = data.getInt("AmmoCount");
        require(count >= 0 && (count == 0 || data.getString("ArrowType").equals("normal")), "unknown load in the bow, " + data);
        return count;
    }

    private static int loose(ServerPlayer player) {
        return player.getInventory().countItem(arrow);
    }

    private static List<ItemStack> contents(ItemStack stack) {
        var all = new ArrayList<ItemStack>();
        if (!stack.is(quiver)) return all;
        var handler = QuiverStorage.contents(stack);
        for (int i = 0; i < handler.getSlots(); i++) all.add(handler.getStackInSlot(i).copy());
        return all;
    }

    private static int inside(ItemStack stack) {
        int count = 0;
        for (var each : contents(stack)) {
            require(each.isEmpty() || each.is(arrow), "a foreign arrow in the quiver, " + each);
            count += each.getCount();
        }
        return count;
    }

    private static boolean same(List<ItemStack> one, List<ItemStack> other) {
        if (one.size() != other.size()) return false;
        for (int i = 0; i < one.size(); i++) if (!ItemStack.matches(one.get(i), other.get(i))) return false;
        return true;
    }

    /** Loose, in every quiver, in every bow and flown make all arrows, each once. */
    private static boolean conserves(ServerPlayer player, int fired) {
        int count = loose(player) + inside(worn(player));
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) count += inside(inventory.getItem(i)) + loaded(inventory.getItem(i));
        return count + flown + fired == TOTAL;
    }

    private static void conserved(ServerPlayer player, String after) {
        require(conserves(player, 0), "arrows lost or doubled after " + after + ", " + state(player));
    }

    @SubscribeEvent
    public static void loosed(EntityJoinLevelEvent event) {
        if (stage == Stage.RUNNING && !event.getLevel().isClientSide() && event.getEntity() instanceof Projectile projectile
                && projectile.getOwner() instanceof Player) loosed.add(projectile);
    }

    // Common steps

    private static void add(String name, Consumer<ServerPlayer> start, Predicate<ServerPlayer> done) {
        steps.add(new Step(name, start, done));
    }

    /** Minecraft's own packet for another hotbar slot. */
    private static void select(ServerPlayer player, int slot) {
        player.getInventory().selected = slot;
        player.connection.send(new ClientboundSetCarriedItemPacket(slot));
    }

    /** The client shows the same slot, bow load, arrows and quivers. Other data of the bow may change in every tick. */
    private static boolean settled(ServerPlayer player) {
        var there = seen;
        if (waited < 20 || there == null || !there.screen.equals("null")) return false;
        var inventory = player.getInventory();
        return there.slot == inventory.selected && there.hand.is(player.getMainHandItem().getItem())
                && loaded(there.hand) == loaded(player.getMainHandItem()) && ItemStack.matches(there.arrows, inventory.getItem(ARROWS))
                && ItemStack.matches(there.carried, inventory.getItem(QUIVER)) && ItemStack.matches(there.worn, worn(player));
    }

    private static ResourceLocation id(Item item) {
        return BuiltInRegistries.ITEM.getKey(item);
    }

    private static String state(ServerPlayer player) {
        var inventory = player.getInventory();
        return "step " + (step == null ? "none" : step.name) + " after " + waited + ", asked " + ask + ", bow " + data(inventory.getItem(BOW))
                + ", loose " + loose(player) + ", carried " + inside(inventory.getItem(QUIVER)) + ", worn " + worn(player) + " "
                + inside(worn(player)) + ", equipped " + equipped(player) + ", projectiles " + loosed.size() + ", flown " + flown
                + ", client " + seen;
    }

    /** Waits for the client to leave, so that nothing ticks between the last count and the ordinary save on leaving. */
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

    private static void log(String text, Object... values) {
        LogUtils.getLogger().info("AF5 quiver " + text, values);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 quiver at " + stage + " opening " + opening + ": " + reason);
    }
}
