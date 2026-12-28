package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.util.time.GunTime;
import dev.afterfall.GuardDuty.Step;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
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
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * A guard whose gun is emptied by real TaCZ shots, not by the fixture. It begins with a full gun. First it is shot down to the
 * limit at which the guard fetches more by itself. Then the world is left and opened again, the gun is shot completely empty,
 * chamber included, and after its second errand the guard has to be able to fire again.
 *
 * <p>The guard trial has no trigger of its own, so this check pulls it, with TaCZ's own call as in GuardSignalCheck. There is
 * no enemy, and the shots go into the ground. Only for a hosted runner, in its own new world, without keys or mouse and
 * without a network.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardFireCheck {
    private static final String WORLD = "guard-fire-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guard_fire", Comparator.comparingLong(ChunkPos::toLong));
    /** Neighbors, far from the owner. Only this check's ticket loads them. */
    private static final ChunkPos STORE = new ChunkPos(399, 400), HOME = new ChunkPos(400, 400);
    private static final BlockPos DEPOT = STORE.getBlockAt(15, -60, 5), BELL = HOME.getBlockAt(8, -60, 5);
    /** Around the barrel, everything that GuardHold asks for. */
    private static final int WIDE = 3;
    /** Ticks: drawing the gun, between two pulls, for one stage. Then client ticks for all. */
    private static final int DRAW = 160, PULL = 4, PATIENCE = 2400, CLIENT = 20 * 60 * 10;
    private static final int OPENINGS = 2;
    /** Answers after which the same pull is tried again. Any other one but SUCCESS is a failure. */
    private static final Set<String> LATER = Set.of("COOL_DOWN", "IS_DRAWING", "NETWORK_FAIL");

    private enum Stage {
        TITLE, GENERATING, LOADING, DRAWING, FIRING, SUPPLY, PROOF, PATROLLING, QUIT, CLOSING, REOPEN, CLOSED
    }

    private record Before(ItemStack gun, ItemStack hand, CompoundTag duty, List<ItemStack> barrel, List<GuardDepot.Entry> receipts) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, saved;
    private static volatile boolean leaving;
    private static volatile UUID shooter;
    /** TaCZ's events of the server for this guard. */
    private static final AtomicInteger pulls = new AtomicInteger(), fires = new AtomicInteger(), posts = new AtomicInteger();

    // Client thread
    private static int clientTicks;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static MinecraftServer running;
    private static int waited, capacity, total, checked, shots, reloading;
    private static boolean held;
    private static BarrelBlockEntity store;
    private static String caliber;
    private static Responder guard;
    private static Before before;
    /** Every receipt ever seen, with its rounds, in order. */
    private static final Map<UUID, Integer> served = new LinkedHashMap<>();
    private static final Map<String, Integer> refusals = new TreeMap<>();
    private static final Set<String> states = new TreeSet<>();
    private static final List<Step> steps = new ArrayList<>();
    private static final Set<Integer> corners = new HashSet<>();

    private GuardFireCheck() {}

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
                opening++;
                stage = Stage.LOADING;
                LogUtils.getLogger().info("AF5 rounds opening world, number {}", opening);
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 rounds: refused"); });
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
        if (opening == OPENINGS) {
            stage = Stage.CLOSED;
            LogUtils.getLogger().info("AF5 rounds PASS fired, supplied twice, fired again, world reopened once");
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
        if (server.isDedicatedServer() || now.compareTo(Stage.GENERATING) < 0 || now.compareTo(Stage.PATROLLING) > 0
                || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        if (now == Stage.GENERATING) {
            if (player.tickCount < 100) return;
            running = server;
            next(Stage.LOADING);
            return;
        }
        require(++waited < PATIENCE, "stuck, " + state());
        if (server != running) {
            running = server;
            held = false;
        }
        owner(player);
        if (now == Stage.LOADING) {
            load();
            return;
        }
        balance();
        switch (now) {
            case DRAWING -> {
                // A full gun is no reason to leave, also after the world was opened again.
                idle();
                if (waited < DRAW) return;
                shots = 0;
                // The second time the guard would fetch rounds before the last ones are gone. The switch is the mod's own.
                if (opening == 2) AfterfallConfig.ALPHA5_LOGISTICS.set(false);
                next(Stage.FIRING);
            }
            case FIRING -> {
                // Looked at first, because the guard may set out in the very tick after the last shot.
                boolean enough = opening == 1 ? magazine() * 4 <= capacity : rounds() == 0;
                if (!enough) {
                    idle();
                    if (waited % PULL == 0) pull();
                    return;
                }
                // Magazine and chamber were full.
                require(shots == (opening == 1 ? capacity - capacity / 4 : capacity + 1) && rounds() == capacity + 1 - shots,
                        "wrong number of shots, " + state());
                LogUtils.getLogger().info("AF5 rounds spent={} gun={} magazine={} barrel={} refusals={}", shots, rounds(), magazine(),
                        count(), refusals);
                AfterfallConfig.ALPHA5_LOGISTICS.set(true);
                next(Stage.SUPPLY);
            }
            case SUPPLY -> supply();
            case PROOF -> {
                if (shots == 0) {
                    if (waited % PULL == 0) pull();
                    return;
                }
                // Until TaCZ has taken the round.
                if (rounds() == capacity) return;
                require(shots == 1 && rounds() == capacity - 1, "not one shot, " + state());
                LogUtils.getLogger().info("AF5 rounds fired again after an empty gun, gun={}", rounds());
                next(Stage.PATROLLING);
            }
            case PATROLLING -> {
                require(served.size() == opening && step() == Step.PATROL && guard.getOffhandItem().isEmpty(), "not on patrol, " + state());
                for (int corner = 0; corner < 4; corner++)
                    if (BELL.offset(corner < 2 ? 3 : -3, 0, corner % 2 == 0 ? 3 : -3).closerToCenterThan(guard.position(), 2))
                        corners.add(corner);
                if (corners.size() == 4) leave();
            }
            default -> { }
        }
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 rounds stage={} opening={} after={}", to, opening, waited);
        waited = 0;
        stage = to;
    }

    private static void load() {
        var chunks = level().getChunkSource();
        if (!held) {
            require(chunks.getChunkNow(STORE.x, STORE.z) == null && chunks.getChunkNow(HOME.x, HOME.z) == null,
                    "something else loaded the chunks");
            held = true;
            chunks.addRegionTicket(TICKET, STORE, WIDE, STORE);
        }
        if (opening == 1) {
            // GuardHold blocks a depot for a moment while its surroundings are loading.
            for (int x = -2; x <= 2; x++)
                for (int z = -2; z <= 2; z++)
                    if (!level().areEntitiesLoaded(ChunkPos.asLong(STORE.x + x, STORE.z + z))) return;
            if (!level().isPositionEntityTicking(BELL)) return;
            build();
        } else {
            // It appears at the end of a tick, so it has not done anything yet.
            if (!(level().getEntity(guard.getUUID()) instanceof Responder back)) return;
            returned(back);
        }
        steps.clear();
        steps.add(Step.PATROL);
        corners.clear();
        reloading = 0;
        // TaCZ has to draw a gun before it can fire. An NPC's gun is not drawn by itself.
        var operator = IGunOperator.fromLivingEntity(guard);
        operator.initialData();
        operator.draw(guard::getMainHandItem);
        next(Stage.DRAWING);
    }

    private static void build() {
        level().setBlockAndUpdate(BELL, Blocks.BELL.defaultBlockState());
        level().setBlockAndUpdate(DEPOT, Blocks.BARREL.defaultBlockState());
        store = barrel();
        var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
        caliber = data.getAmmoId().toString();
        var round = AmmoItemBuilder.create().setId(data.getAmmoId()).setCount(1).build().copy();
        for (int slot = 0; slot < 2; slot++) store.setItem(slot, round.copyWithCount(round.getMaxStackSize()));

        guard = Responder.Role.SOLDIER.type.get().create(level());
        guard.moveTo(BELL.south(2).getBottomCenter());
        guard.station(BELL);
        guard.setItemSlot(EquipmentSlot.MAINHAND, GunItemBuilder.create().setId(GUN).setAmmoCount(data.getAmmoAmount())
                .setAmmoInBarrel(true).setFireMode(FireMode.SEMI).build());
        require(level().addFreshEntity(guard) && guard.onDuty(), "no guard on duty");
        shooter = guard.getUUID();
        var gun = GuardWeapon.of(guard).flatMap(weapon -> weapon.gun(guard)).orElse(null);
        require(gun != null && gun.loaded() == gun.capacity() && rounds() == gun.capacity() + 1, "not a full gun: " + gun);
        capacity = gun.capacity();
        require(count() > 2 * capacity && capacity <= round.getMaxStackSize(), "this gun does not suit the check: " + gun);
        total = count() + rounds();
        GuardGoal.assign(guard, store);
    }

    /** What came back with the world, before the guard could act. */
    private static void returned(Responder back) {
        var oldStore = store;
        require(back != guard && back.assignedTo(BELL), "the old guard, or without its post");
        guard = back;
        store = barrel();
        require(store != oldStore, "still the old barrel");
        require(ItemStack.matches(guard.getMainHandItem(), before.gun()) && ItemStack.matches(guard.getOffhandItem(), before.hand())
                && guard.getPersistentData().getCompound(GuardGoal.GUARD).equals(before.duty()), "the guard came back changed, " + state());
        for (int slot = 0; slot < store.getContainerSize(); slot++)
            require(ItemStack.matches(store.getItem(slot), before.barrel().get(slot)),
                    "barrel slot " + slot + " holds " + store.getItem(slot) + " instead of " + before.barrel().get(slot));
        require(collected().equals(before.receipts()), "another record, " + state());
    }

    /** No errand while there is no need for one, or while the switch is off. */
    private static void idle() {
        require(served.size() == opening - 1 && guard.getOffhandItem().isEmpty() && step() == Step.PATROL
                && goal().duty().saved().request() == null, "an errand too early, " + state());
    }

    /** One pull, almost straight down, so that no bullet leaves the guard's place. */
    private static void pull() {
        var operator = IGunOperator.fromLivingEntity(guard);
        require(operator.getCacheProperty() != null && operator.needCheckAmmo() && operator.consumesAmmoOrNot(),
                "the gun is not ready, or would fire for free");
        var result = operator.shoot(() -> 80f, () -> 0f, GunTime.nowMillis() - operator.getDataHolder().baseTimestamp);
        if (result == ShootResult.SUCCESS) {
            shots++;
            return;
        }
        require(LATER.contains(result.name()), "did not fire, " + result + ", " + state());
        refusals.merge(result.name(), 1, Integer::sum);
    }

    /** The guard's own errand. Nothing here helps it. */
    private static void supply() {
        var step = step();
        if (steps.getLast() != step) {
            steps.add(step);
            LogUtils.getLogger().info("AF5 rounds step={} after={} {}", step, waited, state());
        }
        var reload = IGunOperator.fromLivingEntity(guard).getSynReloadState().getStateType();
        if (reload.isReloading()) {
            reloading++;
            states.add(reload.toString());
        }
        int wanted = opening == 1 ? capacity - capacity / 4 : capacity;
        if (served.size() == opening) {
            var entry = collected().getFirst();
            require(entry.count() == wanted, "wrong withdrawal, " + entry + ", " + state());
        }
        if (steps.size() < 5) return;
        require(steps.equals(List.of(Step.PATROL, Step.WALK, Step.RELOAD, Step.RETURN, Step.PATROL)) && served.size() == opening,
                "wrong errand, " + state());
        // An empty chamber is filled from the magazine, so the second time there is one round less.
        require(guard.getOffhandItem().isEmpty() && rounds() == (opening == 1 ? capacity + 1 : capacity) && reloading > 0,
                "not loaded, " + state());
        // The next pull has to wait for TaCZ to finish.
        if (reload.isReloading()) return;
        LogUtils.getLogger().info("AF5 rounds supplied={} gun={} magazine={} barrel={} reload={}", wanted, rounds(), magazine(), count(), states);
        states.clear();
        shots = 0;
        next(opening == 1 ? Stage.PATROLLING : Stage.PROOF);
    }

    /** Every tick: what is missing was fired, and guard and barrel agree on the last withdrawal. */
    private static void balance() {
        require(barrel() == store, "another barrel");
        int now = count() + rounds() + guard.getOffhandItem().getCount();
        require(now + fires.get() == total, total + " rounds became " + now + " and " + fires + " fired, " + state());
        var area = new AABB(BELL).inflate(24);
        require(guard.isAlive() && level().getEntitiesOfClass(Responder.class, area).equals(List.of(guard))
                && level().getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "guard or items, " + state());
        var receipts = collected();
        for (var entry : receipts) served.putIfAbsent(entry.request(), entry.count());
        var duty = goal().duty().saved();
        require(!duty.held() && step() != Step.COVER && receipts.stream().map(GuardDepot.Entry::request).toList()
                .equals(duty.last() == null ? List.of() : List.of(duty.last())), "guard and barrel disagree, " + state());
        require(GuardGoal.ledger(store).save().stream().noneMatch(entry -> entry.until() == Long.MAX_VALUE), "depot is blocked");
    }

    /** Waits for the client to leave. Otherwise the guard would go on, and a slow runner could miss the moment. */
    private static void leave() {
        require(guard.onDuty() && pulls.get() == fires.get() && posts.get() == fires.get(), "not one event for each round, " + state());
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
        balance();
        var slots = new ArrayList<ItemStack>();
        for (int slot = 0; slot < store.getContainerSize(); slot++) slots.add(store.getItem(slot).copy());
        before = new Before(guard.getMainHandItem().copy(), guard.getOffhandItem().copy(),
                guard.getPersistentData().getCompound(GuardGoal.GUARD).copy(), slots, collected());
        checked = opening;
        LogUtils.getLogger().info("AF5 rounds opening={} gun={} hand={} barrel={} fired={} total={} withdrawals={} corners={}", opening,
                rounds(), guard.getOffhandItem().getCount(), count(), fires, total, served.values(), corners.size());
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        // Also called after a crash. Then there is no record for this opening.
        saved = checked;
    }

    @SubscribeEvent public static void pulled(GunShootEvent event) { note(pulls, event.getLogicalSide(), event.getShooter()); }

    @SubscribeEvent public static void fired(GunFireEvent event) { note(fires, event.getLogicalSide(), event.getShooter()); }

    @SubscribeEvent public static void posted(GunFirePostEvent event) { note(posts, event.getLogicalSide(), event.getShooter()); }

    private static void note(AtomicInteger counter, LogicalSide side, LivingEntity who) {
        if (side == LogicalSide.SERVER && who.getUUID().equals(shooter)) counter.incrementAndGet();
    }

    private static void owner(ServerPlayer player) {
        require(running.isSingleplayer() && !running.isPublished() && running.isSingleplayerOwner(player.getGameProfile())
                && player.connection.getConnection().isMemoryConnection() && running.getPlayerList().getPlayerCount() == 1
                && !player.hasPermissions(1) && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL,
                "not the owner of a closed survival world without cheats");
    }

    private static List<GuardDepot.Entry> collected() {
        return GuardGoal.ledger(store).save().stream().filter(GuardDepot.Entry::collected).toList();
    }

    private static Step step() {
        return goal().duty().step();
    }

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
        throw new IllegalStateException("AF5 rounds: no barrel");
    }

    private static int count() {
        int count = 0;
        for (int slot = 0; slot < store.getContainerSize(); slot++) {
            var item = store.getItem(slot);
            if (GuardWeapon.KNOWN.stream().anyMatch(weapon -> weapon.ammo(item).equals(caliber))) count += item.getCount();
        }
        return count;
    }

    private static int magazine() {
        var item = guard.getMainHandItem();
        return item.getItem() instanceof AbstractGunItem type ? type.getCurrentAmmoCount(item) : -1;
    }

    /** Magazine and chamber. */
    private static int rounds() {
        var item = guard.getMainHandItem();
        return item.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(item) + (type.hasBulletInBarrel(item) ? 1 : 0) : -1;
    }

    private static String state() {
        return "opening " + opening + (guard == null ? ", no guard yet" : ", gun " + rounds() + ", hand "
                + guard.getOffhandItem().getCount() + ", guard at " + guard.blockPosition().toShortString()) + ", shots " + shots
                + ", events " + pulls + "/" + fires + "/" + posts + ", refusals " + refusals + ", withdrawals " + served.values()
                + ", steps " + steps + ", reload ticks " + reloading + ", corners " + corners;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 rounds at " + stage + ": " + reason);
    }
}
