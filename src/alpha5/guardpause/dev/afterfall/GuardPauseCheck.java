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
import com.tacz.guns.util.time.GunTime;
import dev.afterfall.GuardDuty.Step;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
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
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * The pause menu in single-player, once in the middle of a guard's reload and once while it patrols with a ready gun. The server
 * then stands still for longer than a whole reload takes. TaCZ counts with a clock of its own, and whether that one stands still
 * as well is not known. It is logged and not required.
 *
 * <p>Required either way: nothing moves during the pause, TaCZ's clock does not start over, the reload that was running ends once
 * without another draw, no round is lost or doubled, and the gun is ready when TaCZ is and stays so. One guard, with its rounds in
 * the hand, so there is no errand, and a barrel that has to stay untouched. The adapter is KeptReloadWeapon over ClockedGuns.
 *
 * <p>Only for a hosted runner, in its own new world. The menu is opened and closed by Minecraft's own methods, without keys or
 * mouse. No network, and nobody shoots.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardPauseCheck {
    private static final String WORLD = "guard-pause-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guard_pause", Comparator.comparingLong(ChunkPos::toLong));
    private static final ChunkPos HOME = new ChunkPos(400, 400);
    /** The barrel is outside the patrol, in the same chunk. */
    private static final BlockPos BELL = HOME.getBlockAt(8, -60, 5), DEPOT = HOME.getBlockAt(1, -60, 5);
    private static final int WIDE = 3, LEFT = 2, SPARE = 29, FULL = LEFT + SPARE;
    /** Ticks inside the reload before the pause, calm ticks until ready, ticks to stay ready, limits for a stage and the client. */
    private static final int DEEP = 10, SETTLED = 3, HOLD = 60, PATIENCE = 2000, CLIENT = 20 * 60 * 6;
    /** In ms: TaCZ's draw time for this gun, and one pause. A whole reload took 45 ticks in earlier runs. */
    private static final long DRAW = 425, PAUSE = 8000;

    private enum Stage { TITLE, GENERATING, LOADING, RELOADING, PAUSE, RESUMED, WALKING, QUIT, CLOSING, CLOSED }

    /** What must be the same on both sides of a pause, and three clocks. */
    private record Before(int age, long time, Vec3 position, Step step, int gun, int hand, int calls, int reloads, long epoch, long now,
                          long nano) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int known = -1;
    private static volatile boolean leaving, shot, saved, paused, resumed;

    // Client thread
    private static int clientTicks;
    private static long since;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static PreparedGuns guns;
    private static KeptReloadWeapon adapter;
    private static int initials, draws, reloads, waited, reloading, calm, pauses;
    private static MinecraftServer running;
    private static Responder guard;
    private static ItemStack held;
    private static List<ItemStack> stock;
    private static Before before;
    /** TaCZ's values at the draw, and its latest time. */
    private static long drawnAt, epoch, tick;
    private static boolean drawn;

    private GuardPauseCheck() {}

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
            drawnAt = IGunOperator.fromLivingEntity(guard).getDataHolder().drawTimestamp;
            epoch = GunTime.epoch();
            tick = GunTime.nowMillis();
            drawn = true;
        }
    }

    @SubscribeEvent
    public static void starting(ServerAboutToStartEvent event) {
        require(adapter == null && GuardWeapon.KNOWN.isEmpty(), "another adapter is connected");
        guns = new PreparedGuns(new ClockedGuns(new Counted()));
        adapter = new KeptReloadWeapon(guns);
        adapter.listen();
        GuardWeapon.KNOWN.add(adapter);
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
            case PAUSE -> pause(mc);
            case QUIT -> quit(mc);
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

    /** Opens the ordinary pause menu, waits until the server stands still, and closes the menu after the pause. */
    private static void pause(Minecraft mc) {
        if (resumed) return;
        if (!mc.isPaused()) {
            if (mc.screen == null) mc.pauseGame(false);
            return;
        }
        // The server thread waits for this, so that its next tick is already the paused one.
        paused = true;
        var server = mc.getSingleplayerServer();
        if (since == 0) {
            if (server != null && server.isPaused()) since = System.nanoTime();
            return;
        }
        if (System.nanoTime() - since < TimeUnit.MILLISECONDS.toNanos(PAUSE)) return;
        require(mc.screen instanceof PauseScreen, "another screen during the pause, " + mc.screen);
        since = 0;
        resumed = true;
        mc.setScreen(null);
    }

    /** The same calls as the pause menu, as in GuardClockCheck. */
    private static void quit(Minecraft mc) {
        stage = Stage.CLOSING;
        mc.level.disconnect();
        leaving = true;
        mc.disconnect(new TitleScreen());
        require(saved, "the server ended without a checked save");
        require(known == 0, known + " preparations outlived their world");
        require(!shot, "somebody shot");
        stage = Stage.CLOSED;
        LogUtils.getLogger().info("AF5 pause PASS one draw and one reload through two pauses, no round moved, lost or doubled, no shot");
        mc.stop();
    }

    // Server

    /** The first tick after a pause, before anything in the world has moved. A paused server has no ticks. */
    @SubscribeEvent
    public static void resuming(ServerTickEvent.Pre event) {
        if (stage != Stage.PAUSE) return;
        long real = (System.nanoTime() - before.nano()) / 1_000_000, now = GunTime.nowMillis();
        LogUtils.getLogger().info("AF5 pause over n={} step={} gun={} hand={} real={}ms clock={}ms epoch={}->{} state={} drawing={} ready={}",
                pauses, step(), rounds(guard.getMainHandItem()), guard.getOffhandItem().getCount(), real, now - before.now(),
                before.epoch(), GunTime.epoch(), operator().getSynReloadState().getStateType(), operator().getSynDrawCoolDown(),
                adapter.ready(guard));
        require(resumed && real >= PAUSE, "the server was not paused, " + state());
        var after = snapshot();
        require(after.age() == before.age() && after.time() == before.time() && after.position().equals(before.position())
                && after.step() == before.step() && after.gun() == before.gun() && after.hand() == before.hand()
                && after.calls() == before.calls() && after.reloads() == before.reloads(), "something moved during the pause, " + before + ", " + state());
        conserved();
        // Then the preparation has ended and a full gun stays unprepared. Safe, but the guard could never shoot again.
        require(!restarted(), "TaCZ's clock started over because of a pause, " + state());
        next(pauses == 1 ? Stage.RESUMED : Stage.WALKING);
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        var now = stage;
        if (server.isDedicatedServer() || now.compareTo(Stage.GENERATING) < 0 || now.compareTo(Stage.WALKING) > 0
                || server.getPlayerList().getPlayers().isEmpty()) return;
        require(GuardWeapon.KNOWN.size() == 1 && GuardWeapon.KNOWN.getFirst() == adapter, "not only this adapter is connected");
        require(server.isSingleplayer() && !server.isPublished(), "not a closed single-player world");
        if (now == Stage.GENERATING) {
            if (server.getPlayerList().getPlayers().getFirst().tickCount < 100) return;
            hold(server);
            next(Stage.LOADING);
            return;
        }
        require(++waited < PATIENCE, "stuck, " + state());
        switch (now) {
            case LOADING -> load();
            case RELOADING -> {
                if (!observe()) return;
                unfinished();
                if (reloading < DEEP) return;
                calls();
                pause();
            }
            case RESUMED -> {
                boolean busy = observe();
                calls();
                if (busy || !guard.getOffhandItem().isEmpty()) {
                    calm = 0;
                    // TaCZ takes all rounds at once and goes on reloading for a moment. conserved() has checked the sum.
                    if (!guard.getOffhandItem().isEmpty()) unfinished();
                    return;
                }
                if (++calm < SETTLED) return;
                loaded();
                // On the way to a corner of its patrol.
                if (calm < HOLD || step() != Step.PATROL || guard.getNavigation().isDone()) return;
                log("loaded");
                pause();
            }
            case WALKING -> {
                require(!observe(), "reloading with a full gun, " + state());
                calls();
                loaded();
                if (waited < HOLD || guard.position().distanceTo(before.position()) < 1) return;
                require(step() == Step.PATROL, "not on patrol, " + state());
                log("walked on");
                leave();
            }
            default -> { }
        }
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 pause stage={} after={}", to, waited);
        waited = 0;
        stage = to;
    }

    private static void hold(MinecraftServer server) {
        running = server;
        require(level().getChunkSource().getChunkNow(HOME.x, HOME.z) == null, "something else loaded the chunk");
        level().getChunkSource().addRegionTicket(TICKET, HOME, WIDE, HOME);
    }

    private static void load() {
        if (!level().areEntitiesLoaded(HOME.toLong()) || !level().isPositionEntityTicking(BELL)) return;
        level().setBlockAndUpdate(BELL, Blocks.BELL.defaultBlockState());
        level().setBlockAndUpdate(DEPOT, Blocks.BARREL.defaultBlockState());
        var barrel = barrel();
        var round = AmmoItemBuilder.create().setId(TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId())
                .setCount(1).build().copy();
        for (int slot = 0; slot < 2; slot++) barrel.setItem(slot, round.copyWithCount(round.getMaxStackSize()));
        stock = contents();

        guard = Responder.Role.SOLDIER.type.get().create(level());
        guard.moveTo(BELL.south(2).getBottomCenter());
        guard.station(BELL);
        guard.setItemSlot(EquipmentSlot.MAINHAND,
                GunItemBuilder.create().setId(GUN).setAmmoCount(LEFT - 1).setAmmoInBarrel(true).build());
        guard.setItemSlot(EquipmentSlot.OFFHAND, round.copyWithCount(SPARE));
        require(level().addFreshEntity(guard), "no guard");
        GuardGoal.assign(guard, barrel);
        held = guard.getMainHandItem();
        conserved();
        unfinished();
        log("guard");
        next(Stage.RELOADING);
    }

    /** Holds this tick until the client is paused, so that no further one runs before the pause. */
    private static void pause() {
        pauses++;
        before = snapshot();
        paused = resumed = false;
        next(Stage.PAUSE);
        await(() -> paused, "the client did not pause");
    }

    private static void leave() {
        next(Stage.QUIT);
        await(() -> leaving, "the client did not leave");
    }

    private static void await(BooleanSupplier done, String reason) {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!done.getAsBoolean()) {
            require(System.nanoTime() - limit < 0, reason);
            LockSupport.parkNanos(1_000_000);
        }
    }

    private static Before snapshot() {
        return new Before(guard.tickCount, level().getGameTime(), guard.position(), step(), rounds(guard.getMainHandItem()),
                guard.getOffhandItem().getCount(), draws, reloads, GunTime.epoch(), GunTime.nowMillis(), System.nanoTime());
    }

    /** One tick of the open world. True while TaCZ is reloading. */
    private static boolean observe() {
        conserved();
        require(initials == draws && draws <= 1 && reloads <= 1, "drawn or reloaded again, " + state());
        if (drawn) {
            require(!restarted(), "TaCZ's clock started over in the open world, " + state());
            tick = GunTime.nowMillis();
            require(operator().getDataHolder().drawTimestamp == drawnAt, "somebody else drew, " + state());
        }
        boolean yes = adapter.ready(guard);
        // Some ms less, in case TaCZ rounds the end of the draw.
        require(!yes || plain() && drawn && GunTime.nowMillis() - drawnAt >= DRAW - 25, "ready while TaCZ is not, " + state());
        // A few ticks, so that TaCZ has set its own state after loading.
        boolean busy = guard.tickCount > 5 && operator().getSynReloadState().getStateType().isReloading();
        if (busy) reloading++;
        return busy;
    }

    /** TaCZ's clock has started over since the last checked tick after the draw. */
    private static boolean restarted() {
        return GunTime.epoch() != epoch || GunTime.nowMillis() < tick;
    }

    /** What TaCZ publishes about this gun. */
    private static boolean plain() {
        return !operator().getSynReloadState().getStateType().isReloading() && operator().getSynDrawCoolDown() == 0;
    }

    private static void loaded() {
        require(rounds(held) == FULL && guard.getOffhandItem().isEmpty(), "the reload did not fill the gun, " + state());
        require(guns.preparedFor(guard, held) && adapter.ready(guard) && plain(), "not ready with a loaded gun, " + state());
    }

    private static void unfinished() {
        require(rounds(held) == LEFT && guard.getOffhandItem().getCount() == SPARE, "rounds moved before the reload was over, " + state());
    }

    private static void calls() {
        require(initials == 1 && draws == 1 && reloads == 1, "not drawn and reloaded once, " + state());
    }

    /** The same guard and gun, no round more or less, nothing taken from the barrel. */
    private static void conserved() {
        require(!shot, "somebody shot, " + state());
        require(guard.isAlive() && !guard.isRemoved() && guard.getMainHandItem() == held && guard.assignedTo(BELL)
                && guard.getTarget() == null, "another guard or gun, " + state());
        var hand = guard.getOffhandItem();
        require(rounds(held) + hand.getCount() == FULL && (hand.isEmpty() || ItemStack.isSameItemSameComponents(hand, stock.getFirst())),
                "rounds lost or doubled, " + state());
        var now = contents();
        for (int slot = 0; slot < now.size(); slot++)
            require(ItemStack.matches(now.get(slot), stock.get(slot)), "stock changed in slot " + slot + ", " + state());
        require(step() != Step.WALK && GuardGoal.ledger(barrel()).save().stream().noneMatch(GuardDepot.Entry::collected),
                "an errand or a withdrawal, " + state());
        require(level().getEntitiesOfClass(ItemEntity.class, new AABB(BELL).inflate(24)).isEmpty(), "items on the ground, " + state());
    }

    /** After the last tick and before the last save. The reset at closing belongs to GuardEpochCheck and GuardInflightCheck. */
    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        if (stage != Stage.CLOSING) return;
        conserved();
        calls();
        require(rounds(held) == FULL, "the full gun changed while closing, " + state());
        LogUtils.getLogger().info("AF5 pause STRICT readyAtExit={}, only measured, GuardClockCheck decides",
                plain() && GunTime.nowMillis() >= drawnAt + DRAW);
        log("exit");
        saved = true;
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        if (stage == Stage.CLOSING) known = guns.size();
    }

    private static void log(String what) {
        int stored = contents().stream().mapToInt(ItemStack::getCount).sum();
        LogUtils.getLogger().info("AF5 pause {} gun={} hand={} barrel={} draws={} reloads={} pauses={} ready={} step={} reloadTicks={}", what,
                rounds(held), guard.getOffhandItem().getCount(), stored, draws, reloads, pauses, adapter.ready(guard), step(), reloading);
    }

    private static Step step() {
        for (var goal : guard.goalSelector.getAvailableGoals())
            if (goal.getGoal() instanceof GuardGoal found) return found.duty().step();
        throw new IllegalStateException("AF5 pause: no assignment");
    }

    private static IGunOperator operator() {
        return IGunOperator.fromLivingEntity(guard);
    }

    private static ServerLevel level() {
        return running.overworld();
    }

    private static BarrelBlockEntity barrel() {
        if (level().getBlockEntity(DEPOT) instanceof BarrelBlockEntity barrel) return barrel;
        throw new IllegalStateException("AF5 pause: no barrel");
    }

    private static List<ItemStack> contents() {
        var barrel = barrel();
        var items = new ArrayList<ItemStack>();
        for (int slot = 0; slot < barrel.getContainerSize(); slot++) items.add(barrel.getItem(slot).copy());
        return items;
    }

    /** Magazine and chamber. */
    private static int rounds(ItemStack item) {
        return item.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(item) + (type.hasBulletInBarrel(item) ? 1 : 0) : -1;
    }

    private static String state() {
        return "pause " + pauses + ", waited " + waited + ", TaCZ now " + GunTime.nowMillis() + " epoch " + GunTime.epoch()
                + ", at the draw " + drawnAt + " epoch " + epoch + (guard == null ? ", no guard yet" : ", gun "
                + rounds(guard.getMainHandItem()) + ", hand " + guard.getOffhandItem().getCount() + ", drawing "
                + operator().getSynDrawCoolDown() + ", state " + operator().getSynReloadState().getStateType() + ", age "
                + guard.tickCount + ", guard at " + guard.blockPosition().toShortString() + " removed " + guard.getRemovalReason())
                + ", calls " + initials + "/" + draws + ", reloads " + reloads + ", reloading " + reloading + ", calm " + calm;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 pause at " + stage + ": " + reason);
    }
}
