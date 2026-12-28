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
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * TaCZ's clock starts over at the client's logout, here in the middle of a guard's reload. GuardEpochCheck had a full gun, so nobody
 * asked for anything after the reset. This guard goes on asking for its reload in every tick while the world closes.
 *
 * <p>It starts with two rounds in the gun and the other 29 in its hand, so there is no errand. After the reset {@link ClockedGuns}
 * has ended the preparation, but the owner must not draw again, start another reload or move a round. The unfinished reload is
 * saved as it is. After the restart the new guard object draws and reloads exactly once.
 *
 * <p>The strict demand to be ready at an exit belongs to GuardClockCheck, where it failed. It is only measured here. Only for a
 * hosted runner, in its own new world, without keys, mouse or network. Nobody shoots.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardInflightCheck {
    private static final String WORLD = "guard-inflight-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guard_inflight", Comparator.comparingLong(ChunkPos::toLong));
    private static final ChunkPos HOME = new ChunkPos(400, 400);
    /** The barrel is outside the patrol, in the same chunk. */
    private static final BlockPos BELL = HOME.getBlockAt(8, -60, 5), DEPOT = HOME.getBlockAt(1, -60, 5);
    private static final int WIDE = 3, OPENINGS = 2, LEFT = 2, SPARE = 29, FULL = LEFT + SPARE;
    /** Ticks inside the reload before the world closes, calm ticks until ready, ticks to stay ready, limits for a stage and the client. */
    private static final int DEEP = 10, SETTLED = 3, HOLD = 60, PATIENCE = 2000, CLIENT = 20 * 60 * 6;
    /** TaCZ's draw time for this gun in ms. */
    private static final long DRAW = 425;

    private enum Stage { TITLE, GENERATING, LOADING, RELOADING, RESUMED, QUIT, CLOSING, REOPEN, CLOSED }

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, saved, known = -1, strict, jumps;
    private static volatile boolean leaving, shot, shown;

    // Client thread
    private static int clientTicks;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static PreparedGuns guns;
    private static KeptReloadWeapon adapter;
    private static int initials, draws, reloads, waited, reloading, calm;
    /** While closing: places after the reset, and guard ticks after it in which the guard asked for its running reload. */
    private static int after, asking;
    private static MinecraftServer running;
    private static Responder guard;
    private static ItemStack held;
    private static UUID id;
    private static List<ItemStack> stock;
    /** TaCZ's values at the last draw, and its latest time in the open world. */
    private static long drawnAt, epoch, tick;
    private static boolean drawn, jumped;

    private GuardInflightCheck() {}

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
        if (adapter != null) return;
        require(GuardWeapon.KNOWN.isEmpty(), "another adapter is connected");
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

    // Every place after the reset, also after the last checked tick

    @SubscribeEvent
    public static void beforeServer(ServerTickEvent.Pre event) { watch("before a server tick", false); }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void beforeGuard(EntityTickEvent.Pre event) {
        if (guard != null && event.getEntity() == guard) watch("before the guard's tick", false);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void afterGuard(EntityTickEvent.Post event) {
        if (guard != null && event.getEntity() == guard) watch("after the guard's tick", true);
    }

    private static void watch(String place, boolean ticked) {
        if (!drawn || !restarted()) return;
        boolean yes = adapter.ready(guard), prepared = guns.preparedFor(guard, held);
        long left = operator().getSynDrawCoolDown();
        LogUtils.getLogger().info("AF5 inflight after reset opening={} stage={} at='{}' epoch={}->{} now={}->{} drawnAt={} reloadAt={} state={} "
                        + "drawing={} step={} gun={} hand={} calls={}/{} reloads={} ready={} prepared={}", opening, stage, place, epoch,
                GunTime.epoch(), tick, GunTime.nowMillis(), drawnAt, operator().getDataHolder().reloadTimestamp,
                operator().getSynReloadState().getStateType(), left, step(), rounds(guard.getMainHandItem()),
                guard.getOffhandItem().getCount(), initials, draws, reloads, yes, prepared);
        require(stage == Stage.QUIT || stage == Stage.CLOSING, "TaCZ's clock started over in the open world, " + state());
        require(!yes && !prepared, "still ready or prepared after the reset, " + state());
        after++;
        conserved();
        calls(opening);
        if (opening == 1) {
            unfinished();
            if (ticked && step() == Step.RELOAD) asking++;
        }
        // The value that failed GuardClockCheck. It is TaCZ's own and stays as it is.
        if (left > 0 && !jumped) {
            jumped = true;
            jumps++;
        }
    }

    /** TaCZ's clock has started over since the last checked tick after the draw. */
    private static boolean restarted() {
        return GunTime.epoch() != epoch || GunTime.nowMillis() < tick;
    }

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
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 inflight: refused"); });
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

    /** The same calls as the pause menu, as in GuardClockCheck. */
    private static void quit(Minecraft mc) {
        stage = Stage.CLOSING;
        mc.level.disconnect();
        leaving = true;
        mc.disconnect(new TitleScreen());
        require(saved == opening, "the server ended without a checked save");
        require(known == 0, known + " preparations outlived their world");
        require(!shot, "somebody shot");
        LogUtils.getLogger().info("AF5 inflight closed opening={} known={}", opening, known);
        if (opening == OPENINGS) {
            stage = Stage.CLOSED;
            LogUtils.getLogger().info("AF5 inflight STRICT readyExitWithFullGun={} of 1 jumps={}, only measured, GuardClockCheck decides",
                    strict, jumps);
            require(shown, "INCONCLUSIVE, no guard tick asked for the running reload after the reset");
            LogUtils.getLogger().info("AF5 inflight PASS reload kept through the reset, nothing drawn or moved, one clean reload after the restart, no shot");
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
        watch("after a server tick", false);
        if (server.isDedicatedServer() || now.compareTo(Stage.GENERATING) < 0 || now.compareTo(Stage.RESUMED) > 0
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
        if (server != running) {
            require(now == Stage.LOADING && opening > 1, "another server");
            hold(server);
        }
        switch (now) {
            case LOADING -> load();
            case RELOADING -> {
                if (!observe()) return;
                unfinished();
                if (reloading < DEEP) return;
                calls(1);
                log("inflight");
                leave();
            }
            case RESUMED -> {
                boolean busy = observe();
                if (busy || !guard.getOffhandItem().isEmpty()) {
                    calm = 0;
                    // TaCZ takes all rounds at once and goes on reloading for a moment. conserved() has checked the sum.
                    if (!guard.getOffhandItem().isEmpty()) unfinished();
                    return;
                }
                calls(2);
                require(rounds(held) == FULL, "the reload did not fill the gun, " + state());
                if (++calm < SETTLED) return;
                require(adapter.ready(guard) && plain(), "not ready with a loaded gun, " + state());
                if (calm < HOLD) return;
                log("resumed");
                leave();
            }
            default -> { }
        }
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 inflight stage={} opening={} after={}", to, opening, waited);
        waited = 0;
        stage = to;
    }

    private static void hold(MinecraftServer server) {
        running = server;
        require(level().getChunkSource().getChunkNow(HOME.x, HOME.z) == null, "something else loaded the chunk");
        level().getChunkSource().addRegionTicket(TICKET, HOME, WIDE, HOME);
    }

    private static void load() {
        if (opening == 1) {
            if (!level().areEntitiesLoaded(HOME.toLong()) || !level().isPositionEntityTicking(BELL)) return;
            build();
        } else {
            // It appears at the end of a tick, so it has not done anything yet.
            if (!(level().getEntity(id) instanceof Responder back)) return;
            require(back != guard && back.getMainHandItem() != held, "still the old guard or gun");
            guard = back;
        }
        held = guard.getMainHandItem();
        reloading = calm = after = asking = 0;
        jumped = false;
        conserved();
        unfinished();
        calls(opening - 1);
        require(guns.size() == 0 && !guns.preparedFor(guard, held) && !adapter.ready(guard), "prepared before it did anything, " + state());
        log("guard");
        next(opening == 1 ? Stage.RELOADING : Stage.RESUMED);
    }

    private static void build() {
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
        id = guard.getUUID();
        GuardGoal.assign(guard, barrel);
    }

    /** One tick of the open world. True while TaCZ is reloading. */
    private static boolean observe() {
        conserved();
        require(initials == draws && draws <= opening && reloads <= opening, "drawn or reloaded too often, " + state());
        if (drawn) {
            require(!restarted(), "TaCZ's clock started over in the open world, " + state());
            tick = GunTime.nowMillis();
        }
        boolean yes = adapter.ready(guard);
        // Some ms less, in case TaCZ rounds the end of the draw.
        require(!yes || plain() && drawn && GunTime.nowMillis() - drawnAt >= DRAW - 25, "ready while TaCZ is not, " + state());
        // A few ticks, so that TaCZ has set its own state after loading.
        boolean busy = guard.tickCount > 5 && operator().getSynReloadState().getStateType().isReloading();
        if (busy) reloading++;
        return busy;
    }

    /** What TaCZ publishes about this gun, without the clock. */
    private static boolean plain() {
        return !operator().getSynReloadState().getStateType().isReloading() && operator().getSynDrawCoolDown() == 0;
    }

    private static void unfinished() {
        require(rounds(held) == LEFT && guard.getOffhandItem().getCount() == SPARE, "rounds moved before the reload was over, " + state());
    }

    private static void calls(int each) {
        require(initials == each && draws == each && reloads == each, "not drawn and reloaded once in each opening, " + state());
    }

    /** The same guard and gun, no round more or less, nothing taken from the barrel. In play, while closing and after the restart. */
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

    /** Waits for the client to leave, as in GuardClockCheck. */
    private static void leave() {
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
        watch("the server stops", false);
        conserved();
        calls(opening);
        boolean reset = restarted();
        if (opening == 1) {
            unfinished();
            shown = reset && asking > 0;
        } else {
            require(rounds(held) == FULL, "the full gun changed while closing, " + state());
            if (plain() && GunTime.nowMillis() >= drawnAt + DRAW) strict++;
        }
        log("exit");
        LogUtils.getLogger().info("AF5 inflight reset opening={} seen={} places={} asking={}", opening, reset, after, asking);
        saved = opening;
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        drawn = false;
        if (stage == Stage.CLOSING) known = guns.size();
    }

    private static void log(String what) {
        int stored = contents().stream().mapToInt(ItemStack::getCount).sum();
        LogUtils.getLogger().info("AF5 inflight {} opening={} gun={} hand={} barrel={} draws={} reloads={} ready={} state={}", what, opening,
                rounds(held), guard.getOffhandItem().getCount(), stored, draws, reloads, adapter.ready(guard),
                operator().getSynReloadState().getStateType());
    }

    private static Step step() {
        for (var goal : guard.goalSelector.getAvailableGoals())
            if (goal.getGoal() instanceof GuardGoal found) return found.duty().step();
        throw new IllegalStateException("AF5 inflight: no assignment");
    }

    private static IGunOperator operator() {
        return IGunOperator.fromLivingEntity(guard);
    }

    private static ServerLevel level() {
        return running.overworld();
    }

    private static BarrelBlockEntity barrel() {
        if (level().getBlockEntity(DEPOT) instanceof BarrelBlockEntity barrel) return barrel;
        throw new IllegalStateException("AF5 inflight: no barrel");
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
        return "opening " + opening + ", waited " + waited + ", TaCZ now " + GunTime.nowMillis() + " epoch " + GunTime.epoch()
                + ", at the draw " + drawnAt + " epoch " + epoch + (guard == null ? ", no guard yet" : ", gun "
                + rounds(guard.getMainHandItem()) + ", hand " + guard.getOffhandItem().getCount() + ", drawing "
                + operator().getSynDrawCoolDown() + ", state " + operator().getSynReloadState().getStateType() + ", age "
                + guard.tickCount + ", guard at " + guard.blockPosition().toShortString() + " removed " + guard.getRemovalReason())
                + ", calls " + initials + "/" + draws + ", reloads " + reloads + ", reloading " + reloading + ", calm " + calm
                + ", after the reset " + after + ", asking " + asking;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 inflight at " + stage + ": " + reason);
    }
}
