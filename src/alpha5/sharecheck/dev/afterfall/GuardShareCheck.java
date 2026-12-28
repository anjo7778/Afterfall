package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import dev.afterfall.GuardDuty.Step;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Two guards with real TaCZ guns and one barrel that holds enough for one and a few rounds for the other. The guard that got
 * only a few asks again, is refused and goes on patrolling. After a delivery it is served once more. Then the world is left
 * and opened again, with the receipts of both guards in one barrel.
 *
 * <p>Which guard comes first is not laid down. Only for a hosted runner, in its own new world, without keys or mouse and
 * without a network.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardShareCheck {
    private static final String WORLD = "guard-share-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guard_share", Comparator.comparingLong(ChunkPos::toLong));
    /** Neighbors, far from the owner. Only this check's ticket loads them. */
    private static final ChunkPos STORE = new ChunkPos(399, 400), HOME = new ChunkPos(400, 400);
    private static final BlockPos DEPOT = STORE.getBlockAt(15, -60, 5), BELL = HOME.getBlockAt(8, -60, 5);
    /** Around the barrel, everything that GuardHold asks for. */
    private static final int WIDE = 3;
    /** Rounds left for the second guard, and rounds that are delivered later. */
    private static final int FEW = 6, DELIVERY = 40;
    /** WAIT is more than the 600 ticks after which a refused guard asks again. */
    private static final int WAIT = 700, REST = 300, PATIENCE = 2400, CLIENT = 20 * 60 * 10;
    private static final int OPENINGS = 2;

    private enum Stage { TITLE, GENERATING, LOADING, SHARING, REFUSED, DELIVERED, RESTING, QUIT, CLOSING, REOPEN, CLOSED }

    private record Before(ItemStack gun, ItemStack hand, CompoundTag duty) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, saved;
    private static volatile boolean leaving;

    // Client thread
    private static int clientTicks;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static MinecraftServer running;
    private static int waited, needed, total, checked;
    private static boolean held, together, askedAgain;
    private static BarrelBlockEntity store;
    private static ItemStack round = ItemStack.EMPTY;
    private static String caliber;
    private static List<Responder> guards = List.of();
    /** The guard that got everything, and the one that got only a few rounds. */
    private static Responder full, needy;
    private static UUID pending;
    /** Every receipt ever seen, with its rounds, in order. */
    private static final Map<UUID, Integer> served = new LinkedHashMap<>();
    private static final Map<UUID, Set<Integer>> corners = new LinkedHashMap<>();
    private static final Map<UUID, Before> before = new LinkedHashMap<>();
    private static List<ItemStack> slots = List.of();
    private static List<GuardDepot.Entry> receipts = List.of();

    private GuardShareCheck() {}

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
                LogUtils.getLogger().info("AF5 share opening world, number {}", opening);
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 share: refused"); });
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
            LogUtils.getLogger().info("AF5 share PASS two guards, one barrel, world reopened once");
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
        if (server.isDedicatedServer() || now.compareTo(Stage.GENERATING) < 0 || now.compareTo(Stage.RESTING) > 0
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
            case SHARING -> share();
            case REFUSED -> refused();
            case DELIVERED -> delivered();
            case RESTING -> {
                same();
                for (var guard : guards) require(step(guard) == Step.PATROL, "an errand without need, " + state());
                if (waited >= REST) leave();
            }
            default -> { }
        }
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 share stage={} opening={} after={}", to, opening, waited);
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
            next(Stage.SHARING);
            return;
        }
        // Both were saved in one chunk, so they appear together, at the end of a tick and before they can act.
        var back = new ArrayList<Responder>();
        for (var old : guards) if (level().getEntity(old.getUUID()) instanceof Responder found) back.add(found);
        if (back.isEmpty()) return;
        require(back.size() == 2, "only one guard came back, " + back);
        returned(back);
        next(Stage.RESTING);
    }

    private static void build() {
        level().setBlockAndUpdate(BELL, Blocks.BELL.defaultBlockState());
        level().setBlockAndUpdate(DEPOT, Blocks.BARREL.defaultBlockState());
        store = barrel();
        var ammo = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId();
        caliber = ammo.toString();
        round = AmmoItemBuilder.create().setId(ammo).setCount(1).build().copy();
        // At the same distance from the barrel.
        guards = List.of(guard(BELL.south(2)), guard(BELL.north(2)));
        var gun = GuardWeapon.of(guards.getFirst()).flatMap(weapon -> weapon.gun(guards.getFirst())).orElse(null);
        require(gun != null && gun.loaded() == 1, "TaCZ does not count this guard's rounds: " + gun);
        needed = gun.capacity() - gun.loaded();
        // With only a few more rounds the guard still has to count as low, or it would not ask again.
        require(needed > FEW && (gun.loaded() + FEW) * 4 <= gun.capacity() && needed + FEW <= round.getMaxStackSize()
                && needed - FEW <= DELIVERY && DELIVERY <= round.getMaxStackSize(), "this gun does not suit the check: " + gun);
        store.setItem(0, round.copyWithCount(needed + FEW));
        total = needed + FEW + 4;
        for (var guard : guards) GuardGoal.assign(guard, store);
        forgetCorners();
    }

    private static Responder guard(BlockPos at) {
        var guard = Responder.Role.SOLDIER.type.get().create(level());
        guard.moveTo(at.getBottomCenter());
        guard.station(BELL);
        guard.setItemSlot(EquipmentSlot.MAINHAND, GunItemBuilder.create().setId(GUN).setAmmoCount(1).setAmmoInBarrel(true).build());
        require(level().addFreshEntity(guard) && guard.onDuty(), "no guard on duty");
        return guard;
    }

    /** One gets a full load, the other what is left. Both start in the same tick. */
    private static void share() {
        var open = reservations();
        if (!together && open.size() == 2) {
            var counts = open.stream().map(GuardDepot.Entry::count).sorted(Comparator.reverseOrder()).toList();
            require(counts.equals(List.of(needed, FEW)) && count() == needed + FEW, "wrong promises, " + open);
            together = true;
            LogUtils.getLogger().info("AF5 share reserved {}+{} of {}", counts.get(0), counts.get(1), count());
        }
        if (served.size() < 2) return;
        require(together, "never reserved at the same time, " + state());
        require(served.size() == 2 && count() == 0, "wrong withdrawals, " + served + ", " + state());
        for (var guard : guards) if (!guard.getOffhandItem().isEmpty() || step(guard) != Step.PATROL) return;
        full = rounds(guards.get(0)) > rounds(guards.get(1)) ? guards.get(0) : guards.get(1);
        needy = full == guards.get(0) ? guards.get(1) : guards.get(0);
        require(rounds(full) == needed + 2 && rounds(needy) == FEW + 2, "wrong loads, " + state());
        pending = duty(needy).request();
        // It is still low, so it asks again right away and is refused.
        if (pending == null) return;
        LogUtils.getLogger().info("AF5 share first withdrawals {}+{} barrel={} total={}", needed, FEW, count(), total);
        forgetCorners();
        next(Stage.REFUSED);
    }

    /** An empty barrel. Both go on patrolling, and the guard with a few rounds asks only from time to time. */
    private static void refused() {
        require(served.size() == 2 && count() == 0 && reservations().isEmpty(), "something moved while refused, " + state());
        require(step(full) == Step.PATROL && duty(full).request() == null, "a full guard asked again, " + state());
        require(step(needy) == Step.PATROL || step(needy) == Step.RETURN, "set out without stock, " + state());
        require(pending.equals(duty(needy).request()), "another request while refused, " + state());
        if (step(needy) == Step.RETURN) askedAgain = true;
        patrol();
        if (waited < WAIT || !patrolled()) return;
        require(askedAgain, "never asked again, " + state());
        LogUtils.getLogger().info("AF5 share refused, both patrolled, barrel={} total={} ticks={}", count(), total, waited);
        // Stands in for a delivery. Nothing else puts rounds into the barrel.
        store.setItem(0, round.copyWithCount(DELIVERY));
        total += DELIVERY;
        forgetCorners();
        next(Stage.DELIVERED);
    }

    /** Only the guard that needs it is served, with the request it had, and once. */
    private static void delivered() {
        require(step(full) == Step.PATROL && duty(full).request() == null, "a full guard asked again, " + state());
        if (served.size() == 2) {
            require(pending.equals(duty(needy).request()), "another request, " + state());
            return;
        }
        require(served.size() == 3 && pending.equals(duty(needy).last()) && served.get(pending) != null
                && served.get(pending) == needed - FEW && count() == DELIVERY - needed + FEW, "wrong withdrawal, " + served + ", " + state());
        if (!needy.getOffhandItem().isEmpty() || step(needy) != Step.PATROL) {
            forgetCorners();
            return;
        }
        require(rounds(needy) == needed + 2 && duty(needy).request() == null, "not full after the delivery, " + state());
        patrol();
        if (!patrolled()) return;
        LogUtils.getLogger().info("AF5 share delivery {}, withdrawal {}, barrel={} total={}", DELIVERY, served.get(pending), count(), total);
        leave();
    }

    /** What came back with the world, before the guards could act. */
    private static void returned(List<Responder> back) {
        var oldStore = store;
        for (int i = 0; i < 2; i++) {
            var guard = back.get(i);
            var was = before.get(guard.getUUID());
            require(guard != guards.get(i) && guard.assignedTo(BELL), "the old guard, or without its post");
            require(ItemStack.matches(guard.getMainHandItem(), was.gun()) && ItemStack.matches(guard.getOffhandItem(), was.hand())
                    && guard.getPersistentData().getCompound(GuardGoal.GUARD).equals(was.duty()), "a guard came back changed, " + guard);
        }
        guards = List.copyOf(back);
        store = barrel();
        require(store != oldStore, "still the old barrel");
        same();
    }

    /** After the last withdrawal nothing may change any more. */
    private static void same() {
        for (int slot = 0; slot < store.getContainerSize(); slot++)
            require(ItemStack.matches(store.getItem(slot), slots.get(slot)), "barrel slot " + slot + " holds " + store.getItem(slot));
        require(collected().equals(receipts) && reservations().isEmpty(), "the barrel's record changed, " + state());
    }

    /** Every tick: no round appears or disappears, and the barrel never promises more than it has. */
    private static void balance() {
        require(barrel() == store, "another barrel");
        int sum = count();
        for (var guard : guards) sum += rounds(guard) + guard.getOffhandItem().getCount();
        require(sum == total, total + " rounds became " + sum + ", " + state());
        var area = new AABB(BELL).inflate(24);
        require(guards.stream().allMatch(Responder::isAlive) && level().getEntitiesOfClass(Responder.class, area).size() == 2
                && level().getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "guards or items, " + state());

        var open = reservations();
        require(open.stream().mapToInt(GuardDepot.Entry::count).sum() <= count(), "more promised than there is, " + open + ", " + state());
        require(open.stream().map(GuardDepot.Entry::guard).distinct().count() == open.size(), "two promises for one guard, " + open);
        require(GuardGoal.ledger(store).save().stream().noneMatch(entry -> entry.until() == Long.MAX_VALUE), "depot is blocked");
        for (var entry : collected()) {
            var known = served.putIfAbsent(entry.request(), entry.count());
            require(known == null || known == entry.count(), "a receipt changed, " + entry);
        }
        for (var guard : guards) {
            var duty = duty(guard);
            require(!duty.held() && step(guard) != Step.COVER, "held or hiding, " + state());
            require(collected().stream().filter(entry -> entry.guard().equals(guard.getUUID())).map(GuardDepot.Entry::request).toList()
                    .equals(duty.last() == null ? List.of() : List.of(duty.last())), "guard and barrel disagree, " + state());
        }
    }

    private static void patrol() {
        for (var guard : guards)
            for (int corner = 0; corner < 4; corner++)
                if (BELL.offset(corner < 2 ? 3 : -3, 0, corner % 2 == 0 ? 3 : -3).closerToCenterThan(guard.position(), 2))
                    corners.get(guard.getUUID()).add(corner);
    }

    private static boolean patrolled() {
        return corners.values().stream().allMatch(found -> found.size() == 4);
    }

    private static void forgetCorners() {
        for (var guard : guards) corners.put(guard.getUUID(), new HashSet<>());
    }

    /** Waits for the client to leave. Otherwise the guards would go on, and a slow runner could miss the moment. */
    private static void leave() {
        for (var guard : guards) require(guard.onDuty() && guard.chunkPosition().equals(HOME), "not at its post, " + state());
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
        if (opening == 1) {
            var items = new ArrayList<ItemStack>();
            for (int slot = 0; slot < store.getContainerSize(); slot++) items.add(store.getItem(slot).copy());
            slots = List.copyOf(items);
            receipts = collected();
            for (var guard : guards) before.put(guard.getUUID(), new Before(guard.getMainHandItem().copy(),
                    guard.getOffhandItem().copy(), guard.getPersistentData().getCompound(GuardGoal.GUARD).copy()));
        }
        same();
        checked = opening;
        LogUtils.getLogger().info("AF5 share opening={} guns={}/{} hands={}/{} barrel={} total={} withdrawals={}", opening,
                rounds(guards.get(0)), rounds(guards.get(1)), guards.get(0).getOffhandItem().getCount(),
                guards.get(1).getOffhandItem().getCount(), count(), total, served.size());
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        // Also called after a crash. Then there is no record for this opening.
        saved = checked;
    }

    private static void owner(ServerPlayer player) {
        require(running.isSingleplayer() && !running.isPublished() && running.isSingleplayerOwner(player.getGameProfile())
                && player.connection.getConnection().isMemoryConnection() && running.getPlayerList().getPlayerCount() == 1
                && !player.hasPermissions(1) && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL,
                "not the owner of a closed survival world without cheats");
    }

    /** Promises to the two guards. The short block of GuardHold belongs to nobody and is left out. */
    private static List<GuardDepot.Entry> reservations() {
        return GuardGoal.ledger(store).save().stream().filter(entry -> !entry.collected()
                && guards.stream().anyMatch(guard -> guard.getUUID().equals(entry.guard()))).toList();
    }

    private static List<GuardDepot.Entry> collected() {
        return GuardGoal.ledger(store).save().stream().filter(GuardDepot.Entry::collected).toList();
    }

    private static GuardDuty.Saved duty(Responder guard) {
        return goal(guard).duty().saved();
    }

    private static Step step(Responder guard) {
        return goal(guard).duty().step();
    }

    private static GuardGoal goal(Responder guard) {
        var goals = guard.goalSelector.getAvailableGoals().stream().filter(goal -> goal.getGoal() instanceof GuardGoal).toList();
        require(goals.size() == 1, goals.size() + " assignments");
        return (GuardGoal) goals.getFirst().getGoal();
    }

    private static ServerLevel level() {
        return running.overworld();
    }

    private static BarrelBlockEntity barrel() {
        if (level().getBlockEntity(DEPOT) instanceof BarrelBlockEntity barrel) return barrel;
        throw new IllegalStateException("AF5 share: no barrel");
    }

    private static int count() {
        int count = 0;
        for (int slot = 0; slot < store.getContainerSize(); slot++) {
            var item = store.getItem(slot);
            if (GuardWeapon.KNOWN.stream().anyMatch(weapon -> weapon.ammo(item).equals(caliber))) count += item.getCount();
        }
        return count;
    }

    /** Magazine and chamber. */
    private static int rounds(Responder guard) {
        var item = guard.getMainHandItem();
        return item.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(item) + (type.hasBulletInBarrel(item) ? 1 : 0) : -1;
    }

    private static String state() {
        var text = new StringBuilder("opening " + opening + ", withdrawals " + served.values());
        if (store != null) text.append(", barrel ").append(count()).append(", record ").append(GuardGoal.ledger(store).save());
        for (var guard : guards) text.append(", guard ").append(step(guard)).append(" gun ").append(rounds(guard)).append(" hand ")
                .append(guard.getOffhandItem().getCount()).append(" at ").append(guard.blockPosition().toShortString())
                .append(" corners ").append(corners.get(guard.getUUID()));
        return text.toString();
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 share at " + stage + ": " + reason);
    }
}
