package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import dev.afterfall.GuardDuty.Saved;
import dev.afterfall.GuardDuty.Step;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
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
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * The edge of the loaded area lies between a guard and its barrel. The guard stays loaded but stands still, the barrel is
 * out of reach, and time goes on. This happens twice on the way to the barrel, once with the rounds just collected, where the
 * world is also left and opened again, and once on the way back.
 *
 * <p>A guard that acts always has the chunks around it loaded, so it cannot act while its barrel is missing.
 *
 * <p>Only for a hosted runner, in its own new world, without keys or mouse and without a network.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardStillCheck {
    private static final String WORLD = "guard-still-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guard_still", Comparator.comparingLong(ChunkPos::toLong));
    /** Neighbors, far from the owner. The guard comes from its own chunk and reaches the barrel without leaving it. */
    private static final ChunkPos STORE = new ChunkPos(399, 400), HOME = new ChunkPos(400, 400);
    private static final BlockPos DEPOT = STORE.getBlockAt(15, -60, 5), BELL = HOME.getBlockAt(8, -60, 5);
    /** Around the barrel, everything that GuardHold asks for. Or the guard's chunk only, which then does not tick. */
    private static final int WIDE = 3, NARROW = 0;
    /** LONG is more than a guard's time for one way, so it has to give up and try again. */
    private static final int SHORT = 40, LONG = 700;
    /** Blocks that count as walking, and the ticks a guard has for them after the first pause. */
    private static final double PROGRESS = .3;
    private static final int WALK_ON = 30;
    /** Ticks for one stage, client ticks for all. */
    private static final int PATIENCE = 2000, CLIENT = 20 * 60 * 10;
    private static final int OPENINGS = 2;

    private enum Stage { TITLE, GENERATING, LOADING, WORKING, FREEZING, FROZEN, THAWING, QUIT, CLOSING, REOPEN, CLOSED }

    private record Before(int opening, int ticks, Vec3 position, ItemStack gun, ItemStack hand, CompoundTag duty,
            List<ItemStack> barrel, List<GuardDepot.Entry> ledger) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, saved;
    private static volatile boolean leaving;

    // Client thread
    private static int clientTicks;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static MinecraftServer running;
    /** How often the guard had to stand still, and the ticks it acted since then. */
    private static int waited, stack, needed, pauses, active, pause;
    private static boolean held, gaveUp, arrived;
    private static double distance;
    private static UUID owner, request;
    private static Responder guard;
    /** Kept, because looking for the barrel in the world would load it. */
    private static BarrelBlockEntity store;
    private static String caliber;
    private static List<GuardDepot.Entry> receipt;
    private static Before before;
    private static final List<Step> steps = new ArrayList<>();
    private static final Set<Integer> corners = new HashSet<>();

    private GuardStillCheck() {}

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
                LogUtils.getLogger().info("AF5 still opening world, number {}", opening);
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 still: refused"); });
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
            LogUtils.getLogger().info("AF5 still PASS barrel out of reach four times, world reopened once");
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
        if (server.isDedicatedServer() || now.compareTo(Stage.GENERATING) < 0 || now.compareTo(Stage.THAWING) > 0
                || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        if (now == Stage.GENERATING) {
            if (player.tickCount < 100) return;
            equip(player);
            start(server);
            next(Stage.LOADING);
            return;
        }
        require(++waited < PATIENCE, "stuck, " + state());
        if (server != running) start(server);
        owner(player);
        switch (now) {
            case LOADING -> load();
            case WORKING -> work(player);
            case FREEZING -> {
                if (level().hasChunkAt(DEPOT) || level().isPositionEntityTicking(guard.blockPosition())) return;
                before = snapshot();
                next(Stage.FROZEN);
            }
            case FROZEN -> {
                frozen();
                if (waited < pause) return;
                pauses++;
                LogUtils.getLogger().info("AF5 still pause={} step={} gun={} hand={} barrel={} reserved={} ticks={}", pauses,
                        goal().duty().step(), rounds(guard.getMainHandItem()), guard.getOffhandItem().getCount(), count(store),
                        reserved(), waited);
                // The third time the world is left while the barrel is out of reach.
                if (pauses == 3) {
                    leave();
                    return;
                }
                level().getChunkSource().addRegionTicket(TICKET, STORE, WIDE, STORE);
                level().getChunkSource().removeRegionTicket(TICKET, HOME, NARROW, HOME);
                next(Stage.THAWING);
            }
            case THAWING -> {
                if (!level().isPositionEntityTicking(guard.blockPosition())) return;
                var back = barrel();
                LogUtils.getLogger().info("AF5 still barrel back, same object {}", back == store);
                store = back;
                same(before.barrel());
                active = 0;
                next(Stage.WORKING);
                work(player);
            }
            default -> { }
        }
    }

    private static void start(MinecraftServer server) {
        running = server;
        held = false;
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 still stage={} opening={} after={}", to, opening, waited);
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
        active = 0;
        next(Stage.WORKING);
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

    /** What came back with the world, before the guard could act. */
    private static void returned(Responder back) {
        var oldStore = store;
        require(back != guard, "still the old guard");
        guard = back;
        store = barrel();
        require(store != oldStore, "still the old barrel");
        require(guard.assignedTo(BELL) && guard.getRestrictCenter().equals(BELL), "guard lost its post, " + state());
        require(guard.position().distanceTo(before.position()) < 1.5, "guard is not where it was, " + before.position() + ", " + state());
        require(ItemStack.matches(guard.getOffhandItem(), before.hand()) && ItemStack.matches(guard.getMainHandItem(), before.gun()),
                "guard has other rounds or another gun, " + state());
        require(guard.getPersistentData().getCompound(GuardGoal.GUARD).equals(before.duty()), "another assignment");
        same(before.barrel());
        once();
    }

    private static void work(ServerPlayer player) {
        require(barrel() == store, "another barrel");
        balance(player);
        var step = goal().duty().step();
        if (steps.getLast() != step) {
            steps.add(step);
            LogUtils.getLogger().info("AF5 still step={} after={} {}", step, waited, state());
        }
        require(step != Step.COVER, "hides without a threat, " + state());
        active++;
        if (receipt == null) fetch(step);
        else finish(step);
    }

    /** The way to the barrel, interrupted twice, and the one collection. */
    private static void fetch(Step step) {
        var saved = goal().duty().saved();
        if (request == null) request = saved.request();
        int hand = guard.getOffhandItem().getCount();
        if (hand == 0) {
            require(count(store) == 2 * stack && receipts().isEmpty() && !blocked() && !saved.held()
                    && Objects.equals(saved.request(), request), "something moved before the collection, " + saved + ", " + state());
            switch (pauses) {
                case 0 -> {
                    require(!steps.contains(Step.RETURN), "gave up before the first time, " + state());
                    if (step != Step.WALK || !reserved()) return;
                    // A new guard is in mid-air for a moment and then waits 10 ticks for its route. The step alone does not
                    // show that it walks.
                    if (distance == 0) distance = distance();
                    if (distance() >= distance - PROGRESS) return;
                    distance = distance();
                    freeze(SHORT);
                }
                case 1 -> {
                    require(step == Step.WALK && reserved(), "did not go on after the first time, " + state());
                    if (active < 10) return;
                    if (distance() >= distance - PROGRESS) {
                        require(active < WALK_ON, "did not walk on, " + distance() + " after " + distance + ", " + state());
                        return;
                    }
                    LogUtils.getLogger().info("AF5 still walked on from {} to {} in {} ticks", distance, distance(), active);
                    freeze(LONG);
                }
                default -> {
                    if (step != Step.RETURN) return;
                    gaveUp = true;
                    require(!reserved(), "gave up but kept its reservation, " + state());
                }
            }
            return;
        }
        receipt = receipts();
        require(pauses == 2 && gaveUp, "collected before it gave up once, " + state());
        // The same request as before both interruptions.
        require(receipt.size() == 1 && receipt.getFirst().request().equals(request) && receipt.getFirst().count() == needed
                && receipt.getFirst().guard().equals(guard.getUUID()) && hand == needed && step == Step.RELOAD,
                "wrong collection, " + receipt + ", " + state());
        once();
        freeze(SHORT);
    }

    /** After the world was opened again: load, walk back with one more interruption, patrol. */
    private static void finish(Step step) {
        once();
        require(step != Step.WALK, "second errand, " + state());
        if (pauses == 3) {
            if (step != Step.RETURN) return;
            full();
            require(!near(BELL, 3.5), "already at the bell, " + state());
            freeze(SHORT);
            return;
        }
        full();
        if (step == Step.RETURN) return;
        require(step == Step.PATROL, "not back on patrol, " + state());
        if (!arrived) {
            // A guard also gives up on a blocked way, so the step alone would not show that it arrived.
            require(near(BELL, 3.5), "gave up on the way back, " + state());
            arrived = true;
        }
        for (int corner = 0; corner < 4; corner++)
            if (near(BELL.offset(corner < 2 ? 3 : -3, 0, corner % 2 == 0 ? 3 : -3), 2)) corners.add(corner);
        if (corners.size() < 4) return;
        require(guard.onDuty(), "not on duty, " + state());
        leave();
    }

    /** Leaves only the guard's chunk loaded. One chunk further out Minecraft no longer gives access to the barrel. */
    private static void freeze(int ticks) {
        require(guard.chunkPosition().equals(HOME), "the guard is in another chunk, " + state());
        pause = ticks;
        level().getChunkSource().addRegionTicket(TICKET, HOME, NARROW, HOME);
        level().getChunkSource().removeRegionTicket(TICKET, STORE, WIDE, STORE);
        next(Stage.FREEZING);
    }

    /** The same guard is still in the world but does nothing, and nothing changes the barrel meanwhile. */
    private static void frozen() {
        require(!level().hasChunkAt(DEPOT), "something loaded the barrel, " + state());
        require(level().getEntity(guard.getUUID()) == guard && !guard.isRemoved(), "the guard was unloaded too, " + state());
        require(guard.tickCount == before.ticks(), "the guard acted without its surroundings, " + state());
        require(ItemStack.matches(guard.getMainHandItem(), before.gun()) && ItemStack.matches(guard.getOffhandItem(), before.hand())
                && guard.getPersistentData().getCompound(GuardGoal.GUARD).equals(before.duty()), "the guard changed, " + state());
        same(before.barrel());
        require(GuardGoal.ledger(store).save().equals(before.ledger()), "the record changed, " + state());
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
        if (opening == 1) frozen();
        else before = snapshot();
        once();
        int gun = rounds(before.gun()), hand = before.hand().getCount();
        require(guard.isAlive() && hand == (opening == 1 ? needed : 0) && gun == (opening == 1 ? 2 : needed + 2),
                "saved too late, " + state());
        // The owner still has the full stack, checked in every tick.
        LogUtils.getLogger().info("AF5 still opening={} gun={} hand={} barrel={} owner={} total={} withdrawals={} pauses={} corners={}",
                opening, gun, hand, count(store), stack, gun + hand + count(store) + stack, receipts().size(), pauses, corners.size());
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        // Also called after a crash. The record can be older than the exit, so the stage counts too.
        if (stage == Stage.CLOSING && before != null && before.opening() == opening) saved = opening;
    }

    private static Before snapshot() {
        var slots = new ArrayList<ItemStack>();
        for (int slot = 0; slot < store.getContainerSize(); slot++) slots.add(store.getItem(slot).copy());
        return new Before(opening, guard.tickCount, guard.position(), guard.getMainHandItem().copy(), guard.getOffhandItem().copy(),
                guard.getPersistentData().getCompound(GuardGoal.GUARD).copy(), slots, GuardGoal.ledger(store).save());
    }

    private static void same(List<ItemStack> slots) {
        for (int slot = 0; slot < store.getContainerSize(); slot++)
            require(ItemStack.matches(store.getItem(slot), slots.get(slot)),
                    "barrel slot " + slot + " holds " + store.getItem(slot) + " instead of " + slots.get(slot));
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
        int total = count(store) + count(player.getInventory())
                + rounds(guard.getMainHandItem()) + guard.getOffhandItem().getCount();
        require(total == 3 * stack + 2, "rounds lost or doubled, " + total + ", " + state());
        var area = new AABB(BELL).inflate(24);
        require(guard.isAlive() && level().getEntitiesOfClass(Responder.class, area).equals(List.of(guard))
                && level().getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "guard or items, " + state());
    }

    /** After the collection: one debit, one receipt that guard and depot agree on, and no block or hold. */
    private static void once() {
        require(count(store) == 2 * stack - needed && receipts().equals(receipt) && !blocked() && !reserved(),
                "barrel changed, " + receipts() + ", " + state());
        require(goal().duty().saved().equals(new Saved(null, receipt.getFirst().request(), false)),
                "another request, " + goal().duty().saved());
    }

    private static void full() {
        require(guard.getOffhandItem().isEmpty() && rounds(guard.getMainHandItem()) == needed + 2, "gun is not full, " + state());
    }

    private static List<GuardDepot.Entry> receipts() {
        return GuardGoal.ledger(store).save().stream().filter(GuardDepot.Entry::collected).toList();
    }

    /** Without the short block that GuardHold sets while the surroundings are loading. That one belongs to nobody. */
    private static boolean reserved() {
        return GuardGoal.ledger(store).save().stream().anyMatch(entry -> !entry.collected() && entry.guard().equals(guard.getUUID()));
    }

    private static boolean blocked() {
        return GuardGoal.ledger(store).save().stream().anyMatch(entry -> entry.until() == Long.MAX_VALUE);
    }

    private static GuardGoal goal() {
        var goals = guard.goalSelector.getAvailableGoals().stream().filter(goal -> goal.getGoal() instanceof GuardGoal).toList();
        require(goals.size() == 1, goals.size() + " assignments");
        return (GuardGoal) goals.getFirst().getGoal();
    }

    private static boolean near(BlockPos pos, double distance) {
        return pos.closerToCenterThan(guard.position(), distance);
    }

    private static double distance() {
        return guard.position().distanceTo(DEPOT.getBottomCenter());
    }

    private static ServerLevel level() {
        return running.overworld();
    }

    /** Loads the barrel's chunk, so never while it has to stay out of reach. */
    private static BarrelBlockEntity barrel() {
        if (level().getBlockEntity(DEPOT) instanceof BarrelBlockEntity barrel) return barrel;
        throw new IllegalStateException("AF5 still: no barrel");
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
        return "opening " + opening + ", pauses " + pauses + (guard == null ? ", no guard yet" : ", gun "
                + rounds(guard.getMainHandItem()) + ", hand " + guard.getOffhandItem().getCount() + ", guard at "
                + guard.blockPosition().toShortString() + " removed " + guard.getRemovalReason() + " ticks " + guard.tickCount)
                + ", steps " + steps + ", corners " + corners;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 still at " + stage + ": " + reason);
    }
}
