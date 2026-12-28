package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import dev.afterfall.GuardDuty.Saved;
import dev.afterfall.GuardDuty.Step;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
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
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Interrupts a guard's own TaCZ reload in a single-player world, each time in another way. First only the guard is unloaded,
 * while its barrel in the next chunk stays, and the world is left while the guard is away. Then the world is left in the
 * middle of the reload, then right after TaCZ has filled the gun. At the end the guard has to patrol with a full gun.
 *
 * <p>Only for a hosted runner, in its own new world, without keys or mouse and without a network. Guard and barrel are far
 * from the owner, so only this check's tickets load them.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardAwayCheck {
    private static final String WORLD = "guard-away-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guard_away", Comparator.comparingLong(ChunkPos::toLong));
    /** Neighbors. The guard comes from its own chunk and reaches the barrel without leaving it. */
    private static final ChunkPos STORE = new ChunkPos(399, 400), HOME = new ChunkPos(400, 400);
    private static final BlockPos DEPOT = STORE.getBlockAt(15, -60, 5), BELL = HOME.getBlockAt(8, -60, 5);
    /** Distance of a ticket on the barrel's chunk. The near one loads that chunk only, the wide one all that GuardHold asks for. */
    private static final int NEAR = 0, WIDE = 3;
    private static final int OPENINGS = 4;
    /** Ticks inside a reload before it is interrupted, ticks without the guard, ticks for one stage, client ticks for all. */
    private static final int DEEP = 10, ALONE = 100, PATIENCE = 2000, CLIENT = 20 * 60 * 10;

    private enum Stage { TITLE, GENERATING, LOADING, WORKING, UNLOADING, AWAY, QUIT, CLOSING, REOPEN, CLOSED }

    /** What was saved last. For an unloaded guard this is its state when it was unloaded. */
    private record Before(int opening, Vec3 position, ItemStack gun, ItemStack hand, CompoundTag duty, List<ItemStack> barrel) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, saved;
    private static volatile boolean leaving;

    // Client thread
    private static int clientTicks;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static MinecraftServer running;
    private static int waited, stack, needed, reloading;
    private static boolean held, finishing;
    private static UUID owner;
    private static Responder guard;
    private static BarrelBlockEntity store;
    private static String caliber;
    private static List<GuardDepot.Entry> receipt;
    private static Before before;
    private static final List<Step> steps = new ArrayList<>();
    private static final Set<Integer> corners = new HashSet<>();

    private GuardAwayCheck() {}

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
                LogUtils.getLogger().info("AF5 away opening world, number {}", opening);
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 away: refused"); });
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
            LogUtils.getLogger().info("AF5 away PASS reload interrupted by an unload and three exits");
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
        if (server.isDedicatedServer() || now.compareTo(Stage.GENERATING) < 0 || now.compareTo(Stage.AWAY) > 0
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
            case UNLOADING -> {
                alone();
                if (guard.getRemovalReason() != Entity.RemovalReason.UNLOADED_TO_CHUNK
                        || level().areEntitiesLoaded(HOME.toLong())) return;
                // Otherwise the save would not show an interrupted reload.
                require(guard.getOffhandItem().getCount() == needed && rounds(guard.getMainHandItem()) == 2,
                        "unloaded too late, " + state());
                before = snapshot();
                next(Stage.AWAY);
            }
            case AWAY -> {
                away();
                if (waited >= ALONE) leave();
            }
            default -> { }
        }
    }

    private static void start(MinecraftServer server) {
        running = server;
        held = false;
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 away stage={} opening={} after={}", to, opening, waited);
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
            chunks.addRegionTicket(TICKET, STORE, NEAR, STORE);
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
        require(guard.role == Responder.Role.SOLDIER && guard.assignedTo(BELL) && guard.getRestrictCenter().equals(BELL),
                "guard lost its post, " + state());
        require(guard.position().distanceTo(before.position()) < 1.5, "guard is not where it was, " + before.position() + ", " + state());
        require(ItemStack.matches(guard.getOffhandItem(), before.hand()) && ItemStack.matches(guard.getMainHandItem(), before.gun()),
                "guard has other rounds or another gun, " + state());
        require(guard.getPersistentData().getCompound(GuardGoal.GUARD).equals(before.duty()), "another assignment");
        for (int slot = 0; slot < store.getContainerSize(); slot++)
            require(ItemStack.matches(store.getItem(slot), before.barrel().get(slot)),
                    "barrel slot " + slot + " holds " + store.getItem(slot) + " instead of " + before.barrel().get(slot));
    }

    private static void work(ServerPlayer player) {
        balance(player);
        track();
        // A few ticks, so that TaCZ has set its own state after loading.
        boolean busy = guard.tickCount > 5 && IGunOperator.fromLivingEntity(guard).getSynReloadState().getStateType().isReloading();
        if (busy) reloading++;
        int hand = guard.getOffhandItem().getCount(), gun = rounds(guard.getMainHandItem());
        if (receipt == null) {
            if (hand == 0) return;
            receipt = receipts();
            require(receipt.size() == 1 && receipt.getFirst().guard().equals(guard.getUUID())
                    && receipt.getFirst().count() == needed && hand == needed, "wrong collection, " + receipt + ", " + state());
        }
        once();
        require(!steps.contains(Step.COVER) && (opening == 1 || !steps.contains(Step.WALK)), "second errand, " + state());
        switch (opening) {
            case 1, 2 -> {
                require(hand == needed && gun == 2, "TaCZ filled the gun before the interruption, " + state());
                if (reloading < DEEP) return;
                require(guard.chunkPosition().equals(HOME), "the guard is in another chunk, " + state());
                if (opening == 2) {
                    leave();
                    return;
                }
                level().getChunkSource().removeRegionTicket(TICKET, STORE, WIDE, STORE);
                next(Stage.UNLOADING);
            }
            case 3 -> {
                if (hand > 0) return;
                require(gun == needed + 2 && reloading > 0, "gun is not full, " + state());
                finishing = busy;
                leave();
            }
            default -> {
                require(steps.equals(List.of(Step.PATROL)) && hand == 0 && gun == needed + 2 && reloading == 0,
                        "not only a patrol, " + state());
                for (int corner = 0; corner < 4; corner++)
                    if (near(BELL.offset(corner < 2 ? 3 : -3, 0, corner % 2 == 0 ? 3 : -3))) corners.add(corner);
                if (corners.size() < 4) return;
                require(guard.onDuty(), "not on duty, " + state());
                leave();
            }
        }
    }

    /** The barrel while its guard is being unloaded or away. Looks at nothing in the guard's chunk, which would load it. */
    private static void alone() {
        require(barrel() == store && !store.isRemoved(), "the barrel was unloaded too");
        require(count(store) == 2 * stack - needed && receipts().equals(receipt) && !blocked(), "barrel changed, " + receipts());
    }

    private static void away() {
        alone();
        require(level().getEntity(guard.getUUID()) == null && !level().areEntitiesLoaded(HOME.toLong()), "the guard came back too early");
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
        boolean unloaded = opening == 1;
        if (unloaded) {
            away();
        } else {
            require(guard.isAlive() && !guard.isRemoved(), "the guard is gone, " + state());
            once();
            before = snapshot();
        }
        int gun = rounds(before.gun()), hand = before.hand().getCount();
        require(hand == (opening <= 2 ? needed : 0) && gun == (opening <= 2 ? 2 : needed + 2), "saved too late, " + state());
        // The owner still has the full stack, checked in every tick.
        LogUtils.getLogger().info("AF5 away opening={} guard={} gun={} hand={} barrel={} owner={} total={} withdrawals={} "
                        + "reloadTicks={} finishing={} corners={}", opening, unloaded ? "unloaded" : "loaded", gun, hand, count(store),
                stack, gun + hand + count(store) + stack, receipts().size(), reloading, opening == 3 && finishing, corners.size());
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        // Also called after a crash. In the first opening the record is older than the exit, so the stage counts too.
        if (stage == Stage.CLOSING && before != null && before.opening() == opening) saved = opening;
    }

    private static Before snapshot() {
        var slots = new ArrayList<ItemStack>();
        for (int slot = 0; slot < store.getContainerSize(); slot++) slots.add(store.getItem(slot).copy());
        return new Before(opening, guard.position(), guard.getMainHandItem().copy(), guard.getOffhandItem().copy(),
                guard.getPersistentData().getCompound(GuardGoal.GUARD).copy(), slots);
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
        require(count(barrel()) == 2 * stack - needed && receipts().equals(receipt) && !blocked(),
                "barrel changed, " + receipts() + ", " + state());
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

    private static void track() {
        var step = goal().duty().step();
        if (steps.getLast() == step) return;
        steps.add(step);
        LogUtils.getLogger().info("AF5 away step={} after={} {}", step, waited, state());
    }

    /** GuardTrial has to restore the assignment itself. This check attaches it only once, in the first opening. */
    private static GuardGoal goal() {
        var goals = guard.goalSelector.getAvailableGoals().stream().filter(goal -> goal.getGoal() instanceof GuardGoal).toList();
        require(goals.size() == 1, goals.size() + " assignments");
        return (GuardGoal) goals.getFirst().getGoal();
    }

    private static boolean near(BlockPos pos) {
        return pos.closerToCenterThan(guard.position(), 2);
    }

    private static ServerLevel level() {
        return running.overworld();
    }

    private static BarrelBlockEntity barrel() {
        if (level().getBlockEntity(DEPOT) instanceof BarrelBlockEntity barrel) return barrel;
        throw new IllegalStateException("AF5 away: no barrel");
    }

    private static int count(Container container) {
        int count = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            var stack = container.getItem(slot);
            if (GuardWeapon.KNOWN.stream().anyMatch(weapon -> weapon.ammo(stack).equals(caliber))) count += stack.getCount();
        }
        return count;
    }

    /** Magazine and chamber. */
    private static int rounds(ItemStack stack) {
        return stack.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : -1;
    }

    private static String state() {
        return "opening " + opening + (guard == null ? ", no guard yet" : ", gun " + rounds(guard.getMainHandItem()) + ", hand "
                + guard.getOffhandItem().getCount() + ", guard at " + guard.blockPosition().toShortString() + " removed "
                + guard.getRemovalReason()) + ", steps " + steps + ", reloading " + reloading + ", corners " + corners;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 away at " + stage + ": " + reason);
    }
}
