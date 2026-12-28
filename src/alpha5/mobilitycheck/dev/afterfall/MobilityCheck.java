package dev.afterfall;

import com.alrex.parcool.common.Parkourability;
import com.alrex.parcool.common.action.ParCoolActions;
import com.korkuluk.standalonebow.CompoundBowItem;
import com.korkuluk.standalonebow.QuiverStorage;
import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunFinishReloadEvent;
import com.tacz.guns.api.event.common.GunReloadEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.api.item.gun.FireMode;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.bistroww.sprinttactiquetacz.Config;
import org.bistroww.sprinttactiquetacz.capability.StaminaAttachments;
import org.bistroww.sprinttactiquetacz.network.SprintPacket;

/**
 * Tactical Military Bow, Simple Tactical Sprint and ParCool next to TaCZ and Afterfall in a new single-player world that is opened
 * twice. Only for a hosted runner.
 *
 * <p>Uses only public classes that the hosted reading of the JARs has named. What they cannot start or show is reported as a gap,
 * and with a gap there is no PASS. Movement goes through NeoForge's {@link MovementInputUpdateEvent}, and the tactical sprint
 * through its mod's own packet. For ParCool's crawl and the bow's draw the check sets Minecraft's {@link KeyMapping}s inside this
 * client. No input reaches or comes from the operating system, and no input event is made up.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class MobilityCheck {
    private static final String WORLD = "mobility-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final int OPENINGS = 2, LOADED = 10, SPARE = 9, TOTAL = LOADED + 1 + SPARE;
    /** Guns lie in slots 0 to 2. */
    private static final int BOW = 7, EMPTY = 8, ROUNDS = 9, ARROWS = 10, QUIVER = 11, SIX = 12;
    /** Ticks of one measurement, of one step and of the whole check on the client. */
    private static final int WINDOW = 100, PATIENCE = 400, CLIENT = 20 * 60 * 14;
    private static final int DRAW = 40, PULL = 60, CRAWL = 20;
    private static final String CRAWL_KEY = "key.parcool.crawl";
    private static final Map<String, String> VERSIONS = Map.of("tacz", "1.2.0", "tacticalmilitarybow", "1.0.6",
            "sprinttactiquetacz", "1.0.1", "parcool", "4.0.1.6");
    private static final String BOWS = "tacticalmilitarybow";
    private static final List<String> SIX_ARROWS = List.of("normal_arrow", "piercing_arrow", "explosive_arrow", "armor_breaker_arrow",
            "flame_arrow", "poison_arrow");

    private enum Stage { TITLE, RUNNING, QUIT, CLOSING, REOPEN, CLOSED }

    private enum Ask { NOTHING, SPRINT, TACTICAL, NO_TACTICAL, AIM, UNAIM, RELOAD, USE, RELEASE, PULL, LOOSE }

    private record Drive(boolean forward, boolean sneak, boolean jump) {}

    /** The client's player, copied on its own thread. */
    private record Seen(int slot, ItemStack stack, boolean sprinting, boolean using, Pose pose, boolean active, boolean grabbed,
                        String screen, boolean crawlKey, boolean crawling, List<ItemStack> arrows) {}

    private record Step(String name, Consumer<ServerPlayer> start, Predicate<ServerPlayer> done) {}

    private static final Drive STAND = new Drive(false, false, false), FORWARD = new Drive(true, false, false);

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, checked, saved;
    private static volatile boolean leaving, warned, crawlHeld;
    private static volatile Ask ask = Ask.NOTHING;
    private static volatile Drive drive = STAND;
    private static volatile Seen seen;
    private static final Set<String> layers = ConcurrentHashMap.newKeySet();
    private static final Map<String, Integer> heard = new ConcurrentHashMap<>();

    // Client thread
    private static int clientTicks;
    private static boolean pulling;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static final ArrayDeque<Step> steps = new ArrayDeque<>();
    private static Step step;
    private static boolean joined;
    private static int waited, started, finished, shots;
    private static long lastDraw;
    private static final List<Projectile> loosed = new ArrayList<>();
    private static double looseSpeed, restedSpeed;
    private static int crawled;
    private static List<ItemStack> before = List.of();
    private static int foodBefore;
    private static final Set<String> covered = new TreeSet<>(), gaps = new TreeSet<>(), findings = new TreeSet<>();
    /** All arrows of the quiver steps, wherever they lie. */
    private static final Map<Item, Integer> stock = new HashMap<>();

    // What the server saw since the last reset
    private static int ticks, sprintTicks, tacticalTicks, aimTicks, bothTicks, firstAim, steady, breathed;
    private static float progress, sprintTime;
    private static double distance, sprinted, stamina;
    private static Vec3 place;
    private static final EnumSet<Pose> poses = EnumSet.noneOf(Pose.class);
    private static int sprintedCm;

    private MobilityCheck() {}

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
                present(mc);
                create(mc, title);
            }
            case RUNNING -> play(mc);
            case QUIT -> quit(mc);
            case REOPEN -> {
                if (!(mc.screen instanceof TitleScreen) || mc.getSingleplayerServer() != null) return;
                leaving = false;
                opening++;
                begin();
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 mobility: refused"); });
            }
            default -> { }
        }
    }

    /** All mods have to be loaded for real. The script has compared the mod ID in each checked JAR. */
    private static void present(Minecraft mc) {
        var file = new Properties();
        try (var in = Files.newInputStream(mc.gameDirectory.toPath().resolve("mobility-check.properties"))) {
            file.load(in);
        } catch (IOException e) {
            throw new IllegalStateException("AF5 mobility: no mod list", e);
        }
        VERSIONS.forEach((id, wanted) -> {
            var mod = ModList.get().getModContainerById(id);
            require(mod.isPresent(), "mod " + id + " is not loaded");
            var version = mod.get().getModInfo().getVersion().toString();
            require(version.contains(wanted), "mod " + id + " has version " + version);
            log("mod {} version={}", id, version);
        });
        configured();
        registries();
        keys(mc);
        for (var name : file.getProperty("events", "").split(",")) {
            if (name.isBlank()) continue;
            try {
                listen(Class.forName(name.strip()).asSubclass(Event.class));
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("AF5 mobility: no event class " + name, e);
            }
        }
    }

    /** The values as the mod reads them, not only as the script wrote them. */
    private static void configured() {
        boolean hunger = Config.DISABLE_HUNGER.get(), bar = Config.HIDE_FOOD_BAR.get();
        log("config disableHunger={} hideFood={}", hunger, bar);
        require(!hunger && !bar, "the sprint mod turns off hunger or hides the food bar");
    }

    private static <T extends Event> void listen(Class<T> type) {
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, true, type, event -> heard.merge(type.getName(), 1, Integer::sum));
        log("listening to {}", type.getName());
    }

    /** What the mods add to any registry, as evidence for a later adapter. */
    private static void registries() {
        for (var registry : BuiltInRegistries.REGISTRY) {
            for (var id : VERSIONS.keySet()) {
                if (id.equals("tacz")) continue;
                var names = registry.keySet().stream().filter(key -> key.getNamespace().equals(id)).map(ResourceLocation::getPath)
                        .sorted().toList();
                if (!names.isEmpty()) log("registry {} {} n={} {}", registry.key().location(), id, names.size(), names);
            }
        }
    }

    /** Only reads the key settings. */
    private static void keys(Minecraft mc) {
        for (var key : mc.options.keyMappings) {
            if (!ofMods(key.getName() + " " + key.getCategory())) continue;
            var same = new ArrayList<String>();
            for (var other : mc.options.keyMappings) if (other != key && !key.isUnbound() && key.same(other)) same.add(other.getName());
            log("key {} on {} shared with {}", key.getName(), key.saveString(), same);
            if (!same.isEmpty()) findings.add("key " + key.getName() + " shared with " + same);
        }
    }

    private static boolean ofMods(String name) {
        var text = name.toLowerCase(Locale.ROOT);
        return VERSIONS.keySet().stream().anyMatch(id -> !id.equals("tacz") && text.contains(id));
    }

    private static void create(Minecraft mc, TitleScreen title) {
        begin();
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

    /** No server runs yet. */
    private static void begin() {
        steps.clear();
        step = null;
        joined = false;
        waited = 0;
        seen = null;
        ask = Ask.NOTHING;
        drive = STAND;
        crawlHeld = pulling = false;
        stage = Stage.RUNNING;
    }

    private static void play(Minecraft mc) {
        var player = mc.player;
        if (player == null || mc.gameMode == null) return;
        var asked = ask;
        // Any other screen stays, and the check then ends as stuck and names it.
        if (asked != Ask.NOTHING && (mc.screen == null || mc.screen instanceof Quiet)) {
            var operator = IClientPlayerGunOperator.fromLocalPlayer(player);
            switch (asked) {
                // Once, like a double tap. If something ends the sprint, it stays ended.
                case SPRINT -> player.setSprinting(true);
                // The mod's own packet, which its key is said to send as well. The server decides.
                case TACTICAL -> PacketDistributor.sendToServer(new SprintPacket(true));
                case NO_TACTICAL -> PacketDistributor.sendToServer(new SprintPacket(false));
                case AIM -> { mc.options.keyUse.setDown(true); operator.aim(true); }
                case UNAIM -> { mc.options.keyUse.setDown(false); operator.aim(false); }
                case RELOAD -> operator.reload();
                case USE -> {
                    // Without a screen Minecraft would let go at once, because no button is held.
                    mc.setScreen(new Quiet());
                    mc.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                }
                case RELEASE -> {
                    mc.gameMode.releaseUsingItem(player);
                    mc.setScreen(null);
                }
                case PULL -> {
                    // The two public calls with which Minecraft's MouseHandler passes a pressed button on.
                    var button = mc.options.keyAttack.getKey();
                    KeyMapping.set(button, true);
                    KeyMapping.click(button);
                    pulling = true;
                }
                case LOOSE -> {
                    pulling = false;
                    KeyMapping.set(mc.options.keyAttack.getKey(), false);
                    // Other actions share the button. None may find this click later, least of all TaCZ with a gun in the hand.
                    for (var key : mc.options.keyMappings)
                        if (key.getKey().equals(mc.options.keyAttack.getKey())) while (key.consumeClick()) { }
                }
                default -> { }
            }
            ask = Ask.NOTHING;
        }
        // Again in every tick, because Minecraft lets go of all keys when a screen opens or the window gets the mouse.
        if (pulling) mc.options.keyAttack.setDown(true);
        var crawl = crawlKey(mc);
        if (crawlHeld || crawl.isDown()) crawl.setDown(crawlHeld);
        seen = new Seen(player.getInventory().selected, player.getMainHandItem().copy(), player.isSprinting(), player.isUsingItem(),
                player.getPose(), mc.isWindowActive(), mc.mouseHandler.isMouseGrabbed(), String.valueOf(mc.screen), crawl.isDown(),
                crawling(player), arrows(player));
    }

    /** Only ParCool's own mapping. Others on the same key stay untouched. */
    private static KeyMapping crawlKey(Minecraft mc) {
        for (var key : mc.options.keyMappings) if (key.getName().equals(CRAWL_KEY)) return key;
        throw new IllegalStateException("AF5 mobility: no key mapping " + CRAWL_KEY);
    }

    private static boolean crawling(Player player) {
        var ability = Parkourability.get(player);
        return ability != null && ability.get(ParCoolActions.CRAWL).isDoing();
    }

    /** Empty, and does not pause. */
    private static final class Quiet extends Screen {
        private Quiet() { super(Component.empty()); }

        @Override public boolean isPauseScreen() { return false; }
    }

    /** NeoForge's own place to change movement, after the keys were read and before Minecraft uses them. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void move(MovementInputUpdateEvent event) {
        var now = drive;
        if (stage != Stage.RUNNING || now.equals(STAND) || !(event.getEntity() instanceof LocalPlayer player)) return;
        var input = event.getInput();
        input.up = now.forward;
        input.forwardImpulse = !now.forward ? 0 : player.isMovingSlowly() ? (float) player.getAttributeValue(Attributes.SNEAKING_SPEED) : 1;
        input.shiftKeyDown = now.sneak;
        input.jumping = now.jump;
    }

    @SubscribeEvent
    public static void drawn(RenderGuiLayerEvent.Post event) {
        if (stage == Stage.RUNNING) layers.add(event.getName().toString());
    }

    @SubscribeEvent
    public static void told(ClientChatReceivedEvent.System event) {
        if (event.isOverlay() && event.getMessage().getContents() instanceof TranslatableContents text
                && text.getKey().equals("message.afterfall.rest.sprint")) warned = true;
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
            log("findings={}", findings);
            log("{} covered={} gaps={}", gaps.isEmpty() ? "PASS" : "INCOMPLETE", covered, gaps);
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
            reset(player);
            if (opening == 1) first(player);
            else second(player);
        }
        watch(player);
        require(player.isAlive() && player.getHealth() >= player.getMaxHealth(), "the player was hurt, " + state(player));
        require(shots == 0, "a gun was fired");
        if (step == null) {
            step = steps.poll();
            if (step == null) {
                before = inventory(player);
                foodBefore = player.getFoodData().getFoodLevel();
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
        require(AfterfallConfig.ALPHA1_OUTBREAK.get() && AfterfallConfig.FATIGUE_MINUTES.get() > 0, "Afterfall's hunger rules are off");
        var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
        require(data.getAmmoAmount() >= LOADED + SPARE && data.getFireModeSet().contains(FireMode.SEMI), GUN + " does not suit this check");
        configured();
        actions(player);
        select(player, EMPTY);
        calm("join");
        bow();
        quiver();
        hunger();
        crawl();
        guns();
        parcool();
    }

    /** Everything the player carried has to come back, then sprint, hunger and aiming have to work again. */
    private static void second(ServerPlayer player) {
        var now = inventory(player);
        for (int i = 0; i < now.size(); i++) require(ItemStack.matches(now.get(i), before.get(i)),
                "slot " + i + " came back changed, " + before.get(i) + " " + before.get(i).getComponentsPatch() + " became "
                        + now.get(i) + " " + now.get(i).getComponentsPatch());
        require(player.getFoodData().getFoodLevel() == foodBefore, "food came back changed");
        log("reopened inventory equal food={}", foodBefore);
        conserved(player, "reopening");
        configured();
        covered.add("reopen");
        select(player, EMPTY);
        calm("rejoin");
        cycle("rejoined");
        turn("rejoined");
        sprint("sprint after rejoin");
        measure("rejoined", false, false);
        calm("stop after rejoin");
        tactical("rejoined");
        calm("stop tactical after rejoin");
        draw(0);
        aim("aim after rejoin");
        unaim();
        calm("end");
    }

    // Bow, ammo and quiver

    /**
     * What Minecraft's ordinary use does with the bow is only noted. Its real draw belongs to the left button and is tried through
     * Minecraft's attack mapping, once with loose arrows and once with a quiver. Only an arrow that flies and is used up counts.
     * Otherwise the draw stays a gap, for example because the mod listens to the raw mouse event.
     */
    private static void bow() {
        require(item("compound_bow") instanceof CompoundBowItem, "compound_bow is a " + item("compound_bow").getClass().getName());
        for (var item : BuiltInRegistries.ITEM) if (id(item).getNamespace().equals(BOWS))
            log("item {} class={} components={}", id(item), item.getClass().getName(), new ItemStack(item).getComponents().keySet());
        covered.add("bow items");
        add("hold bow", player -> {
            player.getInventory().setItem(BOW, new ItemStack(item("compound_bow")));
            player.getInventory().setItem(ARROWS, new ItemStack(item("normal_arrow"), 4));
            select(player, BOW);
        }, player -> waited >= 20 && agreed(player));
        add("use bow", player -> {
            loosed.clear();
            ask = Ask.USE;
        }, player -> waited >= DRAW);
        add("let go of bow", player -> ask = Ask.RELEASE, player -> {
            if (waited < 20 || player.isUsingItem() || seen.using || !agreed(player)) return false;
            var left = player.getInventory().getItem(ARROWS);
            log("bow ordinary use projectiles={} speed={} arrows left={} of 4", loosed.size(), round(looseSpeed), left.getCount());
            loosed.clear();
            return true;
        });
        pull("loose", false);
        pull("quiver", true);
        // The bow may hand back an arrow when it is put away. The quiver starts to count only after that.
        add("put bow away", player -> {
            select(player, EMPTY);
            if (!covered.containsAll(java.util.Set.of("bow draw loose", "bow draw quiver"))) gap("bow-draw", "the attack mapping does not shoot the bow, see the lines bow pull");
        }, player -> waited >= 20 && agreed(player));
    }

    private static void pull(String name, boolean fromQuiver) {
        add("lay out " + name, player -> {
            var arrows = new ItemStack(item("normal_arrow"), 4);
            var quiver = new ItemStack(item("quiver"));
            if (fromQuiver) arrows = QuiverStorage.insert(quiver, arrows).copy();
            // A new bow as well, because the last one may still hold an arrow.
            clear(player);
            player.getInventory().setItem(BOW, new ItemStack(item("compound_bow")));
            player.getInventory().setItem(ARROWS, arrows);
            player.getInventory().setItem(QUIVER, fromQuiver ? quiver : ItemStack.EMPTY);
            select(player, BOW);
        }, player -> agreed(player) && settled(player) && waited >= 20);
        add("pull " + name, player -> {
            loosed.clear();
            ask = Ask.PULL;
        }, player -> waited >= PULL);
        add("let fly " + name, player -> {
            log("bow pulled {} using={} ticks={} bow={}", name, player.isUsingItem(), player.getTicksUsingItem(),
                    player.getMainHandItem().getComponentsPatch());
            ask = Ask.LOOSE;
        }, player -> {
            if (waited < 20) return false;
            int left = 0;
            var arrow = item("normal_arrow");
            for (var stack : inventory(player)) if (stack.is(arrow)) left += stack.getCount();
            if (fromQuiver) left += inside(quiver(player)).getOrDefault(arrow, 0);
            log("bow pull {} projectiles={} speed={} arrows left={} of 4", name, loosed.size(), round(looseSpeed), left);
            if (loosed.isEmpty() || left >= 4) gap("bow-draw", "unverified shot from " + name);
            if (!loosed.isEmpty() && left < 4) covered.add("bow draw " + name);
            else if (!loosed.isEmpty()) findings.add("the bow shoots without using an arrow, " + name);
            loosed.clear();
            return true;
        });
    }

    /** Takes away everything of the bow mod. */
    private static void clear(ServerPlayer player) {
        for (int i = 0; i < player.getInventory().getContainerSize(); i++)
            if (id(player.getInventory().getItem(i).getItem()).getNamespace().equals(BOWS)) player.getInventory().setItem(i, ItemStack.EMPTY);
    }

    /** Six different stacks through the mod's own storage, from and to real inventory slots, and every change seen by the client. */
    private static void quiver() {
        add("lay out arrows", player -> {
            clear(player);
            player.getInventory().setItem(BOW, new ItemStack(item("compound_bow")));
            player.getInventory().setItem(QUIVER, new ItemStack(item("quiver")));
            for (int i = 0; i < SIX_ARROWS.size(); i++) {
                // Different counts, so that a mix-up shows.
                var stack = new ItemStack(item(SIX_ARROWS.get(i)));
                stack.setCount(Math.min(i + 2, stack.getMaxStackSize()));
                stock.put(stack.getItem(), stack.getCount());
                player.getInventory().setItem(SIX + i, stack);
            }
            require(stock.size() == SIX_ARROWS.size(), "not six different arrows");
        }, MobilityCheck::settled);
        add("fill quiver", player -> {
            for (int i = 0; i < SIX_ARROWS.size(); i++) put(player, SIX + i);
            var types = types(player);
            log("quiver filled types={} count={} slots={}", types.size(), QuiverStorage.count(quiver(player)),
                    QuiverStorage.contents(quiver(player)).getSlots());
            if (types.size() < SIX_ARROWS.size()) gap("quiver-six", "the quiver took only " + types.size() + " kinds");
            else covered.add("quiver");

            // Writing back what was read must change nothing.
            var copy = quiver(player).copy();
            QuiverStorage.save(copy, QuiverStorage.contents(quiver(player)));
            require(inside(copy).equals(inside(quiver(player))), "saving the quiver's own contents changed them");
        }, MobilityCheck::settled);
        cycle("filled");
        for (int i = 0; i < SIX_ARROWS.size(); i++) turn("round " + (i + 1));
        add("quiver result", player -> {
            conserved(player, "all turns");
            log("quiver kept {}", stock.values().stream().mapToInt(Integer::intValue).sum());
        }, MobilityCheck::settled);
    }

    /** Goes through the selection until every kind was on top. */
    private static void cycle(String name) {
        add("cycle " + name, player -> {
            var wanted = types(player);
            var order = new LinkedHashSet<Item>();
            int most = 2 * Math.max(SIX_ARROWS.size(), QuiverStorage.contents(quiver(player)).getSlots()), turns = 0;
            while (!order.equals(wanted) && turns < most) {
                order.add(QuiverStorage.peek(quiver(player)).getItem());
                QuiverStorage.cycle(quiver(player));
                conserved(player, "cycle");
                turns++;
            }
            log("quiver cycle {} turns={} order={}", name, turns, order.stream().map(MobilityCheck::id).toList());
            require(order.equals(wanted), "the selection reaches only " + order.size() + " of " + wanted.size() + " kinds");
        }, MobilityCheck::settled);
    }

    /** Takes one arrow into the inventory, puts it back and selects the next kind. */
    private static void turn(String name) {
        add("take " + name, player -> {
            var top = QuiverStorage.peek(quiver(player)).getItem();
            var taken = QuiverStorage.takeOne(quiver(player));
            require(taken.getCount() == 1 && taken.is(top), "took " + taken + " instead of one " + id(top));
            player.getInventory().setItem(ARROWS, taken);
            conserved(player, "take");
        }, MobilityCheck::settled);
        add("put back " + name, player -> {
            put(player, ARROWS);
            require(player.getInventory().getItem(ARROWS).isEmpty(), "the quiver does not take its own arrow back");
            QuiverStorage.cycle(quiver(player));
            conserved(player, "cycle after putting back");
        }, MobilityCheck::settled);
    }

    private static void put(ServerPlayer player, int slot) {
        var stack = player.getInventory().getItem(slot);
        // The quiver may have picked it up by itself. The sum below still has to be right.
        if (!stack.isEmpty()) player.getInventory().setItem(slot, QuiverStorage.insert(quiver(player), stack.copy()).copy());
        conserved(player, "insert");
    }

    private static ItemStack quiver(ServerPlayer player) {
        return player.getInventory().getItem(QUIVER);
    }

    private static Map<Item, Integer> inside(ItemStack quiver) {
        var all = new HashMap<Item, Integer>();
        var contents = QuiverStorage.contents(quiver);
        for (int i = 0; i < contents.getSlots(); i++) {
            var stack = contents.getStackInSlot(i);
            if (!stack.isEmpty()) all.merge(stack.getItem(), stack.getCount(), Integer::sum);
        }
        return all;
    }

    private static Set<Item> types(ServerPlayer player) {
        return inside(quiver(player)).keySet();
    }

    /** Quiver and inventory together hold every arrow exactly once. */
    private static void conserved(ServerPlayer player, String after) {
        var all = inside(quiver(player));
        for (var stack : inventory(player)) if (stock.containsKey(stack.getItem())) all.merge(stack.getItem(), stack.getCount(), Integer::sum);
        require(all.equals(stock), "arrows lost or doubled after " + after + ", " + all + " instead of " + stock);
    }

    /** The client shows the same quiver and arrows. */
    private static boolean settled(ServerPlayer player) {
        var there = seen;
        if (waited < 10 || there == null) return false;
        var here = arrows(player);
        for (int i = 0; i < here.size(); i++) if (!ItemStack.matches(here.get(i), there.arrows.get(i))) return false;
        return true;
    }

    private static List<ItemStack> arrows(Player player) {
        var all = new ArrayList<ItemStack>();
        for (int i = ARROWS; i < SIX + SIX_ARROWS.size(); i++) all.add(player.getInventory().getItem(i).copy());
        return all;
    }

    private static Item item(String name) {
        if ("compound_bow".equals(name)) {
            var bows = BuiltInRegistries.ITEM.stream().filter(i -> i instanceof CompoundBowItem).toList();
            require(bows.size() == 1, "expected exactly one registered compound bow " + bows);
            return bows.getFirst();
        }
        var key = ResourceLocation.fromNamespaceAndPath(BOWS, name);
        require(BuiltInRegistries.ITEM.containsKey(key), "no item " + key);
        return BuiltInRegistries.ITEM.get(key);
    }

    @SubscribeEvent
    public static void loosed(EntityJoinLevelEvent event) {
        if (stage != Stage.RUNNING || event.getLevel().isClientSide() || !(event.getEntity() instanceof Projectile projectile)
                || !(projectile.getOwner() instanceof Player)) return;
        loosed.add(projectile);
        looseSpeed = projectile.getDeltaMovement().length();
    }

    // Sprint, hunger and HUD

    private static void hunger() {
        add("rested", player -> {
            select(player, EMPTY);
            rest(player, 0);
        }, player -> waited >= 20 && agreed(player));
        sprint("sprint rested");
        measure("rested", false, false);
        calm("stop rested");
        tactical("rested");
        measure("tactical", false, true);
        calm("stop tactical");

        add("warning", player -> {
            warned = false;
            rest(player, 2 * AfterfallConfig.FATIGUE_MINUTES.get() * 1200 - 30);
        }, player -> warned);
        sprint("sprint exhausted");
        measure("exhausted", true, false);
        calm("stop exhausted");

        // Minecraft ends a sprint at six points of food. No mod may get around that, not even out of a tactical sprint.
        tactical("hungry");
        add("hungry", player -> food(player, 6), player -> !player.isSprinting() && !seen.sprinting);
        add("sprint hungry", player -> {
            reset(player);
            ask = Ask.SPRINT;
        }, player -> {
            if (ticks < 40) return false;
            log("hungry, no sprint, sprint={} tactical={} of {} blocks={}", sprintTicks, tacticalTicks, ticks, round(distance));
            require(sprintTicks <= 3, "sprinted " + sprintTicks + " ticks without food");
            // A walk makes about 0.22 blocks a tick.
            require(distance <= 0.25 * ticks, "faster than a walk without food");
            covered.add("hunger");
            return true;
        });
        calm("stop hungry");
        add("fed", player -> {
            food(player, 20);
            rest(player, 0);
        }, player -> waited >= 20);
    }

    /**
     * The sprint already runs. Minecraft's cost follows exactly from its own statistic, Afterfall's from the seconds. A tactical
     * sprint may end when its stamina does, an ordinary one may not end at all.
     */
    private static void measure(String name, boolean exhausted, boolean tactical) {
        add("measure " + name, player -> {
            food(player, 20);
            layers.clear();
            reset(player);
        }, player -> {
            if (ticks < WINDOW) return false;
            require(tactical || sprintTicks == ticks, "the sprint broke off after " + sprintTicks + " of " + ticks + " ticks");
            int cm = player.getStats().getValue(Stats.CUSTOM.get(Stats.SPRINT_ONE_CM)) - sprintedCm;
            var food = player.getFoodData();
            double cost = food.getExhaustionLevel() + 4 * (5 - food.getSaturationLevel() + 20 - food.getFoodLevel());
            double least = cm * 0.001 + (exhausted ? 0.25 * (WINDOW / 20 - 1) : 0);
            double most = cm * 0.001 + (exhausted ? 0.25 * (WINDOW / 20 + 1) : 0);
            var speed = player.getAttribute(Attributes.MOVEMENT_SPEED).getModifiers().stream().map(each -> each.id().toString()).sorted().toList();
            log("hunger {} cost={} expected={}..{} cm={} blocks={} speed={} modifiers={} sprint={} tactical={} of {} stamina={}", name,
                    round(cost), round(least), round(most), cm, round(distance), round(distance / ticks), speed, sprintTicks, tacticalTicks,
                    ticks, stamina);
            log("hud {} layers={}", name, new TreeSet<>(layers));
            require(cm >= 90 * sprinted, "part of the way did not count as sprinting");
            require(cost >= least - 0.02, "sprinting cost too little food");
            if (cost > most + 0.02) findings.add("sprinting " + name + " cost " + round(cost - most) + " more than without the mods");
            require(layers.contains(VanillaGuiLayers.FOOD_LEVEL.toString()), "the food bar was cancelled while sprinting");
            covered.add("hud");
            if (name.equals("rested")) restedSpeed = distance / ticks;
            if (name.equals("after crawl")) require(Math.abs(distance / ticks - restedSpeed) <= 0.05 * restedSpeed,
                    "the sprint after crawling has another speed than before, " + round(restedSpeed));
            if (!tactical && tacticalTicks > 0) findings.add("an ordinary sprint became tactical by itself");
            if (tactical && tacticalTicks >= 20) covered.add("tactical hunger");
            else if (tactical) gap("tactical-hunger", "only " + tacticalTicks + " tactical ticks measured");
            return true;
        });
    }

    /** Rests until the stamina no longer changes, sprints in the ordinary way and then asks for the tactical sprint. */
    private static void tactical(String name) {
        add("breathe " + name, player -> breathed = 0, player -> waited >= 60 && breathed >= 20 || waited >= 300);
        sprint("sprint to tactical, " + name);
        add("tactical " + name, player -> {
            reset(player);
            ask = Ask.TACTICAL;
        }, player -> {
            if (tacticalTicks == 0 && waited < 40) return false;
            log("tactical {} on={} stamina={} speed={}", name, tacticalTicks > 0, stamina, round(distance / ticks));
            if (tacticalTicks > 0) covered.add("tactical sprint " + name);
            else gap("tactical-sprint", "refused, " + name);
            return true;
        });
    }

    private static boolean tactical(ServerPlayer player) {
        return player.getData(StaminaAttachments.STAMINA.get()).isTacticalSprinting();
    }

    // TaCZ

    private static void guns() {
        draw(0);
        aim("aim standing");
        // Forward while aiming, without a sprint.
        add("advance", player -> {
            drive = FORWARD;
            reset(player);
        }, player -> {
            if (ticks < 40) return false;
            log("advance aim={}/{} sprint={} blocks={}", aimTicks, ticks, sprintTicks, round(distance));
            require(aimTicks == ticks && sprintTicks == 0 && distance > 1, "walking forward broke the aim, " + state(player));
            covered.add("aimed advance");
            return true;
        });
        unaim();

        tactical("to aim");
        add("sprint to aim", player -> {
            reset(player);
            ask = Ask.AIM;
        }, player -> {
            if (ticks < 60) return false;
            log("handoff sprint-aim firstAim={} aim={} sprint={} tactical={} both={} of {} end sprint={} tactical={} aim={} progress={} sprintTime={}",
                    firstAim, aimTicks, sprintTicks, tacticalTicks, bothTicks, ticks, player.isSprinting(), tactical(player),
                    operator(player).getSynIsAiming(), progress, sprintTime);
            if (aimTicks == 0) findings.add("aim is refused while sprinting");
            if (tactical(player) && operator(player).getSynIsAiming()) findings.add("tactical sprint and aim stay on together");
            if (player.isSprinting() && operator(player).getSynIsAiming()) findings.add("sprint and aim stay on together");
            return true;
        });
        unaim();
        calm("stop after handoff");
        aim("aim after sprint");
        covered.add("sprint to aim");

        reload("reload while aiming", false);
        unaim();
        aim("aim after reload");
        unaim();

        draw(1);
        tactical("to reload");
        reload("reload while sprinting", true);
        sprint("sprint after reload");
        calm("stop after reload");
        covered.add("reload");
    }

    /** Names ParCool's actions for this player, and which public questions they answer. Starts none and asks none. */
    private static void actions(ServerPlayer player) {
        var ability = Parkourability.get(player);
        require(ability != null, "ParCool does not know the player");
        Object all = ability.getActions();
        var list = new ArrayList<Object>();
        if (all instanceof Map<?, ?> map) list.addAll(map.values());
        else if (all instanceof Iterable<?> some) some.forEach(list::add);
        else if (all instanceof Object[] some) list.addAll(Arrays.asList(some));
        require(!list.isEmpty(), "ParCool lists no actions, " + all);
        var questions = new TreeSet<String>();
        for (var method : list.getFirst().getClass().getMethods())
            if (method.getParameterCount() == 0 && method.getReturnType() == boolean.class) questions.add(method.getName());
        log("parcool actions n={} {} questions={}", list.size(), list.stream().map(each -> each.getClass().getSimpleName()).sorted().toList(),
                questions);
        covered.add("parcool actions listed");
    }

    /** Crouching and jumping during a tactical sprint and a reload, then everything has to work again. */
    private static void parcool() {
        draw(2);
        tactical("overlap");
        add("overlap", player -> {
            heard.clear();
            reset(player);
            spare(player);
            ask = Ask.RELOAD;
        }, player -> {
            int at = waited % 40;
            drive = new Drive(true, at >= 10 && at < 20 || at >= 35, at >= 25 && at < 28 || at >= 36);
            return waited >= 120;
        });
        calm("recover");
        add("overlap result", player -> {
            // TaCZ may have refused or ended the reload. Then the player asks again.
            if (finished == 0) ask = Ask.RELOAD;
            log("overlap reloads={}/{} sprint={} tactical={} aim={} of {} poses={} events={}", started, finished, sprintTicks, tacticalTicks,
                    aimTicks, ticks, poses, new TreeMap<>(heard));
            if (heard.isEmpty()) gap("parcool-overlap", "no action is known to have started during the reload");
            else covered.add("parcool overlap");
        }, MobilityCheck::reloaded);
        aim("aim after overlap");
        unaim();
        sprint("sprint after overlap");
        calm("stop after overlap");
        covered.add("recovery");
    }

    /** A real ParCool action: crawls on the spot with empty hands while its key is held, gets up afterwards and sprints as before. */
    private static void crawl() {
        add("empty hands", player -> select(player, EMPTY), player -> waited >= 20 && agreed(player));
        calm("before crawl");
        add("crawl", player -> {
            require(!crawling(player) && !seen.crawling, "crawling before the key was held");
            reset(player);
            crawled = 0;
            crawlHeld = true;
        }, player -> {
            boolean now = crawling(player) && seen.crawling && player.getPose() == Pose.SWIMMING && seen.pose == Pose.SWIMMING;
            crawled = now ? crawled + 1 : 0;
            if (crawled < CRAWL) return false;
            require(sprintTicks == 0 && distance < 0.5, "not on the spot, " + state(player));
            log("parcool crawl began after {} ticks, held for {} poses={}", waited - crawled + 1, crawled, poses);
            return true;
        });
        add("get up", player -> crawlHeld = false, player -> {
            require(waited < 100, "still crawling after the key was let go, " + state(player));
            if (waited < 5 || seen.crawlKey || seen.crawling || crawling(player) || player.getPose() != Pose.STANDING
                    || seen.pose != Pose.STANDING) return false;
            log("parcool crawl ended after {} ticks", waited);
            return true;
        });
        calm("after crawl");
        sprint("sprint after crawl");
        measure("after crawl", false, false);
        calm("stop after crawl");
        add("crawl result", player -> covered.add("parcool crawl"), player -> true);
    }

    private static void draw(int slot) {
        add("draw gun " + slot, player -> {
            if (opening == 1) player.getInventory().setItem(slot, GunItemBuilder.create().setId(GUN).setAmmoCount(LOADED)
                    .setAmmoInBarrel(true).setFireMode(FireMode.SEMI).build().copy());
            lastDraw = operator(player).getDataHolder().drawTimestamp;
            select(player, slot);
        }, player -> waited >= 20 && agreed(player) && operator(player).getDataHolder().drawTimestamp != lastDraw
                && operator(player).getSynDrawCoolDown() == 0);
    }

    /** Waits until the progress no longer changes, because its scale is not in the evidence. */
    private static void aim(String name) {
        add(name, player -> ask = Ask.AIM, player -> waited >= 10 && operator(player).getSynIsAiming() && progress > 0 && steady >= 5
                && !player.isSprinting());
    }

    private static void unaim() {
        add("stop aiming", player -> {
            drive = STAND;
            ask = Ask.UNAIM;
        }, player -> waited >= 10 && !operator(player).getSynIsAiming() && steady >= 5);
    }

    private static void reload(String name, boolean sprinting) {
        add(name, player -> {
            reset(player);
            spare(player);
            ask = Ask.RELOAD;
        }, player -> {
            if (finished == 0 && (waited < 60 || operator(player).getSynReloadState().getStateType().isReloading())) return false;
            log("{} reloads={}/{} sprint={} tactical={} aim={} of {}", name, started, finished, sprintTicks, tacticalTicks, aimTicks, ticks);
            if (sprinting && finished > 0 && tactical(player)) findings.add("a reload does not end the tactical sprint");
            if (finished == 0) findings.add(name + (started == 0 ? " is refused" : " is broken off"));
            else if (sprinting && player.isSprinting()) findings.add("a reload does not end the sprint");
            return true;
        });
        if (sprinting) calm("stop, " + name);
        add("rounds, " + name, player -> {
            if (finished == 0) ask = Ask.RELOAD;
        }, MobilityCheck::reloaded);
    }

    /** One finished reload, and every round in the gun. */
    private static boolean reloaded(ServerPlayer player) {
        if (finished == 0 || waited < 10 || operator(player).getSynReloadState().getStateType().isReloading() || !agreed(player)) return false;
        require(finished == 1, "reloaded " + finished + " times");
        int loaded = loaded(player.getMainHandItem()), loose = 0;
        var ammo = rounds();
        for (var stack : inventory(player)) if (stack.is(ammo.getItem())) loose += stack.getCount();
        require(loaded == TOTAL && loose == 0, "wrong number of rounds, " + loaded + " loaded and " + loose + " loose");
        log("rounds={} started={}", loaded, started);
        return true;
    }

    private static void spare(ServerPlayer player) {
        started = finished = 0;
        player.getInventory().setItem(ROUNDS, rounds());
    }

    private static ItemStack rounds() {
        return AmmoItemBuilder.create().setId(TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId())
                .setCount(SPARE).build();
    }

    // Common steps

    private static void add(String name, Consumer<ServerPlayer> start, Predicate<ServerPlayer> done) {
        steps.add(new Step(name, start, done));
    }

    private static void sprint(String name) {
        add(name, player -> {
            drive = FORWARD;
            reset(player);
            ask = Ask.SPRINT;
        }, player -> waited >= 20 && player.isSprinting() && seen.sprinting && sprintTicks >= 15);
    }

    private static void calm(String name) {
        add(name, player -> drive = STAND, player -> {
            if (waited < 20 || player.isSprinting() || player.isUsingItem() || !player.onGround() || player.getPose() != Pose.STANDING
                    || operator(player).getSynReloadState().getStateType().isReloading() || !agreed(player)
                    || seen.sprinting || seen.using || seen.pose != Pose.STANDING || !seen.screen.equals("null")) return false;
            if (!tactical(player)) return true;
            // Perhaps only the released key ends it, and no key was pressed here. Asks as that key would, at most once a second.
            if (waited % 20 == 0) {
                findings.add("tactical sprint stays on after the sprint until it is told to end");
                ask = Ask.NO_TACTICAL;
            }
            return false;
        });
    }

    private static void gap(String name, String reason) {
        if (gaps.add(name)) log("gap {} {}", name, reason);
    }

    private static void food(ServerPlayer player, int level) {
        var food = player.getFoodData();
        food.setFoodLevel(level);
        food.setSaturation(level == 20 ? 5 : 0);
        food.setExhaustion(0);
    }

    private static void rest(ServerPlayer player, int awake) {
        player.getStats().setValue(player, Stats.CUSTOM.get(Stats.TIME_SINCE_REST), awake);
    }

    private static void reset(ServerPlayer player) {
        ticks = sprintTicks = tacticalTicks = aimTicks = bothTicks = steady = 0;
        firstAim = -1;
        distance = sprinted = 0;
        place = player.position();
        poses.clear();
        sprintedCm = player.getStats().getValue(Stats.CUSTOM.get(Stats.SPRINT_ONE_CM));
    }

    private static void watch(ServerPlayer player) {
        // Gone before they hit anything or can be picked up.
        loosed.forEach(Projectile::discard);
        var operator = operator(player);
        boolean aiming = operator.getSynIsAiming();
        ticks++;
        if (player.isSprinting()) sprintTicks++;
        if (aiming) {
            if (firstAim < 0) firstAim = ticks;
            aimTicks++;
            if (player.isSprinting()) bothTicks++;
        }
        float now = operator.getSynAimingProgress();
        steady = now == progress ? steady + 1 : 0;
        progress = now;
        sprintTime = operator.getSynSprintTime();
        double left = player.getData(StaminaAttachments.STAMINA.get()).getStamina();
        breathed = left == stamina ? breathed + 1 : 0;
        stamina = left;
        if (tactical(player)) tacticalTicks++;
        double way = player.position().subtract(place).horizontalDistance();
        distance += way;
        if (player.isSprinting()) sprinted += way;
        place = player.position();
        poses.add(player.getPose());
    }

    private static IGunOperator operator(ServerPlayer player) {
        return IGunOperator.fromLivingEntity(player);
    }

    /** Minecraft's own packet for another hotbar slot. */
    private static void select(ServerPlayer player, int slot) {
        player.getInventory().selected = slot;
        player.connection.send(new ClientboundSetCarriedItemPacket(slot));
    }

    /** Whether the client holds the same slot and exactly the same item. */
    private static boolean agreed(ServerPlayer player) {
        var there = seen;
        return there != null && there.slot == player.getInventory().selected && ItemStack.matches(there.stack, player.getMainHandItem());
    }

    private static List<ItemStack> inventory(ServerPlayer player) {
        var all = new ArrayList<ItemStack>();
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) all.add(player.getInventory().getItem(i).copy());
        return all;
    }

    /** Magazine and chamber. */
    private static int loaded(ItemStack stack) {
        return stack.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : -1;
    }

    private static ResourceLocation id(Item item) {
        return BuiltInRegistries.ITEM.getKey(item);
    }

    private static double round(double value) {
        return Math.round(value * 1000) / 1000.0;
    }

    private static String state(ServerPlayer player) {
        return "step " + (step == null ? "none" : step.name) + " after " + waited + ", asked " + ask + ", sprint " + player.isSprinting()
                + ", tactical " + tactical(player) + " stamina " + stamina
                + ", aim " + operator(player).getSynIsAiming() + " " + progress + ", using " + player.isUsingItem() + ", pose " + player.getPose()
                + ", reloads " + started + "/" + finished + ", projectiles " + loosed.size() + ", food " + player.getFoodData().getFoodLevel()
                + ", health " + player.getHealth() + ", client " + seen;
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

    @SubscribeEvent
    public static void fired(GunShootEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER && event.getShooter() instanceof Player) shots++;
    }

    @SubscribeEvent
    public static void reloading(GunReloadEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER && event.getEntity() instanceof Player) started++;
    }

    @SubscribeEvent
    public static void reloaded(GunFinishReloadEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER && event.getEntity() instanceof Player) finished++;
    }

    private static void log(String text, Object... values) {
        LogUtils.getLogger().info("AF5 mobility " + text, values);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 mobility at " + stage + " opening " + opening + ": " + reason);
    }
}
