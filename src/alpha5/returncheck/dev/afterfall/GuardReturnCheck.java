package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import dev.afterfall.GuardDuty.Saved;
import dev.afterfall.GuardDuty.Step;
import java.lang.ref.WeakReference;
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
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Unloads a guard in the middle of its own TaCZ reload and loads it again while the single-player world stays open. The
 * unchanged adapter must not take the new guard or its gun for the old ones, so it has to draw exactly once for each of them.
 *
 * <p>Reads the adapter's private map, but never writes to it. Whether the old guard and gun are freed is only logged, because
 * the garbage collector promises nothing and others could hold them too.
 *
 * <p>Only for a hosted runner, in its own new world, without keys or mouse and without a network. Guard and barrel are far
 * from the owner, so only this check's tickets load them.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardReturnCheck {
    private static final String WORLD = "guard-return-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guard_return", Comparator.comparingLong(ChunkPos::toLong));
    /** Neighbors. The guard comes from its own chunk and reaches the barrel without leaving it. */
    private static final ChunkPos STORE = new ChunkPos(399, 400), HOME = new ChunkPos(400, 400);
    private static final BlockPos DEPOT = STORE.getBlockAt(15, -60, 5), BELL = HOME.getBlockAt(8, -60, 5);
    /** Distance of a ticket on the barrel's chunk. The near one loads that chunk only, the wide one all that GuardHold asks for. */
    private static final int NEAR = 0, WIDE = 3;
    /** Ticks inside the reload before the unload, ticks without the guard, ticks for one stage, client ticks for all. */
    private static final int DEEP = 10, ALONE = 100, PATIENCE = 2000, CLIENT = 20 * 60 * 8;
    private static final int COLLECTIONS = 10;

    private enum Stage { TITLE, GENERATING, LOADING, WORKING, UNLOADING, AWAY, RETURNING, FINISHING, RELEASING, QUIT, CLOSING, CLOSED }

    private record Before(UUID id, Vec3 position, ItemStack gun, ItemStack hand, CompoundTag duty) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile boolean leaving, saved;

    // Client thread
    private static int clientTicks;

    // Server thread
    private static MinecraftServer running;
    private static int waited, stack, needed, reloading, reloads, draws, collections;
    private static boolean wasBusy;
    private static UUID owner;
    private static Responder guard;
    private static BarrelBlockEntity store;
    private static String caliber;
    private static List<GuardDepot.Entry> receipt;
    private static Before before;
    /** The gun that the adapter has on record. Forgotten with the old guard, or this check would keep that gun itself. */
    private static ItemStack recorded;
    private static WeakReference<Responder> oldGuard;
    private static WeakReference<ItemStack> oldGun;
    private static Map<Responder, ItemStack> drawn;
    private static final Set<Step> steps = EnumSet.noneOf(Step.class);
    private static final Set<Integer> corners = new HashSet<>();

    private GuardReturnCheck() {}

    // Client

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        var now = stage;
        if (now == Stage.CLOSED || now == Stage.CLOSING) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        if (now == Stage.TITLE && mc.screen instanceof TitleScreen title) create(mc, title);
        else if (now == Stage.QUIT) quit(mc);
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
        require(saved, "the server did not end properly");
        stage = Stage.CLOSED;
        LogUtils.getLogger().info("AF5 return PASS guard came back during its reload while the world stayed open");
        mc.stop();
    }

    // Server

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        var now = stage;
        if (server.isDedicatedServer() || now.compareTo(Stage.GENERATING) < 0 || now.compareTo(Stage.RELEASING) > 0
                || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        if (now == Stage.GENERATING) {
            if (player.tickCount < 100) return;
            running = server;
            equip(player);
            drawn = adapterMap();
            hold();
            next(Stage.LOADING);
            return;
        }
        // The same server all the time. Another one would only repeat row Y5.
        require(server == running, "another server");
        require(++waited < PATIENCE, "stuck, " + state());
        owner(player);
        switch (now) {
            case LOADING -> {
                // GuardHold blocks a depot for a moment while its surroundings are loading.
                for (int x = -2; x <= 2; x++)
                    for (int z = -2; z <= 2; z++)
                        if (!level().areEntitiesLoaded(ChunkPos.asLong(STORE.x + x, STORE.z + z))) return;
                if (!level().isPositionEntityTicking(BELL)) return;
                build();
                next(Stage.WORKING);
            }
            case WORKING -> work(player);
            case UNLOADING -> {
                alone();
                if (guard.getRemovalReason() != Entity.RemovalReason.UNLOADED_TO_CHUNK
                        || level().areEntitiesLoaded(HOME.toLong())) return;
                unloaded();
                next(Stage.AWAY);
            }
            case AWAY -> {
                alone();
                require(level().getEntity(before.id()) == null && !level().areEntitiesLoaded(HOME.toLong()),
                        "the guard came back too early");
                if (waited < ALONE) return;
                level().getChunkSource().addRegionTicket(TICKET, STORE, WIDE, STORE);
                next(Stage.RETURNING);
            }
            case RETURNING -> {
                alone();
                // It appears at the end of a tick, so it has not done anything yet.
                if (!(level().getEntity(before.id()) instanceof Responder back)) return;
                returned(back);
                next(Stage.FINISHING);
            }
            case FINISHING -> finish(player);
            case RELEASING -> release(player);
            default -> { }
        }
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 return stage={} after={}", to, waited);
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

    /** The map of the one adapter that TaczGuard has registered. Only read here. */
    @SuppressWarnings("unchecked")
    private static Map<Responder, ItemStack> adapterMap() {
        var adapters = GuardWeapon.KNOWN.stream().filter(TaczGuardWeapon.class::isInstance).toList();
        require(adapters.size() == 1, adapters.size() + " TaCZ adapters");
        try {
            var field = TaczGuardWeapon.class.getDeclaredField("drawn");
            field.setAccessible(true);
            return (Map<Responder, ItemStack>) field.get(adapters.getFirst());
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("AF5 return: the adapter has changed", failure);
        }
    }

    private static void hold() {
        var chunks = level().getChunkSource();
        require(chunks.getChunkNow(STORE.x, STORE.z) == null && chunks.getChunkNow(HOME.x, HOME.z) == null,
                "something else loaded the chunks");
        chunks.addRegionTicket(TICKET, STORE, NEAR, STORE);
        chunks.addRegionTicket(TICKET, STORE, WIDE, STORE);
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
        var gun = GuardWeapon.of(guard).flatMap(weapon -> weapon.gun(guard)).orElse(null);
        require(gun != null && gun.loaded() == 1, "TaCZ does not count this guard's rounds: " + gun);
        needed = gun.capacity() - gun.loaded();
        require(needed > 1 && needed < stack, "this gun does not suit the check: " + gun);
        GuardGoal.assign(guard, store);
    }

    /** Up to the unload in the middle of the reload. */
    private static void work(ServerPlayer player) {
        balance(player);
        observe();
        if (receipt == null) {
            if (guard.getOffhandItem().isEmpty()) return;
            receipt = receipts();
            require(receipt.size() == 1 && receipt.getFirst().guard().equals(guard.getUUID())
                    && receipt.getFirst().count() == needed && guard.getOffhandItem().getCount() == needed,
                    "wrong collection, " + receipt + ", " + state());
        }
        once();
        require(guard.getOffhandItem().getCount() == needed && rounds(guard.getMainHandItem()) == 2,
                "TaCZ filled the gun before the unload, " + state());
        if (reloading < DEEP) return;
        require(guard.chunkPosition().equals(HOME), "the guard is in another chunk, " + state());
        level().getChunkSource().removeRegionTicket(TICKET, STORE, WIDE, STORE);
        next(Stage.UNLOADING);
    }

    /** The old guard's last state. Afterwards this check keeps neither that guard nor its gun. */
    private static void unloaded() {
        int hand = guard.getOffhandItem().getCount(), gun = rounds(guard.getMainHandItem());
        require(hand == needed && gun == 2, "unloaded too late, " + state());
        require(draws == 1 && reloads == 1 && drawn.get(guard) == guard.getMainHandItem(), "not drawn once, " + state());
        before = new Before(guard.getUUID(), guard.position(), guard.getMainHandItem().copy(), guard.getOffhandItem().copy(),
                guard.getPersistentData().getCompound(GuardGoal.GUARD).copy());
        LogUtils.getLogger().info("AF5 return unloaded gun={} hand={} barrel={} owner={} total={} withdrawals={} draws={} reloadTicks={}",
                gun, hand, count(store), stack, gun + hand + count(store) + stack, receipts().size(), draws, reloading);
        oldGuard = new WeakReference<>(guard);
        oldGun = new WeakReference<>(guard.getMainHandItem());
        guard = null;
        recorded = null;
    }

    /** What came back, before the guard could act. */
    private static void returned(Responder back) {
        guard = back;
        require(!oldGuard.refersTo(back) && !oldGun.refersTo(back.getMainHandItem()), "still the old guard or gun");
        // The one mistake that would leave a new guard without a drawn gun.
        require(!drawn.containsKey(back), "the adapter takes the new guard for a known one");
        require(guard.role == Responder.Role.SOLDIER && guard.assignedTo(BELL) && guard.getRestrictCenter().equals(BELL),
                "guard lost its post, " + state());
        require(guard.position().distanceTo(before.position()) < 1.5, "guard is not where it was, " + before.position() + ", " + state());
        require(ItemStack.matches(guard.getOffhandItem(), before.hand()) && ItemStack.matches(guard.getMainHandItem(), before.gun()),
                "guard has other rounds or another gun, " + state());
        require(guard.getPersistentData().getCompound(GuardGoal.GUARD).equals(before.duty()), "another assignment");
        LogUtils.getLogger().info("AF5 return back guard=new gun=new recorded=false");
        steps.clear();
        corners.clear();
        reloading = reloads = draws = 0;
        wasBusy = false;
    }

    /** The native reload from the start, then an ordinary patrol. */
    private static void finish(ServerPlayer player) {
        steady(player);
        int hand = guard.getOffhandItem().getCount(), gun = rounds(guard.getMainHandItem());
        if (hand > 0 || wasBusy) return;
        for (int corner = 0; corner < 4; corner++)
            if (BELL.offset(corner < 2 ? 3 : -3, 0, corner % 2 == 0 ? 3 : -3).closerToCenterThan(guard.position(), 2)) corners.add(corner);
        if (corners.size() < 4) return;
        require(gun == needed + 2 && draws == 1 && reloads == 1 && guard.onDuty()
                && goal().duty().step() == Step.PATROL, "not one complete reload and a patrol, " + state());
        LogUtils.getLogger().info("AF5 return finished gun={} hand={} barrel={} owner={} total={} withdrawals={} draws={} reloads={} "
                        + "corners={} reloadTicks={}", gun, hand, count(store), stack, gun + hand + count(store) + stack,
                receipts().size(), draws, reloads, corners.size(), reloading);
        next(Stage.RELEASING);
    }

    /** Only an observation. Size also removes what the collector has cleared, like every other use of the map. */
    private static void release(ServerPlayer player) {
        steady(player);
        if (waited % 20 != 1) return;
        collections++;
        System.gc();
        int entries = drawn.size();
        boolean guardLeft = !oldGuard.refersTo(null), gunLeft = !oldGun.refersTo(null);
        if ((guardLeft || gunLeft) && collections < COLLECTIONS) return;
        LogUtils.getLogger().info("AF5 return retained oldGuard={} oldGun={} entries={} collections={}",
                guardLeft, gunLeft, entries, collections);
        leave();
    }

    private static void steady(ServerPlayer player) {
        balance(player);
        observe();
        once();
        require(!steps.contains(Step.COVER) && !steps.contains(Step.WALK), "second errand, " + state());
    }

    /** Counts what the adapter records as drawn, and TaCZ's own reloads. */
    private static void observe() {
        steps.add(goal().duty().step());
        var now = drawn.get(guard);
        if (now != recorded) {
            require(now == guard.getMainHandItem(), "another gun is on record, " + state());
            draws++;
            recorded = now;
        }
        // A few ticks, so that TaCZ has set its own state after loading.
        boolean busy = guard.tickCount > 5 && IGunOperator.fromLivingEntity(guard).getSynReloadState().getStateType().isReloading();
        if (busy) reloading++;
        if (busy && !wasBusy) reloads++;
        wasBusy = busy;
    }

    /** The barrel while its guard is being unloaded, away or coming back. Looks at nothing in the guard's chunk. */
    private static void alone() {
        require(barrel() == store && !store.isRemoved(), "the barrel was unloaded too");
        require(count(store) == 2 * stack - needed && receipts().equals(receipt) && !blocked(), "barrel changed, " + receipts());
    }

    /** Waits for the client to leave. */
    private static void leave() {
        next(Stage.QUIT);
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!leaving) {
            require(System.nanoTime() - limit < 0, "the client did not leave");
            LockSupport.parkNanos(1_000_000);
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        // Also called after a crash, but the stage is another one then.
        if (stage == Stage.CLOSING) saved = true;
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

    /** GuardTrial has to restore the assignment itself. This check attaches it only once. */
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
        throw new IllegalStateException("AF5 return: no barrel");
    }

    private static int count(Container container) {
        int count = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            var item = container.getItem(slot);
            if (GuardWeapon.KNOWN.stream().anyMatch(weapon -> weapon.ammo(item).equals(caliber))) count += item.getCount();
        }
        return count;
    }

    /** Magazine and chamber. */
    private static int rounds(ItemStack item) {
        return item.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(item) + (type.hasBulletInBarrel(item) ? 1 : 0) : -1;
    }

    private static String state() {
        return (guard == null ? "no guard" : "gun " + rounds(guard.getMainHandItem()) + ", hand "
                + guard.getOffhandItem().getCount() + ", guard at " + guard.blockPosition().toShortString() + " removed "
                + guard.getRemovalReason()) + ", steps " + steps + ", draws " + draws + ", reloads " + reloads
                + ", reloading " + reloading + ", corners " + corners;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 return at " + stage + ": " + reason);
    }
}
