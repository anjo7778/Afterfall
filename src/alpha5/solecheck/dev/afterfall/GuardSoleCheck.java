package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunReloadEvent;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import dev.afterfall.GuardDuty.Saved;
import dev.afterfall.GuardDuty.Step;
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
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Connects {@link PreparedGuardWeapon} instead of the ordinary adapter and lets one guard run its errand in a single-player
 * world. Its reload is interrupted twice, by an unload with the world staying open and by leaving the world. Each of the three
 * guard objects has to be prepared exactly once, by {@link PreparedGuns} alone, and TaCZ has to finish the last reload.
 *
 * <p>In every tick a reader asks for the answer, as a fire hook would later. It only asks. Nobody shoots or has a target.
 *
 * <p>Only for a hosted runner, in its own new world, without keys or mouse and without a network. Guard and barrel are far
 * from the owner, so only this check's tickets load them.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardSoleCheck {
    private static final String WORLD = "guard-sole-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guard_sole", Comparator.comparingLong(ChunkPos::toLong));
    /** Neighbors. The guard comes from its own chunk and reaches the barrel without leaving it. */
    private static final ChunkPos STORE = new ChunkPos(399, 400), HOME = new ChunkPos(400, 400);
    private static final BlockPos DEPOT = STORE.getBlockAt(15, -60, 5), BELL = HOME.getBlockAt(8, -60, 5);
    /** Distance of a ticket on the barrel's chunk. The near one loads that chunk only, the wide one all that GuardHold asks for. */
    private static final int NEAR = 0, WIDE = 3;
    private static final int OPENINGS = 2;
    /** Ticks inside a reload before it is interrupted, ticks without the guard, ticks for one stage, client ticks for all. */
    private static final int DEEP = 10, ALONE = 100, PATIENCE = 2000, CLIENT = 20 * 60 * 9;
    private static final int QUESTIONS = 20;

    private enum Stage { TITLE, GENERATING, LOADING, FIRST, UNLOADING, AWAY, RETURNING, SECOND, THIRD, QUIT, CLOSING, REOPEN, CLOSED }

    private record Before(UUID id, Vec3 position, ItemStack gun, ItemStack hand, CompoundTag duty) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, saved, known = -1;
    private static volatile boolean leaving;

    // Client thread
    private static int clientTicks;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static PreparedGuardWeapon adapter;
    /** All calls and reloads so far, and the numbers when the present guard object appeared. */
    private static int initials, draws, reloads, oldDraws, oldReloads;
    private static MinecraftServer running;
    private static int waited, stack, needed, reloading;
    private static boolean busy;
    private static UUID owner;
    private static Responder guard;
    private static BarrelBlockEntity store;
    private static String caliber;
    private static List<GuardDepot.Entry> receipt;
    private static Before before;
    private static final Set<Step> steps = EnumSet.noneOf(Step.class);
    private static final Set<Integer> corners = new HashSet<>();

    private GuardSoleCheck() {}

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

    /** Once for the whole game, like TaczGuard, which this build leaves out. */
    @SubscribeEvent
    public static void starting(ServerAboutToStartEvent event) {
        if (adapter != null) return;
        require(GuardWeapon.KNOWN.isEmpty(), "another adapter is connected");
        var guns = new PreparedGuns(new Counted());
        guns.listen();
        adapter = new PreparedGuardWeapon(guns);
        GuardWeapon.KNOWN.add(adapter);
    }

    @SubscribeEvent
    public static void reload(GunReloadEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER && guard != null && event.getEntity() == guard) reloads++;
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
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 sole: refused"); });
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
        // The contract belongs to the game, not to the world. It must not take a guard of a closed world along.
        require(known == 0, known + " preparations outlived their world");
        LogUtils.getLogger().info("AF5 sole closed opening={} known={}", opening, known);
        if (opening == OPENINGS) {
            stage = Stage.CLOSED;
            LogUtils.getLogger().info("AF5 sole PASS one owner prepared three guard objects once each");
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
        if (server.isDedicatedServer() || now.compareTo(Stage.GENERATING) < 0 || now.compareTo(Stage.THIRD) > 0
                || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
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
        LogUtils.getLogger().info("AF5 sole stage={} opening={} after={}", to, opening, waited);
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
        require(level().addFreshEntity(guard) && guard.onDuty(), "no guard on duty");
        require(GuardWeapon.KNOWN.equals(List.of(adapter)), "another adapter is connected");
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
            require(draws == 0, "prepared without a reload, " + state());
            if (guard.getOffhandItem().isEmpty()) return false;
            receipt = receipts();
            require(receipt.size() == 1 && receipt.getFirst().guard().equals(guard.getUUID())
                    && receipt.getFirst().count() == needed && guard.getOffhandItem().getCount() == needed,
                    "wrong collection, " + receipt + ", " + state());
        }
        once();
        require(guard.getOffhandItem().getCount() == needed && rounds(guard.getMainHandItem()) == 2,
                "TaCZ filled the gun before the interruption, " + state());
        if (reloading < DEEP) return false;
        require(draws == oldDraws + 1 && reloads == oldReloads + 1, "not prepared or reloaded once, " + state());
        return true;
    }

    /** What came back, before the guard could act. */
    private static void returned(Responder back) {
        require(back != guard && back.getMainHandItem() != guard.getMainHandItem(), "still the old guard or gun");
        require(forgotten(), "the old guard is still prepared");
        guard = back;
        require(forgotten(), "prepared before it did anything");
        require(guard.role == Responder.Role.SOLDIER && guard.assignedTo(BELL) && guard.getRestrictCenter().equals(BELL),
                "guard lost its post, " + state());
        require(guard.position().distanceTo(before.position()) < 1.5, "guard is not where it was, " + before.position() + ", " + state());
        require(ItemStack.matches(guard.getOffhandItem(), before.hand()) && ItemStack.matches(guard.getMainHandItem(), before.gun()),
                "guard has other rounds or another gun, " + state());
        require(guard.getPersistentData().getCompound(GuardGoal.GUARD).equals(before.duty()), "another assignment");
        LogUtils.getLogger().info("AF5 sole back opening={} prepared=false known={}", opening, adapter.guns.size());
        steps.clear();
        corners.clear();
        reloading = 0;
        busy = false;
        oldDraws = draws;
        oldReloads = reloads;
    }

    /** The complete native reload, then an ordinary patrol with a gun that stays prepared. */
    private static void finish(ServerPlayer player) {
        observe(player);
        once();
        if (!guard.getOffhandItem().isEmpty() || busy) return;
        for (int corner = 0; corner < 4; corner++)
            if (BELL.offset(corner < 2 ? 3 : -3, 0, corner % 2 == 0 ? 3 : -3).closerToCenterThan(guard.position(), 2)) corners.add(corner);
        if (corners.size() < 4) return;
        require(rounds(guard.getMainHandItem()) == needed + 2 && draws == oldDraws + 1 && reloads == oldReloads + 1
                && guard.onDuty() && goal().duty().step() == Step.PATROL, "not one complete reload and a patrol, " + state());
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

    /** What a fire hook would do before every shot, and nothing more. The answer has to be right and must not change anything. */
    private static void ask() {
        require(drawnByReader().isEmpty(), "the ordinary adapter has drawn a gun");
        require(initials == draws && draws - oldDraws <= 1, "prepared more than once, " + state());
        boolean expected = draws > oldDraws;
        var gun = guard.getMainHandItem();
        var copy = gun.copy();
        var hand = guard.getOffhandItem().copy();
        var phase = operator().getSynReloadState().getStateType();
        int calls = draws, begun = reloads;
        for (int i = 0; i < QUESTIONS; i++) {
            require(adapter.guns.preparedFor(guard, gun) == expected, "answered " + !expected + ", " + state());
            require(!adapter.guns.preparedFor(guard, copy) && !adapter.guns.preparedFor(guard, ItemStack.EMPTY), "another gun counts, " + state());
        }
        require(draws == calls && initials == calls && reloads == begun && adapter.guns.size() == (expected ? 1 : 0)
                && guard.getMainHandItem() == gun && ItemStack.matches(gun, copy) && ItemStack.matches(guard.getOffhandItem(), hand)
                && operator().getSynReloadState().getStateType() == phase, "asking changed something, " + state());
    }

    private static boolean forgotten() {
        return adapter.guns.size() == 0 && !adapter.guns.preparedFor(guard, guard.getMainHandItem());
    }

    /** The private record of the ordinary adapter, whose reload must never run here. Only read. */
    private static Map<?, ?> drawnByReader() {
        try {
            var field = TaczGuardWeapon.class.getDeclaredField("drawn");
            field.setAccessible(true);
            return (Map<?, ?>) field.get(adapter.reader);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("AF5 sole: the ordinary adapter has changed", failure);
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
        require(guard.isAlive() && !guard.isRemoved(), "the guard is gone, " + state());
        once();
        before = snapshot();
        require(before.hand().getCount() == (opening == 1 ? needed : 0) && rounds(before.gun()) == (opening == 1 ? 2 : needed + 2),
                "saved too late, " + state());
        log("exit");
        saved = opening;
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        if (stage == Stage.CLOSING) known = adapter.guns.size();
    }

    private static Before snapshot() {
        return new Before(guard.getUUID(), guard.position(), guard.getMainHandItem().copy(), guard.getOffhandItem().copy(),
                guard.getPersistentData().getCompound(GuardGoal.GUARD).copy());
    }

    /** The owner still has the full stack, checked in every tick. */
    private static void log(String what) {
        int gun = rounds(before.gun()), hand = before.hand().getCount();
        LogUtils.getLogger().info("AF5 sole {} opening={} gun={} hand={} barrel={} owner={} total={} withdrawals={} initials={} draws={} "
                        + "reloads={} corners={} reloadTicks={}", what, opening, gun, hand, count(store), stack,
                gun + hand + count(store) + stack, receipts().size(), initials, draws, reloads, corners.size(), reloading);
    }

    private static void owner(ServerPlayer player) {
        require(running.isSingleplayer() && !running.isPublished() && running.isSingleplayerOwner(player.getGameProfile())
                && player.connection.getConnection().isMemoryConnection() && running.getPlayerList().getPlayerCount() == 1
                && !player.hasPermissions(1) && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && player.getUUID().equals(owner), "not the same owner of a closed survival world without cheats");
        require(count(player.getInventory()) == stack, "the owner has " + count(player.getInventory()) + " rounds");
    }

    /** Barrel, owner and guard together, nothing on the ground, and still only this one guard. */
    private static void balance(ServerPlayer player) {
        int total = count(barrel()) + count(player.getInventory())
                + rounds(guard.getMainHandItem()) + guard.getOffhandItem().getCount();
        require(total == 3 * stack + 2, "rounds lost or doubled, " + total + ", " + state());
        var area = new AABB(BELL).inflate(24);
        require(guard.isAlive() && level().getEntitiesOfClass(Responder.class, area).equals(List.of(guard))
                && level().getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "guard or items, " + state());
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
        throw new IllegalStateException("AF5 sole: no barrel");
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
                + guard.getOffhandItem().getCount() + ", guard at " + guard.blockPosition().toShortString() + " removed "
                + guard.getRemovalReason()) + ", steps " + steps + ", calls " + initials + "/" + draws + " before " + oldDraws
                + ", reloads " + reloads + " before " + oldReloads + ", reloading " + reloading + ", corners " + corners;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 sole at " + stage + ": " + reason);
    }
}
