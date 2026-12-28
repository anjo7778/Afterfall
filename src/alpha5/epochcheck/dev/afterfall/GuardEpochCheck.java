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
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Tests {@link ClockedGuns}. In run 52363939754 TaCZ's clock started over when the client logged out, and until the guard's next tick
 * KeptReloadWeapon could still answer with the old state. With ClockedGuns the preparation has to end with the clock.
 *
 * <p>One guard with a full gun, assigned to a barrel it has no reason to visit, in two openings of one world. Ready has to be no
 * from the reset on, nothing may be drawn, shot or moved while the world closes, and after the restart one new preparation has to
 * work. In play every answer has to be the one that the adapter gives without the clock. A run in which the old answer never
 * showed proves nothing and fails as INCONCLUSIVE.
 *
 * <p>The strict demand to be ready at every exit belongs to GuardClockCheck, where it failed. It is only measured here, and a pass
 * of this check does not answer it. Only for a hosted runner, in its own new world, without keys, mouse or network.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardEpochCheck {
    private static final String WORLD = "guard-epoch-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guard_epoch", Comparator.comparingLong(ChunkPos::toLong));
    private static final ChunkPos HOME = new ChunkPos(400, 400);
    /** The barrel is outside the patrol, in the same chunk. */
    private static final BlockPos BELL = HOME.getBlockAt(8, -60, 5), DEPOT = HOME.getBlockAt(1, -60, 5);
    private static final int WIDE = 3, OPENINGS = 2, ROUNDS = 31;
    /** Ticks without a preparation, ticks the gun has to stay ready, limits for one stage and for the client. */
    private static final int UNPREPARED = 40, HOLD = 200, PATIENCE = 2000, CLIENT = 20 * 60 * 6;
    /** TaCZ's draw time for this gun in ms, and the time in which it has to become ready. */
    private static final long DRAW = 425, SOON = 5000;

    private enum Stage { TITLE, GENERATING, LOADING, WAITING, DRAWING, READY, QUIT, CLOSING, REOPEN, CLOSED }

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, saved, known = -1, shown, strict, jumps;
    private static volatile boolean leaving, shot;

    // Client thread
    private static int clientTicks;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static PreparedGuns guns;
    private static KeptReloadWeapon adapter;
    private static int initials, draws, reloads, waited, asked;
    /** While closing: places after the reset, and those at which the adapter without the clock would have said yes. */
    private static int after, stale;
    private static MinecraftServer running;
    private static Responder guard;
    private static ItemStack held;
    private static UUID id;
    private static List<ItemStack> stock;
    /** TaCZ's values after the only draw of this opening. */
    private static long drawnAt, epoch, tick, nano;
    private static boolean drawn, counting, jumped;

    private GuardEpochCheck() {}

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
        guns = new PreparedGuns(new ClockedGuns(new Counted()));
        adapter = new KeptReloadWeapon(guns);
        adapter.listen();
        GuardWeapon.KNOWN.add(adapter);
    }

    @SubscribeEvent
    public static void reload(GunReloadEvent event) { if (guard != null && event.getEntity() == guard) reloads++; }

    /** By anybody, on either side. */
    @SubscribeEvent public static void pulled(GunShootEvent event) { shot = true; }

    @SubscribeEvent public static void fired(GunFireEvent event) { shot = true; }

    // Every place at which somebody could ask, also after the last checked tick

    @SubscribeEvent
    public static void beforeServer(ServerTickEvent.Pre event) { watch("before a server tick"); }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void beforeGuard(EntityTickEvent.Pre event) { if (guard != null && event.getEntity() == guard) watch("before the guard's tick"); }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void afterGuard(EntityTickEvent.Post event) { if (guard != null && event.getEntity() == guard) watch("after the guard's tick"); }

    private static void watch(String place) {
        if (!drawn) return;
        require(operator().getDataHolder().drawTimestamp == drawnAt, "somebody else drew, " + state());
        long left = operator().getSynDrawCoolDown();
        if (left > 0) counting = true;
        // Read before the question. The client can reset the clock at any time, but then it was reset before the answer.
        if (!restarted()) return;
        boolean old = plain(), yes = adapter.ready(guard), prepared = guns.preparedFor(guard, held);
        boolean wrong = old && GunTime.nowMillis() < drawnAt + DRAW;
        if (after++ == 0 || wrong) {
            LogUtils.getLogger().info("AF5 epoch after reset opening={} stage={} at='{}' epoch={}->{} now={}->{} drawnAt={} published={} without={} ready={} prepared={}",
                    opening, stage, place, epoch, GunTime.epoch(), tick, GunTime.nowMillis(), drawnAt, left, old, yes, prepared);
        }
        require(!yes && !prepared, "still ready or prepared after the reset, " + place + ", " + state());
        if (wrong) stale++;
        // The value that failed GuardKeptWorldCheck and GuardClockCheck. It is TaCZ's own and stays as it is.
        if (left > 0 && !jumped) {
            jumped = true;
            jumps++;
        }
        same();
    }

    /** What KeptReloadWeapon answers for this prepared gun without the clock. */
    private static boolean plain() {
        return guard.tickCount > asked + 1 && !operator().getSynReloadState().getStateType().isReloading()
                && operator().getSynDrawCoolDown() == 0;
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
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 epoch: refused"); });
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
        LogUtils.getLogger().info("AF5 epoch closed opening={} known={}", opening, known);
        if (opening == OPENINGS) {
            stage = Stage.CLOSED;
            LogUtils.getLogger().info("AF5 epoch STRICT readyExits={} of {} jumps={}, only measured, GuardClockCheck decides",
                    strict, OPENINGS, jumps);
            require(shown == OPENINGS, "INCONCLUSIVE, the old answer showed in " + shown + " of " + OPENINGS + " openings");
            LogUtils.getLogger().info("AF5 epoch PASS never ready after a reset, ready again after the restart, no shot, stock unchanged");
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
        watch("after a server tick");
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
                boolean yes = play();
                // By time, because a server that is behind runs many ticks at once.
                long passed = (System.nanoTime() - nano) / 1_000_000;
                require(yes || passed < SOON, "not ready with a loaded gun, " + state());
                if (!yes) return;
                LogUtils.getLogger().info("AF5 epoch ready opening={} gun={} draws={} after={} ticks, {} ms, epoch {}, drawn at {}",
                        opening, rounds(held), draws, waited, passed, epoch, drawnAt);
                next(Stage.READY);
            }
            case READY -> {
                require(play(), "not ready any more in the open world, " + state());
                if (waited < HOLD) return;
                LogUtils.getLogger().info("AF5 epoch held opening={} gun={} draws={} ready=true", opening, rounds(held), draws);
                leave();
            }
            default -> { }
        }
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 epoch stage={} opening={} after={}", to, opening, waited);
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
            build();
        }
        held = guard.getMainHandItem();
        same();
        LogUtils.getLogger().info("AF5 epoch guard opening={} gun={} prepared={} ready={} known={}", opening, rounds(held),
                guns.preparedFor(guard, held), adapter.ready(guard), guns.size());
        next(Stage.WAITING);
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
                GunItemBuilder.create().setId(GUN).setAmmoCount(ROUNDS - 1).setAmmoInBarrel(true).build());
        require(level().addFreshEntity(guard), "no guard");
        id = guard.getUUID();
        GuardGoal.assign(guard, barrel);
    }

    /** Once in each opening. The check stands in for the owner of the adapter, because a full gun gives the guard no reason. */
    private static void prepare() {
        counting = jumped = false;
        after = stale = 0;
        require(adapter.prepare(guard) && guns.preparedFor(guard, held) && guns.size() == 1, "not prepared, " + state());
        require(draws == opening && initials == opening, "not drawn exactly once, " + state());
        asked = guard.tickCount;
        drawnAt = operator().getDataHolder().drawTimestamp;
        epoch = GunTime.epoch();
        tick = GunTime.nowMillis();
        nano = System.nanoTime();
        drawn = true;
        next(Stage.DRAWING);
    }

    /** One tick of the open world. No reset, still prepared, and the same answer as without the clock. */
    private static boolean play() {
        same();
        require(!restarted(), "TaCZ's clock started over in the open world, " + state());
        tick = GunTime.nowMillis();
        var copy = held.copy();
        long left = operator().getSynDrawCoolDown();
        boolean yes = adapter.ready(guard);
        require(guns.preparedFor(guard, held) && guns.size() == 1 && !guns.preparedFor(guard, copy), "wrong preparation, " + state());
        require(yes == plain(), "another answer than without the clock, " + yes + ", " + state());
        // On a slow runner the whole draw can pass between two ticks. Then TaCZ never publishes it.
        require(!yes || counting || GunTime.nowMillis() - drawnAt >= DRAW, "ready before TaCZ published the draw, " + state());
        require(adapter.ready(guard) == yes && operator().getSynDrawCoolDown() == left && ItemStack.matches(held, copy),
                "asking changed something, " + state());
        same();
        return yes;
    }

    /** Guard, gun, barrel and calls. The same demands in play, while closing and after the restart. */
    private static void same() {
        require(!shot, "somebody shot, " + state());
        require(guard.isAlive() && !guard.isRemoved() && guard.getMainHandItem() == held && rounds(held) == ROUNDS
                && guard.getOffhandItem().isEmpty() && guard.assignedTo(BELL) && guard.getTarget() == null,
                "another guard, gun or number of rounds, " + state());
        require(initials == draws && draws <= opening && reloads == 0, "drawn too often or reloaded, " + state());
        var now = contents();
        for (int slot = 0; slot < now.size(); slot++)
            require(ItemStack.matches(now.get(slot), stock.get(slot)), "stock changed in slot " + slot + ", " + state());
        require(GuardGoal.ledger(barrel()).save().stream().noneMatch(GuardDepot.Entry::collected), "a withdrawal, " + state());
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
        watch("the server stops");
        same();
        boolean reset = restarted(), tacz = plain() && GunTime.nowMillis() >= drawnAt + DRAW;
        require(draws == opening, "drawn while closing, " + state());
        if (tacz) strict++;
        if (reset && stale > 0) shown++;
        LogUtils.getLogger().info("AF5 epoch exit opening={} gun={} draws={} ready={} reset={} places={} oldAnswers={} taczReady={}",
                opening, rounds(held), draws, adapter.ready(guard), reset, after, stale, tacz);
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

    private static BarrelBlockEntity barrel() {
        if (level().getBlockEntity(DEPOT) instanceof BarrelBlockEntity barrel) return barrel;
        throw new IllegalStateException("AF5 epoch: no barrel");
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
                + operator().getSynDrawCoolDown() + " seen " + counting + ", state " + operator().getSynReloadState().getStateType()
                + ", age " + guard.tickCount + ", guard at " + guard.blockPosition().toShortString() + " removed "
                + guard.getRemovalReason()) + ", calls " + initials + "/" + draws + ", reloads " + reloads + ", after the reset "
                + after + ", old answers " + stale;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 epoch at " + stage + ": " + reason);
    }
}
