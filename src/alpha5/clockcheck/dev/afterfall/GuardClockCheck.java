package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunReloadEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.util.time.GunTime;
import java.lang.reflect.Modifier;
import java.util.Comparator;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * A control for run 52354639266, in which TaCZ's own clock seemed to start over while a single-player world was closing. One guard
 * with a full gun, prepared once in each opening of the world. No depot, errand, unload or reload, GuardKeptWorldCheck has those.
 *
 * <p>It separates three things. In the open world TaCZ's clock must not start over and the gun must stay ready. After a restart the
 * gun must not count as ready before it is prepared again, and must be ready afterwards. While the world closes every reset is
 * logged with the events around it. The strict demand of that run, ready at every exit, still decides the result. It is only
 * asked last, so that a failure there does not hide the restart.
 *
 * <p>Only for a hosted runner, in its own new world, without keys or mouse and without a network. Nobody shoots.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardClockCheck {
    private static final String WORLD = "guard-clock-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guard_clock", Comparator.comparingLong(ChunkPos::toLong));
    private static final ChunkPos HOME = new ChunkPos(400, 400);
    private static final BlockPos BELL = HOME.getBlockAt(8, -60, 5);
    private static final int WIDE = 3, OPENINGS = 2, ROUNDS = 31;
    /** Ticks without a preparation, ticks the gun has to stay ready, limits for one stage and for the client. */
    private static final int UNPREPARED = 40, HOLD = 200, PATIENCE = 2000, CLIENT = 20 * 60 * 6;
    /** TaCZ's draw time for this gun in ms, as both jumps of run 52354639266 show, and the time in which it has to become ready. */
    private static final long DRAW = 425, SOON = 5000;

    private enum Stage { TITLE, GENERATING, LOADING, WAITING, DRAWING, READY, QUIT, CLOSING, REOPEN, CLOSED }

    /** TaCZ's clock at one place of one thread. */
    private record Mark(String place, long epoch, long now, long nano) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, saved, known = -1, exits, jumps;
    private static volatile boolean leaving, shot;

    /** Separate for each thread, so the other one cannot come between two marks. */
    private static final ThreadLocal<Mark> last = new ThreadLocal<>();

    // Client thread
    private static int clientTicks;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static PreparedGuns guns;
    private static KeptReloadWeapon adapter;
    private static int initials, draws, reloads, waited, foreign, closing, resets, early;
    private static MinecraftServer running;
    private static Responder guard;
    private static ItemStack held;
    private static UUID id;
    /** TaCZ's values after the only draw of this opening, and both ordinary clocks then. */
    private static long drawnAt, epoch, tick, wall, nano;
    private static boolean drawn, counting, free;
    private static String lastPlace = "nowhere";

    private GuardClockCheck() {}

    // Clock

    /** Reports when TaCZ's clock starts over, with the two places of this thread between which it happened. Only reads. */
    private static void mark(String place) {
        var old = last.get();
        var next = new Mark(place, GunTime.epoch(), GunTime.nowMillis(), System.nanoTime());
        last.set(next);
        if (old == null) {
            LogUtils.getLogger().info("AF5 clock first opening={} thread='{}' at='{}' epoch={} now={}",
                    opening, Thread.currentThread().getName(), place, next.epoch, next.now);
        } else if (next.epoch != old.epoch || next.now < old.now) {
            LogUtils.getLogger().info("AF5 clock reset opening={} stage={} thread='{}' between='{}' and='{}' epoch={}->{} now={}->{} passed={}ms",
                    opening, stage, Thread.currentThread().getName(), old.place, place, old.epoch, next.epoch, old.now, next.now,
                    (next.nano - old.nano) / 1_000_000);
        }
    }

    /** Before and after everybody else who listens to the same event. */
    private static <T extends Event> void around(Class<T> type, String name) {
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, false, type, event -> mark("before " + name));
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, type, event -> mark("after " + name));
    }

    private static void listen() {
        around(ClientTickEvent.Pre.class, "client tick start");
        around(ClientTickEvent.Post.class, "client tick end");
        around(ServerTickEvent.Pre.class, "server tick start");
        around(ServerTickEvent.Post.class, "server tick end");
        around(ClientPlayerNetworkEvent.LoggingIn.class, "client login");
        around(ClientPlayerNetworkEvent.LoggingOut.class, "client logout");
        around(PlayerEvent.PlayerLoggedInEvent.class, "server login");
        around(PlayerEvent.PlayerLoggedOutEvent.class, "server logout");
        around(LevelEvent.Load.class, "level load");
        around(LevelEvent.Unload.class, "level unload");
        around(ServerAboutToStartEvent.class, "server about to start");
        around(ServerStartedEvent.class, "server started");
        around(ServerStoppingEvent.class, "server stopping");
        around(ServerStoppedEvent.class, "server stopped");
    }

    /** As in GuardKeptWorldCheck: has somebody else drawn, or has the draw time come back without a draw? */
    private static void trace(String place) {
        if (!drawn) return;
        long at = operator().getDataHolder().drawTimestamp, left = operator().getSynDrawCoolDown(), now = GunTime.nowMillis();
        // After a reset TaCZ's published 0 is old until the guard ticks again.
        if (left == 0 && now < at) early++;
        if (at != drawnAt) {
            foreign++;
            LogUtils.getLogger().warn("AF5 clock foreign draw {} between '{}' and '{}', {} to {}, {}", foreign, lastPlace, place, drawnAt, at, tacz());
            drawnAt = at;
            free = counting = false;
        } else if (left > 0 && free) {
            jumps++;
            LogUtils.getLogger().warn("AF5 clock draw time came back {} without a draw between '{}' and '{}', {}", jumps, lastPlace, place, tacz());
            // The only explanation this check knows. TaCZ then counts from a draw that lies ahead of its clock.
            require(restarted() && now < at + DRAW && Math.abs(at + DRAW - now - left) < 1000,
                    "the draw time came back for another reason");
            free = false;
        }
        if (left > 0) counting = true;
        else if (counting) free = true;
        lastPlace = place;
    }

    /** TaCZ's clock has started over since the last checked tick after the draw. */
    private static boolean restarted() {
        return GunTime.epoch() != epoch || GunTime.nowMillis() < tick;
    }

    private static String tacz() {
        long now = System.currentTimeMillis();
        var data = operator().getDataHolder();
        var text = new StringBuilder(state()).append(", ticks since the last check ").append(closing)
                .append(", TaCZ now ").append(GunTime.nowMillis()).append(" epoch ").append(GunTime.epoch())
                .append(" at the draw ").append(epoch).append(", now ").append(now)
                .append(", clocks apart ").append(now - wall - (System.nanoTime() - nano) / 1_000_000)
                .append(" ms, same stack ").append(guard.getMainHandItem() == held).append(", prepared ").append(guns.preparedFor(guard, held))
                .append(", players ").append(running.getPlayerList().getPlayerCount()).append(", paused ").append(running.isPaused())
                .append(", gun data ").append(TimelessAPI.getCommonGunIndex(GUN).map(System::identityHashCode).orElse(0))
                .append(", holder ").append(System.identityHashCode(data));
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
            PreparedGuns.TACZ.draw(guard);
        }
    }

    @SubscribeEvent
    public static void starting(ServerAboutToStartEvent event) {
        if (adapter != null) return;
        require(GuardWeapon.KNOWN.isEmpty(), "another adapter is connected");
        guns = new PreparedGuns(new Counted());
        adapter = new KeptReloadWeapon(guns);
        adapter.listen();
        GuardWeapon.KNOWN.add(adapter);
    }

    @SubscribeEvent
    public static void beforeServer(ServerTickEvent.Pre event) { trace("before a server tick"); }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void beforeGuard(EntityTickEvent.Pre event) { if (guard != null && event.getEntity() == guard) trace("before the guard's tick"); }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void afterGuard(EntityTickEvent.Post event) { if (guard != null && event.getEntity() == guard) trace("after the guard's tick"); }

    @SubscribeEvent
    public static void reload(GunReloadEvent event) { if (guard != null && event.getEntity() == guard) reloads++; }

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
                if (!(mc.screen instanceof TitleScreen title)) return;
                listen();
                create(mc, title);
            }
            case QUIT -> quit(mc);
            case REOPEN -> {
                if (!(mc.screen instanceof TitleScreen) || mc.getSingleplayerServer() != null) return;
                leaving = false;
                known = -1;
                opening++;
                stage = Stage.LOADING;
                mark("reopening");
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 clock: refused"); });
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

    /** The same calls as the pause menu, as in GuardKeptWorldCheck. */
    private static void quit(Minecraft mc) {
        stage = Stage.CLOSING;
        mark("before the client disconnects");
        mc.level.disconnect();
        mark("after the client disconnected");
        leaving = true;
        mc.disconnect(new TitleScreen());
        mark("after the world closed");
        require(saved == opening, "the server ended without a checked save");
        require(known == 0, known + " preparations outlived their world");
        require(!shot, "somebody shot");
        LogUtils.getLogger().info("AF5 clock closed opening={} known={}", opening, known);
        if (opening == OPENINGS) {
            stage = Stage.CLOSED;
            LogUtils.getLogger().info("AF5 clock RESULT openings={} resetsWhileOpen=0 readyExits={} jumps={}", OPENINGS, exits, jumps);
            // The strict demand of GuardKeptWorldCheck, unchanged and for both exits.
            require(exits == OPENINGS && jumps == 0, "STRICT EXIT, ready at " + exits + " of " + OPENINGS + " exits, " + jumps + " jumps");
            LogUtils.getLogger().info("AF5 clock PASS ready in both openings and at both exits, no shot");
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
        var now = stage;
        trace("after a server tick");
        if (now == Stage.QUIT || now == Stage.CLOSING) closing++;
        if (server.isDedicatedServer() || now.compareTo(Stage.GENERATING) < 0 || now.compareTo(Stage.READY) > 0
                || server.getPlayerList().getPlayers().isEmpty()) return;
        require(!shot, "somebody shot, " + state());
        require(GuardWeapon.KNOWN.size() == 1 && GuardWeapon.KNOWN.getFirst() == adapter, "not only this adapter is connected");
        require(server.isSingleplayer() && !server.isPublished(), "not a closed single-player world");
        if (now == Stage.GENERATING) {
            if (server.getPlayerList().getPlayers().getFirst().tickCount < 100) return;
            hold(server);
            next(Stage.LOADING);
            return;
        }
        require(++waited < PATIENCE, "stuck, " + state());
        if (server != running) {
            require(now == Stage.LOADING && opening > 1, "another server");
            hold(server);
        }
        switch (now) {
            case LOADING -> load();
            case WAITING -> {
                same();
                require(draws == opening - 1 && guns.size() == 0 && !guns.preparedFor(guard, held) && !adapter.ready(guard),
                        "ready without a preparation, " + state());
                if (waited >= UNPREPARED) prepare();
            }
            case DRAWING -> {
                open();
                boolean yes = ask();
                // By time, because a server that is behind runs many ticks at once.
                long passed = (System.nanoTime() - nano) / 1_000_000;
                require(yes || passed < SOON, "not ready with a loaded gun, " + state());
                if (!yes) return;
                LogUtils.getLogger().info("AF5 clock ready opening={} gun={} draws={} after={} ticks, {} ms, drawn at {}",
                        opening, rounds(held), draws, waited, passed, drawnAt);
                next(Stage.READY);
            }
            case READY -> {
                open();
                require(ask(), "not ready any more in the open world, " + state());
                if (waited < HOLD) return;
                LogUtils.getLogger().info("AF5 clock held opening={} gun={} draws={} jumps={} foreign={} ready=true",
                        opening, rounds(held), draws, jumps - resets, foreign);
                leave();
            }
            default -> { }
        }
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 clock stage={} opening={} after={}", to, opening, waited);
        waited = 0;
        stage = to;
    }

    private static void hold(MinecraftServer server) {
        running = server;
        require(level().getChunkSource().getChunkNow(HOME.x, HOME.z) == null, "something else loaded the chunk");
        level().getChunkSource().addRegionTicket(TICKET, HOME, WIDE, HOME);
    }

    private static void load() {
        if (opening > 1) {
            if (!(level().getEntity(id) instanceof Responder back)) return;
            require(back != guard && back.getMainHandItem() != held, "still the old guard or gun");
            guard = back;
        } else {
            if (!level().areEntitiesLoaded(HOME.toLong()) || !level().isPositionEntityTicking(BELL)) return;
            level().setBlockAndUpdate(BELL, Blocks.BELL.defaultBlockState());
            guard = Responder.Role.SOLDIER.type.get().create(level());
            guard.moveTo(BELL.south(2).getBottomCenter());
            guard.station(BELL);
            guard.setItemSlot(EquipmentSlot.MAINHAND,
                    GunItemBuilder.create().setId(GUN).setAmmoCount(ROUNDS - 1).setAmmoInBarrel(true).build());
            require(level().addFreshEntity(guard), "no guard");
            id = guard.getUUID();
        }
        held = guard.getMainHandItem();
        same();
        LogUtils.getLogger().info("AF5 clock guard opening={} gun={} prepared={} ready={} known={}", opening, rounds(held),
                guns.preparedFor(guard, held), adapter.ready(guard), guns.size());
        next(Stage.WAITING);
    }

    /** Once in each opening. The check stands in for the owner of the adapter, because a full gun gives the guard no reason. */
    private static void prepare() {
        counting = free = false;
        require(adapter.prepare(guard), "not prepared, " + state());
        drawnAt = operator().getDataHolder().drawTimestamp;
        epoch = GunTime.epoch();
        tick = GunTime.nowMillis();
        wall = System.currentTimeMillis();
        nano = System.nanoTime();
        resets = jumps;
        drawn = true;
        next(Stage.DRAWING);
    }

    /** Required in every tick between the draw and the exit. A failure here would be a fault in play and not at closing. */
    private static void open() {
        same();
        require(!restarted(), "TaCZ's clock started over in the open world, " + tacz());
        tick = GunTime.nowMillis();
        require(foreign == 0 && jumps == resets, "the draw time came back in the open world, " + state());
    }

    /** The answer, which has to agree with TaCZ and must not change anything. */
    private static boolean ask() {
        var copy = held.copy();
        long left = operator().getSynDrawCoolDown();
        boolean yes = adapter.ready(guard);
        // On a slow runner the whole draw can pass between two ticks. Then TaCZ never publishes it.
        require(!yes || (counting || GunTime.nowMillis() - drawnAt >= DRAW) && left == 0 && !operator().getSynReloadState().getStateType().isReloading(),
                "ready while TaCZ is not, " + state());
        require(guns.preparedFor(guard, held) && guns.size() == 1 && !guns.preparedFor(guard, copy), "wrong preparation, " + state());
        require(adapter.ready(guard) == yes && operator().getSynDrawCoolDown() == left && ItemStack.matches(held, copy),
                "asking changed something, " + state());
        same();
        return yes;
    }

    /** The very same guard and stack with all rounds, and no more calls than one for each preparation. */
    private static void same() {
        require(guard.isAlive() && !guard.isRemoved() && guard.getMainHandItem() == held && rounds(held) == ROUNDS && guard.assignedTo(BELL)
                && guard.getTarget() == null, "another guard, gun or number of rounds, " + state());
        require(initials == draws && draws <= opening && reloads == 0, "drawn too often or reloaded, " + state());
    }

    /** Waits for the client to leave, as in GuardKeptWorldCheck. */
    private static void leave() {
        closing = early = 0;
        trace("the last check");
        LogUtils.getLogger().info("AF5 clock leaving, {}", tacz());
        next(Stage.QUIT);
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!leaving) {
            require(System.nanoTime() - limit < 0, "the client did not leave");
            LockSupport.parkNanos(1_000_000);
        }
        mark("the client has left");
    }

    /** After the last tick and before the last save. */
    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        if (stage != Stage.CLOSING) return;
        trace("the server stops");
        LogUtils.getLogger().info("AF5 clock stopping opening={} unchecked={} foreign={} jumps={}, {}", opening, closing, foreign, jumps, tacz());
        same();
        require(foreign == 0 && draws == opening, foreign + " foreign draws, " + state());
        // Also refuses a yes while TaCZ reports a draw.
        boolean yes = ask();
        // Without another guard tick the answer still describes the time before a reset. Such a yes does not count.
        if (yes && GunTime.nowMillis() >= drawnAt + DRAW) exits++;
        LogUtils.getLogger().info("AF5 clock exit opening={} gun={} draws={} ready={} reset={} oldAnswers={}",
                opening, rounds(held), draws, yes, restarted(), early);
        saved = opening;
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        drawn = false;
        if (stage == Stage.CLOSING) known = guns.size();
    }

    private static IGunOperator operator() {
        return IGunOperator.fromLivingEntity(guard);
    }

    private static ServerLevel level() {
        return running.overworld();
    }

    /** Magazine and chamber. */
    private static int rounds(ItemStack item) {
        return item.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(item) + (type.hasBulletInBarrel(item) ? 1 : 0) : -1;
    }

    private static String state() {
        return "opening " + opening + ", waited " + waited + (guard == null ? ", no guard yet" : ", gun " + rounds(guard.getMainHandItem())
                + ", drawing " + operator().getSynDrawCoolDown() + " seen " + counting + ", state "
                + operator().getSynReloadState().getStateType() + ", age " + guard.tickCount + ", guard at "
                + guard.blockPosition().toShortString() + " removed " + guard.getRemovalReason()) + ", calls " + initials + "/" + draws
                + ", reloads " + reloads + ", foreign " + foreign + ", jumps " + jumps;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 clock at " + stage + ": " + reason);
    }
}
