package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunReloadEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import dev.afterfall.GuardDuty.Saved;
import dev.afterfall.GuardDuty.Step;
import java.lang.reflect.Modifier;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Container;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Connects {@link KeptReloadWeapon} as the only adapter and lets one guard run its errand in a single-player world, as
 * GuardSoleCheck did with the adapter before it. The reload is interrupted by a real unload and by leaving the world.
 *
 * <p>GuardKeptCheck showed that this adapter keeps a reload when the same guard returns. Here another guard object returns, whose
 * gun TaCZ has never drawn. The adapter must not take the reload of the old one for its own: every guard object is drawn and
 * reloaded once. {@link KeptReloadWeapon#ready} is compared with TaCZ's own states in every tick. It is only asked. Nobody shoots.
 *
 * <p>Only for a hosted runner, in its own new world, without keys or mouse and without a network. Guard and barrel are far
 * from the owner, so only this check's tickets load them.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardKeptWorldCheck {
    private static final String WORLD = "guard-kept-world-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guard_kept_world", Comparator.comparingLong(ChunkPos::toLong));
    /** Neighbors. The guard comes from its own chunk and reaches the barrel without leaving it. */
    private static final ChunkPos STORE = new ChunkPos(399, 400), HOME = new ChunkPos(400, 400);
    private static final BlockPos DEPOT = STORE.getBlockAt(15, -60, 5), BELL = HOME.getBlockAt(8, -60, 5);
    /** Distance of a ticket on the barrel's chunk. The near one loads that chunk only, the wide one all that GuardHold asks for. */
    private static final int NEAR = 0, WIDE = 3;
    private static final int OPENINGS = 2;
    /** Ticks inside a reload before it is interrupted, ticks without the guard, ticks for one stage, client ticks for all. */
    private static final int DEEP = 10, ALONE = 100, PATIENCE = 2000, CLIENT = 20 * 60 * 9;
    /** Calm ticks after which a loaded gun has to be ready. The adapter waits two ticks for TaCZ's states. */
    private static final int SETTLED = 3;

    private enum Stage { TITLE, GENERATING, LOADING, FIRST, UNLOADING, AWAY, RETURNING, SECOND, THIRD, QUIT, CLOSING, REOPEN, CLOSED }

    private record Before(UUID id, Vec3 position, ItemStack gun, ItemStack hand, CompoundTag duty) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, saved, known = -1;
    private static volatile boolean leaving, shot;

    // Client thread
    private static int clientTicks;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static PreparedGuns guns;
    private static KeptReloadWeapon adapter;
    /** All calls and reloads so far, and the numbers when the present guard object appeared. */
    private static int initials, draws, reloads, oldDraws, oldReloads;
    private static MinecraftServer running;
    private static int waited, stack, needed, reloading, calm, ready;
    private static boolean busy, drawing;
    private static UUID owner;
    private static Responder guard;
    /** The very stack in the hand of the present guard object. */
    private static ItemStack held;
    private static BarrelBlockEntity store;
    private static String caliber;
    private static List<GuardDepot.Entry> receipt;
    private static Before before;
    private static final Set<Step> steps = EnumSet.noneOf(Step.class);
    private static final Set<Integer> corners = new HashSet<>();

    private GuardKeptWorldCheck() {}

    // Adapter

    /** The real calls, only counted. */
    private static final class Counted implements PreparedGuns.Access {
        @Override public Object operator(Responder guard) { return PreparedGuns.TACZ.operator(guard); }
        @Override public Object data(Responder guard) { return PreparedGuns.TACZ.data(guard); }

        @Override public void initialData(Responder guard) {
            initials++;
            PreparedGuns.TACZ.initialData(guard);
        }

        @Override public void draw(Responder guard) {
            draws++;
            own = true;
            try {
                PreparedGuns.TACZ.draw(guard);
            } finally {
                own = false;
            }
            drawnAt = operator(guard) instanceof IGunOperator gun ? gun.getDataHolder().drawTimestamp : 0;
            wall = System.currentTimeMillis();
            nano = System.nanoTime();
            free = counting = false;
        }
    }

    // Who else draws? In run 52348379443 TaCZ was drawing at the last exit, although this adapter had not drawn again.

    /** TaCZ's time of the last draw, as this adapter's own draw left it, and both clocks at that moment. Server thread only. */
    private static long drawnAt, wall, nano;
    /** Inside this adapter's draw. */
    private static volatile boolean own;
    /** Since the last draw the draw time was seen running, and then over. Before that, TaCZ's synced 0 can be an old value. */
    private static boolean counting, free;
    /** Draws by somebody else, draw times that came back without a draw, and server ticks after the last checked one. */
    private static int foreign, jumps, closing;
    private static String lastPlace = "nowhere";

    /** Compares TaCZ's clock with the last own draw. Only reads and logs. The result is required at the last exit. */
    private static void trace(String place) {
        if (guard == null || draws == oldDraws) return;
        long at = operator().getDataHolder().drawTimestamp, left = operator().getSynDrawCoolDown();
        if (at != drawnAt) {
            foreign++;
            LogUtils.getLogger().warn("AF5 world foreign draw {} between '{}' and '{}', {} to {}, {}", foreign, lastPlace, place, drawnAt, at, tacz());
            drawnAt = at;
            free = counting = false;
        } else if (left > 0 && free) {
            jumps++;
            LogUtils.getLogger().warn("AF5 world draw time came back {} without a draw between '{}' and '{}', {}", jumps, lastPlace, place, tacz());
            free = false;
        }
        if (left > 0) counting = true;
        else if (counting) free = true;
        lastPlace = place;
    }

    /** Everything that could move the draw time: TaCZ's record of this guard, both clocks, the gun's data and the server. */
    private static String tacz() {
        long now = System.currentTimeMillis();
        var data = operator().getDataHolder();
        var text = new StringBuilder(state()).append(", stage ").append(stage).append(", ticks since the last check ").append(closing)
                .append(", now ").append(now).append(", clocks apart ").append(now - wall - (System.nanoTime() - nano) / 1_000_000)
                .append(" ms, same stack ").append(guard.getMainHandItem() == held).append(", prepared ").append(guns.preparedFor(guard, held))
                .append(", players ").append(running.getPlayerList().getPlayerCount()).append(", paused ").append(running.isPaused())
                .append(", gun data ").append(TimelessAPI.getCommonGunIndex(GUN).map(System::identityHashCode).orElse(0))
                .append(", holder ").append(System.identityHashCode(data));
        // The supplier of the gun shows by its class who has drawn last.
        for (var field : data.getClass().getFields()) {
            if (Modifier.isStatic(field.getModifiers())) continue;
            try {
                var value = field.get(data);
                text.append(' ').append(field.getName()).append('=').append(value == null || value instanceof Number
                        || value instanceof Boolean || value instanceof Enum<?> ? value : value.getClass().getName());
            } catch (IllegalAccessException failure) {
                text.append(' ').append(field.getName()).append("=unreadable");
            }
        }
        return text.toString();
    }

    /** From memory and not in this project's evidence, so it may be missing. Only logs. Its stack trace names whoever draws. */
    @SuppressWarnings("unchecked")
    private static void listenForDraws() {
        try {
            var type = (Class<Event>) Class.forName("com.tacz.guns.api.event.common.GunDrawEvent").asSubclass(Event.class);
            NeoForge.EVENT_BUS.addListener(type, event -> {
                if (!own) LogUtils.getLogger().info("AF5 world draw event at {}, not by this adapter, {}", stage, event, new Throwable("who draws"));
            });
            LogUtils.getLogger().info("AF5 world draw event found");
        } catch (ReflectiveOperationException | RuntimeException missing) {
            LogUtils.getLogger().info("AF5 world draw event missing, {}", missing.toString());
        }
    }

    @SubscribeEvent
    public static void beforeServer(ServerTickEvent.Pre event) { trace("before a server tick"); }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void beforeGuard(EntityTickEvent.Pre event) { if (guard != null && event.getEntity() == guard) trace("before the guard's tick"); }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void afterGuard(EntityTickEvent.Post event) { if (guard != null && event.getEntity() == guard) trace("after the guard's tick"); }

    /** Once for the whole game, like TaczGuard, which this build leaves out. */
    @SubscribeEvent
    public static void starting(ServerAboutToStartEvent event) {
        if (adapter != null) return;
        require(GuardWeapon.KNOWN.isEmpty(), "another adapter is connected");
        guns = new PreparedGuns(new Counted());
        adapter = new KeptReloadWeapon(guns);
        // Also for its PreparedGuns.
        adapter.listen();
        GuardWeapon.KNOWN.add(adapter);
        listenForDraws();
    }

    @SubscribeEvent
    public static void reload(GunReloadEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER && guard != null && event.getEntity() == guard) reloads++;
    }

    /** By anybody, on either side. */
    @SubscribeEvent public static void pulled(GunShootEvent event) { shot = true; }

    @SubscribeEvent public static void fired(GunFireEvent event) { shot = true; }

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
                if (mc.screen instanceof TitleScreen title) create(mc, title);
            }
            case QUIT -> quit(mc);
            case REOPEN -> {
                if (!(mc.screen instanceof TitleScreen) || mc.getSingleplayerServer() != null) return;
                leaving = false;
                known = -1;
                opening++;
                stage = Stage.LOADING;
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 world: refused"); });
            }
            default -> { }
        }
    }

    private static void create(Minecraft mc, TitleScreen title) {
        stage = Stage.GENERATING;
        var rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
        var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                rules, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(5L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                        .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
    }

    /** The same calls as the pause menu. The second one returns when the server has saved and ended. */
    private static void quit(Minecraft mc) {
        stage = Stage.CLOSING;
        mc.level.disconnect();
        leaving = true;
        mc.disconnect(new TitleScreen());
        require(saved == opening, "the server ended without a checked save");
        // The adapter belongs to the game, not to the world. It must not take a guard of a closed world along.
        require(known == 0, known + " preparations outlived their world");
        require(!shot, "somebody shot");
        LogUtils.getLogger().info("AF5 world closed opening={} known={}", opening, known);
        if (opening == OPENINGS) {
            stage = Stage.CLOSED;
            LogUtils.getLogger().info("AF5 world PASS one adapter, three guard objects drawn and reloaded once each, no shot");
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
        var now = stage;
        trace("after a server tick");
        if (now == Stage.QUIT || now == Stage.CLOSING) closing++;
        if (server.isDedicatedServer() || now.compareTo(Stage.GENERATING) < 0 || now.compareTo(Stage.THIRD) > 0
                || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        require(!shot, "somebody shot, " + state());
        require(GuardWeapon.KNOWN.size() == 1 && GuardWeapon.KNOWN.getFirst() == adapter, "not only this adapter is connected");
        if (now == Stage.GENERATING) {
            if (player.tickCount < 100) return;
            equip(player);
            hold(server);
            next(Stage.LOADING);
            return;
        }
        require(++waited < PATIENCE, "stuck, " + state());
        if (server != running) {
            require(now == Stage.LOADING && opening > 1, "another server");
            hold(server);
        }
        owner(player);
        switch (now) {
            case LOADING -> load();
            case FIRST, SECOND -> {
                if (!interrupt(player)) return;
                if (now == Stage.SECOND) {
                    leave();
                    return;
                }
                require(guard.chunkPosition().equals(HOME), "the guard is in another chunk, " + state());
                level().getChunkSource().removeRegionTicket(TICKET, STORE, WIDE, STORE);
                next(Stage.UNLOADING);
            }
            case UNLOADING -> {
                alone();
                if (guard.getRemovalReason() != Entity.RemovalReason.UNLOADED_TO_CHUNK
                        || level().areEntitiesLoaded(HOME.toLong())) return;
                before = snapshot();
                require(before.hand().getCount() == needed && rounds(before.gun()) == 2, "unloaded too late, " + state());
                require(draws == 1 && reloads == 1 && forgotten(), "still prepared, or not prepared once, " + state());
                log("unloaded");
                next(Stage.AWAY);
            }
            case AWAY -> {
                alone();
                require(level().getEntity(before.id()) == null && !level().areEntitiesLoaded(HOME.toLong()) && forgotten(),
                        "the guard or its preparation came back too early");
                if (waited < ALONE) return;
                level().getChunkSource().addRegionTicket(TICKET, STORE, WIDE, STORE);
                next(Stage.RETURNING);
            }
            case RETURNING -> {
                alone();
                // It appears at the end of a tick, so it has not done anything yet.
                if (!(level().getEntity(before.id()) instanceof Responder back)) return;
                returned(back);
                next(Stage.SECOND);
            }
            case THIRD -> finish(player);
            default -> { }
        }
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 world stage={} opening={} after={}", to, opening, waited);
        waited = 0;
        stage = to;
    }

    private static void equip(ServerPlayer player) {
        owner = player.getUUID();
        var ammo = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId();
        caliber = ammo.toString();
        require(count(player.getInventory()) == 0, "the owner already has such rounds");
        var round = AmmoItemBuilder.create().setId(ammo).setCount(1).build().copy();
        stack = round.getMaxStackSize();
        player.getInventory().setItem(9, round.copyWithCount(stack));
    }

    private static void hold(MinecraftServer server) {
        running = server;
        var chunks = level().getChunkSource();
        require(chunks.getChunkNow(STORE.x, STORE.z) == null && chunks.getChunkNow(HOME.x, HOME.z) == null,
                "something else loaded the chunks");
        chunks.addRegionTicket(TICKET, STORE, NEAR, STORE);
        chunks.addRegionTicket(TICKET, STORE, WIDE, STORE);
    }

    private static void load() {
        if (opening > 1) {
            if (!(level().getEntity(before.id()) instanceof Responder back)) return;
            store = barrel();
            returned(back);
            next(Stage.THIRD);
            return;
        }
        // GuardHold blocks a depot for a moment while its surroundings are loading.
        for (int x = -2; x <= 2; x++)
            for (int z = -2; z <= 2; z++)
                if (!level().areEntitiesLoaded(ChunkPos.asLong(STORE.x + x, STORE.z + z))) return;
        if (!level().isPositionEntityTicking(BELL)) return;
        build();
        next(Stage.FIRST);
    }

    private static void build() {
        level().setBlockAndUpdate(BELL, Blocks.BELL.defaultBlockState());
        level().setBlockAndUpdate(DEPOT, Blocks.BARREL.defaultBlockState());
        store = barrel();
        var ammo = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId();
        var round = AmmoItemBuilder.create().setId(ammo).setCount(1).build().copy();
        // More than one full stack stays, so a second withdrawal would find enough.
        for (int slot = 0; slot < 2; slot++) store.setItem(slot, round.copyWithCount(stack));

        guard = Responder.Role.SOLDIER.type.get().create(level());
        guard.moveTo(BELL.south(2).getBottomCenter());
        guard.station(BELL);
        guard.setItemSlot(EquipmentSlot.MAINHAND, GunItemBuilder.create().setId(GUN).setAmmoCount(1).setAmmoInBarrel(true).build());
        held = guard.getMainHandItem();
        require(level().addFreshEntity(guard) && guard.onDuty(), "no guard on duty");
        var gun = adapter.gun(guard).orElse(null);
        require(gun != null && gun.loaded() == 1, "TaCZ does not count this guard's rounds: " + gun);
        needed = gun.capacity() - gun.loaded();
        require(needed > 1 && needed < stack, "this gun does not suit the check: " + gun);
        GuardGoal.assign(guard, store);
    }

    /** True in the middle of a reload, with all rounds still in the hand. */
    private static boolean interrupt(ServerPlayer player) {
        observe(player);
        if (receipt == null) {
            require(draws == 0, "drawn without a reload, " + state());
            if (guard.getOffhandItem().isEmpty()) return false;
            receipt = receipts();
            require(receipt.size() == 1 && receipt.getFirst().guard().equals(guard.getUUID())
                    && receipt.getFirst().count() == needed && guard.getOffhandItem().getCount() == needed,
                    "wrong collection, " + receipt + ", " + state());
        }
        once();
        require(guard.getOffhandItem().getCount() == needed && rounds(held) == 2,
                "TaCZ filled the gun before the interruption, " + state());
        if (reloading < DEEP) return false;
        require(draws == oldDraws + 1 && reloads == oldReloads + 1, "not drawn or reloaded once, " + state());
        // The state that must not be passed on to the next guard object.
        require(entries(adapter, "loading").get(guard) == held, "the adapter does not know its own reload, " + state());
        return true;
    }

    /** What came back, before the guard could act. */
    private static void returned(Responder back) {
        require(back != guard && back.getMainHandItem() != held, "still the old guard or gun");
        require(forgotten(), "the old guard is still prepared");
        guard = back;
        held = back.getMainHandItem();
        require(forgotten(), "prepared before it did anything");
        require(!entries(adapter, "loading").containsKey(guard) && !entries(adapter, "asked").containsKey(guard),
                "took over the reload of the old guard");
        require(guard.role == Responder.Role.SOLDIER && guard.assignedTo(BELL) && guard.getRestrictCenter().equals(BELL),
                "guard lost its post, " + state());
        require(guard.position().distanceTo(before.position()) < 1.5, "guard is not where it was, " + before.position() + ", " + state());
        require(ItemStack.matches(guard.getOffhandItem(), before.hand()) && ItemStack.matches(held, before.gun()),
                "guard has other rounds or another gun, " + state());
        require(guard.getPersistentData().getCompound(GuardGoal.GUARD).equals(before.duty()), "another assignment");
        LogUtils.getLogger().info("AF5 world back opening={} prepared=false ready=false known={}", opening, guns.size());
        steps.clear();
        corners.clear();
        reloading = calm = ready = 0;
        busy = drawing = false;
        oldDraws = draws;
        oldReloads = reloads;
    }

    /** The complete native reload, then an ordinary patrol with a gun that stays prepared and ready. */
    private static void finish(ServerPlayer player) {
        observe(player);
        once();
        if (!guard.getOffhandItem().isEmpty() || busy) {
            calm = ready = 0;
            return;
        }
        if (++calm >= SETTLED) {
            require(adapter.ready(guard), "not ready with a loaded gun, " + state());
            ready++;
        }
        for (int corner = 0; corner < 4; corner++)
            if (BELL.offset(corner < 2 ? 3 : -3, 0, corner % 2 == 0 ? 3 : -3).closerToCenterThan(guard.position(), 2)) corners.add(corner);
        if (corners.size() < 4 || ready == 0) return;
        require(rounds(held) == needed + 2 && draws == oldDraws + 1 && reloads == oldReloads + 1
                && guard.onDuty() && goal().duty().step() == Step.PATROL, "not one complete reload and a patrol, " + state());
        // The result of the errand, before anything of the exit can touch it.
        before = snapshot();
        log("loaded");
        leave();
    }

    private static void observe(ServerPlayer player) {
        balance(player);
        steps.add(goal().duty().step());
        require(receipt == null || !steps.contains(Step.WALK) || stage == Stage.FIRST, "second errand, " + state());
        // A few ticks, so that TaCZ has set its own state after loading.
        busy = guard.tickCount > 5 && operator().getSynReloadState().getStateType().isReloading();
        if (busy) reloading++;
        ask();
    }

    /** What a fire hook would ask, and nothing more. The answers have to agree with TaCZ and must not change anything. */
    private static void ask() {
        require(entries(reader(), "drawn").isEmpty(), "the ordinary adapter has drawn a gun");
        require(initials == draws && draws - oldDraws <= 1, "drawn more than once, " + state());
        boolean expected = draws > oldDraws;
        var copy = held.copy();
        var hand = guard.getOffhandItem().copy();
        var phase = operator().getSynReloadState().getStateType();
        long left = operator().getSynDrawCoolDown();
        if (expected && left > 0) drawing = true;
        int calls = draws, begun = reloads;

        boolean yes = adapter.ready(guard);
        require(!yes || expected && drawing && left == 0 && !phase.isReloading(), "ready while TaCZ is not, " + state());
        require(guns.preparedFor(guard, held) == expected, "answered " + !expected + ", " + state());
        require(!guns.preparedFor(guard, copy) && !guns.preparedFor(guard, ItemStack.EMPTY), "another gun counts, " + state());

        require(draws == calls && initials == calls && reloads == begun && guns.size() == (expected ? 1 : 0)
                && guard.getMainHandItem() == held && ItemStack.matches(held, copy) && ItemStack.matches(guard.getOffhandItem(), hand)
                && operator().getSynReloadState().getStateType() == phase && operator().getSynDrawCoolDown() == left
                && adapter.ready(guard) == yes, "asking changed something, " + state());
    }

    private static boolean forgotten() {
        return guns.size() == 0 && !guns.preparedFor(guard, held) && !adapter.ready(guard);
    }

    private static Object reader() {
        return field(adapter, "reader");
    }

    /** Private records of the two adapters. Only read, so that neither has to change for this check. */
    private static Map<?, ?> entries(Object of, String name) {
        return (Map<?, ?>) field(of, name);
    }

    private static Object field(Object of, String name) {
        try {
            var field = of.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(of);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("AF5 world: an adapter has changed", failure);
        }
    }

    private static IGunOperator operator() {
        return IGunOperator.fromLivingEntity(guard);
    }

    /** The barrel, also while its guard is being unloaded, away or coming back. Looks at nothing in the guard's chunk. */
    private static void alone() {
        require(barrel() == store && !store.isRemoved(), "the barrel was unloaded too");
        require(count(store) == 2 * stack - needed && receipts().equals(receipt) && !blocked(), "barrel changed, " + receipts());
    }

    /** Waits for the client to leave. Otherwise the guard would go on, and a slow runner could miss the moment. */
    private static void leave() {
        closing = 0;
        trace("the last check");
        LogUtils.getLogger().info("AF5 world leaving, {}", tacz());
        next(Stage.QUIT);
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!leaving) {
            require(System.nanoTime() - limit < 0, "the client did not leave");
            LockSupport.parkNanos(1_000_000);
        }
    }

    /** After the last tick and before the last save. */
    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        if (stage != Stage.CLOSING) return;
        trace("the server stops");
        LogUtils.getLogger().info("AF5 world stopping opening={} unchecked={} foreign={} jumps={}, {}", opening, closing, foreign, jumps, tacz());
        require(guard.isAlive() && !guard.isRemoved() && guard.getMainHandItem() == held, "the guard or its gun is gone, " + state());
        once();
        before = snapshot();
        require(before.hand().getCount() == (opening == 1 ? needed : 0) && rounds(before.gun()) == (opening == 1 ? 2 : needed + 2),
                "saved too late, " + state());
        require(adapter.ready(guard) == (opening == OPENINGS), "wrong answer at the exit, " + state());
        // Only at the last exit, so that a finding in the first one does not hide the rest of the run.
        require(opening < OPENINGS || foreign == 0 && jumps == 0, foreign + " foreign draws, " + jumps + " jumps, " + state());
        log("exit");
        saved = opening;
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        if (stage == Stage.CLOSING) known = guns.size();
    }

    private static Before snapshot() {
        return new Before(guard.getUUID(), guard.position(), guard.getMainHandItem().copy(), guard.getOffhandItem().copy(),
                guard.getPersistentData().getCompound(GuardGoal.GUARD).copy());
    }

    /** The owner still has the full stack, checked in every tick. */
    private static void log(String what) {
        int gun = rounds(before.gun()), hand = before.hand().getCount();
        LogUtils.getLogger().info("AF5 world {} opening={} gun={} hand={} barrel={} owner={} total={} withdrawals={} initials={} draws={} "
                        + "reloads={} ready={} adapters={} corners={} reloadTicks={} readyTicks={}", what, opening, gun, hand, count(store),
                stack, gun + hand + count(store) + stack, receipts().size(), initials, draws, reloads, adapter.ready(guard),
                GuardWeapon.KNOWN.size(), corners.size(), reloading, ready);
    }

    private static void owner(ServerPlayer player) {
        require(running.isSingleplayer() && !running.isPublished() && running.isSingleplayerOwner(player.getGameProfile())
                && player.connection.getConnection().isMemoryConnection() && running.getPlayerList().getPlayerCount() == 1
                && !player.hasPermissions(1) && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && player.getUUID().equals(owner), "not the same owner of a closed survival world without cheats");
        require(count(player.getInventory()) == stack, "the owner has " + count(player.getInventory()) + " rounds");
    }

    /** Barrel, owner and guard together, nothing on the ground, still only this one guard with the very same stack. */
    private static void balance(ServerPlayer player) {
        require(guard.getMainHandItem() == held, "another stack in the hand, " + state());
        int total = count(barrel()) + count(player.getInventory()) + rounds(held) + guard.getOffhandItem().getCount();
        require(total == 3 * stack + 2, "rounds lost or doubled, " + total + ", " + state());
        var area = new AABB(BELL).inflate(24);
        require(guard.isAlive() && guard.getTarget() == null && level().getEntitiesOfClass(Responder.class, area).equals(List.of(guard))
                && level().getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "guard, target or items, " + state());
    }

    /** After the collection: one debit, one receipt that guard and depot agree on, and no block or hold. */
    private static void once() {
        alone();
        require(goal().duty().saved().equals(new Saved(null, receipt.getFirst().request(), false)),
                "another request, " + goal().duty().saved());
    }

    /** Without the short block that GuardHold sets while the surroundings are loading. */
    private static List<GuardDepot.Entry> receipts() {
        return GuardGoal.ledger(barrel()).save().stream().filter(GuardDepot.Entry::collected).toList();
    }

    private static boolean blocked() {
        return GuardGoal.ledger(barrel()).save().stream().anyMatch(entry -> entry.until() == Long.MAX_VALUE);
    }

    /** GuardTrial has to restore the assignment itself. This check attaches it only once, in the first opening. */
    private static GuardGoal goal() {
        var goals = guard.goalSelector.getAvailableGoals().stream().filter(goal -> goal.getGoal() instanceof GuardGoal).toList();
        require(goals.size() == 1, goals.size() + " assignments");
        return (GuardGoal) goals.getFirst().getGoal();
    }

    private static ServerLevel level() {
        return running.overworld();
    }

    private static BarrelBlockEntity barrel() {
        if (level().getBlockEntity(DEPOT) instanceof BarrelBlockEntity barrel) return barrel;
        throw new IllegalStateException("AF5 world: no barrel");
    }

    private static int count(Container container) {
        int count = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            var item = container.getItem(slot);
            if (adapter.ammo(item).equals(caliber)) count += item.getCount();
        }
        return count;
    }

    /** Magazine and chamber. */
    private static int rounds(ItemStack item) {
        return item.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(item) + (type.hasBulletInBarrel(item) ? 1 : 0) : -1;
    }

    private static String state() {
        return "opening " + opening + (guard == null ? ", no guard yet" : ", gun " + rounds(guard.getMainHandItem()) + ", hand "
                + guard.getOffhandItem().getCount() + ", drawing " + operator().getSynDrawCoolDown() + " seen " + drawing + ", state "
                + operator().getSynReloadState().getStateType() + ", age " + guard.tickCount + ", guard at "
                + guard.blockPosition().toShortString() + " removed " + guard.getRemovalReason()) + ", steps " + steps + ", calls "
                + initials + "/" + draws + " before " + oldDraws + ", reloads " + reloads + " before " + oldReloads + ", reloading "
                + reloading + ", calm " + calm + ", corners " + corners;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 world at " + stage + ": " + reason);
    }
}
