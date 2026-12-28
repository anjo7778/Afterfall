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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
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
 * Leaves a single-player world in the ordinary way and opens it again, twice. The first time the guard has just taken its
 * rounds and still holds them, the second time it patrols with a full gun. After each opening the same guard has to go on
 * without taking anything more, and the owner has to have every item back.
 *
 * <p>Only for a hosted runner. It creates its own world in a new folder, uses no keys or mouse and opens nothing to a
 * network. The guard is assigned normally, so nothing about its receipt is made up.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardReopenCheck {
    private static final String WORLD = "guard-reopen-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final int OPENINGS = 3;
    /** Ticks for one stage. ACTING is a reload, a way back and four corners. The last one counts ticks of the client. */
    private static final int COLLECT = 1000, RETURN = 1200, ACT = 2000, CLIENT = 20 * 60 * 10;

    private enum Stage { TITLE, GENERATING, COLLECTING, QUIT, CLOSING, REOPEN, RETURNING, ACTING, CLOSED }

    /** What the server had in the moment before it saved for the last time. */
    private record Before(int opening, UUID guard, Vec3 position, ItemStack hand, int gun, CompoundTag duty, List<ItemStack> barrel) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, saved;
    private static volatile boolean leaving, shown;
    private static volatile List<ItemStack> belongings = List.of();

    // Client thread
    private static int clientTicks;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static MinecraftServer running;
    private static int waited, stack, needed, reloading;
    private static BlockPos bell, depot;
    private static Vec3 ownerAt;
    private static UUID owner;
    private static Responder guard;
    private static String caliber;
    private static List<GuardDepot.Entry> receipt;
    private static Before before;
    private static final List<Step> steps = new ArrayList<>();
    private static final Set<Integer> corners = new HashSet<>();

    private GuardReopenCheck() {}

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
                shown = false;
                opening++;
                stage = Stage.RETURNING;
                LogUtils.getLogger().info("AF5 reopen opening world, number {}", opening);
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 reopen: refused"); });
            }
            case RETURNING, ACTING -> {
                // The client only knows what the reopened server sent.
                if (mc.player != null && mc.player.tickCount > 20 && difference(mc.player.getInventory()) == null) shown = true;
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
            LogUtils.getLogger().info("AF5 reopen PASS world saved and reopened twice");
            mc.stop();
            return;
        }
        mc.setScreen(new TitleScreen());
        // Only now, because the client keeps running while it waits for the server.
        stage = Stage.REOPEN;
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer()) return;
        var players = server.getPlayerList().getPlayers();
        var player = players.isEmpty() ? null : players.getFirst();
        switch (stage) {
            case GENERATING -> {
                if (player != null && player.tickCount >= 100) build(player);
            }
            case COLLECTING -> {
                patience(COLLECT);
                collect(player);
            }
            // From the first tick on, because the guard may move before its owner has joined.
            case RETURNING -> {
                patience(RETURN);
                if (!(server.overworld().getEntity(before.guard()) instanceof Responder back)) return;
                returned(server, back);
                next(Stage.ACTING);
                act(player);
            }
            case ACTING -> {
                patience(ACT);
                act(player);
            }
            default -> { }
        }
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 reopen stage={} opening={} after={}", to, opening, waited);
        waited = 0;
        stage = to;
    }

    private static void patience(int limit) {
        require(++waited < limit, "stuck, " + state());
    }

    private static void build(ServerPlayer player) {
        var level = player.serverLevel();
        running = player.server;
        owner(player);
        var home = player.blockPosition();
        depot = home.west(2);
        // Far enough that the guard has to walk there and back.
        bell = depot.offset(-6, 0, -6);
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        level.setBlockAndUpdate(depot, Blocks.BARREL.defaultBlockState());
        var barrel = barrel();
        var ammo = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId();
        caliber = ammo.toString();
        require(count(player.getInventory()) == 0, "the owner already has such rounds");
        var round = AmmoItemBuilder.create().setId(ammo).setCount(1).build().copy();
        stack = round.getMaxStackSize();
        // More than one full stack stays, so a second withdrawal would find enough.
        for (int slot = 0; slot < 2; slot++) barrel.setItem(slot, round.copyWithCount(stack));

        var helmet = new ItemStack(Items.IRON_HELMET);
        helmet.setDamageValue(17);
        helmet.set(DataComponents.CUSTOM_NAME, Component.literal("Owner's helmet"));
        player.setItemSlot(EquipmentSlot.HEAD, helmet);
        player.getInventory().setItem(9, round.copyWithCount(stack));

        guard = Responder.Role.SOLDIER.type.get().create(level);
        guard.moveTo(bell.south(2).getBottomCenter());
        guard.station(bell);
        guard.setItemSlot(EquipmentSlot.MAINHAND, GunItemBuilder.create().setId(GUN).setAmmoCount(1).setAmmoInBarrel(true).build());
        require(level.addFreshEntity(guard) && guard.onDuty(), "no guard on duty");
        var gun = GuardWeapon.of(guard).flatMap(weapon -> weapon.gun(guard)).orElse(null);
        require(gun != null && gun.loaded() == 1, "TaCZ does not count this guard's rounds: " + gun);
        needed = gun.capacity() - gun.loaded();
        require(needed > 1 && needed < stack, "this gun does not suit the check: " + gun);
        GuardGoal.assign(guard, barrel);
        steps.add(Step.PATROL);
        next(Stage.COLLECTING);
    }

    /** The guard's own errand, up to the moment when it holds the rounds and has not loaded one. */
    private static void collect(ServerPlayer player) {
        require(player != null, "the owner left");
        balance(player);
        track();
        int hand = guard.getOffhandItem().getCount();
        if (hand == 0) return;
        receipt = receipts();
        require(receipt.size() == 1 && receipt.getFirst().guard().equals(guard.getUUID()) && receipt.getFirst().count() == needed
                && hand == needed, "wrong collection, " + receipt + ", " + state());
        require(steps.equals(List.of(Step.PATROL, Step.WALK, Step.RELOAD)) && near(depot, 2.2) && !near(bell, 6),
                "collected without going there, " + state());
        once();
        leave(player);
    }

    /** What came back with the world, before the guard could do more than its first steps. */
    private static void returned(MinecraftServer server, Responder back) {
        require(server != running && back != guard, "still the old world");
        require(server.isSingleplayer() && !server.isPublished(), "not a closed single-player world");
        running = server;
        guard = back;
        steps.clear();
        corners.clear();
        reloading = 0;
        steps.add(Step.PATROL);
        require(guard.role == Responder.Role.SOLDIER && guard.assignedTo(bell) && guard.getRestrictCenter().equals(bell)
                && guard.getRestrictRadius() == 5, "guard lost its post, " + state());
        require(guard.position().distanceTo(before.position()) < 1.5, "guard is not where it was, " + before.position() + ", " + state());
        require(ItemStack.matches(guard.getOffhandItem(), before.hand()) && rounds(guard.getMainHandItem()) == before.gun(),
                "guard has other rounds, " + state());
        require(((AbstractGunItem) guard.getMainHandItem().getItem()).getGunId(guard.getMainHandItem()).equals(GUN), "another gun");
        require(before.duty().equals(guard.getPersistentData().getCompound(GuardGoal.GUARD)), "another assignment");
        var barrel = barrel();
        for (int slot = 0; slot < barrel.getContainerSize(); slot++)
            require(ItemStack.matches(barrel.getItem(slot), before.barrel().get(slot)),
                    "barrel slot " + slot + " holds " + barrel.getItem(slot) + " instead of " + before.barrel().get(slot));
    }

    private static void act(ServerPlayer player) {
        balance(player);
        once();
        track();
        require(!steps.contains(Step.WALK) && !steps.contains(Step.COVER), "second errand, " + state());
        if (player != null) {
            owner(player);
            var difference = difference(player.getInventory());
            require(difference == null, "owner: " + difference);
            require(player.position().distanceTo(ownerAt) < 1.5, "the owner is not where it was, " + player.position());
        }
        if (IGunOperator.fromLivingEntity(guard).getSynReloadState().getStateType().isReloading()) reloading++;

        // The second opening starts with the rounds in the hand, the third with a full gun.
        var expected = opening == 2 ? List.of(Step.PATROL, Step.RELOAD, Step.RETURN, Step.PATROL) : List.of(Step.PATROL);
        if (steps.size() < expected.size()) return;
        require(steps.equals(expected), "wrong errand, " + state());
        require(rounds(guard.getMainHandItem()) == needed + 2 && guard.getOffhandItem().isEmpty(), "gun is not full, " + state());
        require(reloading > 0 == (opening == 2), "wrong number of reloads by TaCZ, " + state());
        if (opening == 2 && corners.isEmpty()) {
            // A guard also gives up on a blocked way, so the step alone would not show that it arrived.
            require(near(bell, 3.5), "gave up on the way back, " + state());
            corners.add(-1);
        }
        for (int corner = 0; corner < 4; corner++)
            if (near(bell.offset(corner < 2 ? 3 : -3, 0, corner % 2 == 0 ? 3 : -3), 2)) corners.add(corner);
        if (visited() < 4 || !shown || player == null) return;
        require(guard.onDuty(), "not on duty, " + state());
        leave(player);
    }

    /** Waits for the client to leave. Otherwise the guard would go on, and a slow runner could miss the moment. */
    private static void leave(ServerPlayer player) {
        var items = new ArrayList<ItemStack>();
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++)
            items.add(player.getInventory().getItem(slot).copy());
        belongings = List.copyOf(items);
        owner = player.getUUID();
        ownerAt = player.position();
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
        boolean collected = opening == 1;
        require(guard.getOffhandItem().getCount() == (collected ? needed : 0)
                && rounds(guard.getMainHandItem()) == (collected ? 2 : needed + 2), "saved too late, " + state());
        var barrel = barrel();
        var slots = new ArrayList<ItemStack>();
        for (int slot = 0; slot < barrel.getContainerSize(); slot++) slots.add(barrel.getItem(slot).copy());
        before = new Before(opening, guard.getUUID(), guard.position(), guard.getOffhandItem().copy(),
                rounds(guard.getMainHandItem()), guard.getPersistentData().getCompound(GuardGoal.GUARD).copy(), slots);
        int held = belongings.stream().mapToInt(GuardReopenCheck::loose).sum();
        LogUtils.getLogger().info("AF5 reopen opening={} gun={} hand={} barrel={} owner={} total={} withdrawals={} reloadTicks={} corners={}",
                opening, before.gun(), before.hand().getCount(), count(barrel), held,
                before.gun() + before.hand().getCount() + count(barrel) + held, receipts().size(), reloading, visited());
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        // Also called after a crash. Then there is no record for this opening.
        if (before != null && before.opening() == opening) saved = opening;
    }

    private static void owner(ServerPlayer player) {
        var server = player.server;
        require(server.isSingleplayer() && !server.isPublished() && server.isSingleplayerOwner(player.getGameProfile())
                && player.connection.getConnection().isMemoryConnection() && server.getPlayerList().getPlayerCount() == 1
                && !player.hasPermissions(1) && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && (owner == null || owner.equals(player.getUUID())),
                "not the same owner of a closed survival world without cheats");
    }

    /** Barrel, owner and guard together, nothing on the ground, and still only this one guard. */
    private static void balance(ServerPlayer player) {
        // Until the owner has joined again, only the rest can be counted.
        int total = count(barrel()) + (player == null ? stack : count(player.getInventory()))
                + rounds(guard.getMainHandItem()) + guard.getOffhandItem().getCount();
        require(total == 3 * stack + 2, "rounds lost or doubled, " + total + ", " + state());
        var area = new AABB(bell).inflate(24);
        require(guard.isAlive() && level().getEntitiesOfClass(Responder.class, area).equals(List.of(guard))
                && level().getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "guard or items, " + state());
    }

    /** After the collection: one debit, one receipt that guard and depot agree on, and no block or hold. */
    private static void once() {
        require(count(barrel()) == 2 * stack - needed && receipts().equals(receipt), "barrel changed, " + receipts() + ", " + state());
        require(goal().duty().saved().equals(new Saved(null, receipt.getFirst().request(), false)),
                "another request, " + goal().duty().saved());
        require(GuardGoal.ledger(barrel()).save().stream().noneMatch(entry -> entry.until() == Long.MAX_VALUE), "depot is blocked");
    }

    /** Without the short block that GuardHold sets while the surroundings are loading. */
    private static List<GuardDepot.Entry> receipts() {
        return GuardGoal.ledger(barrel()).save().stream().filter(GuardDepot.Entry::collected).toList();
    }

    private static void track() {
        var step = goal().duty().step();
        if (steps.getLast() == step) return;
        steps.add(step);
        LogUtils.getLogger().info("AF5 reopen step={} after={} {}", step, waited, state());
    }

    private static GuardGoal goal() {
        var goals = guard.goalSelector.getAvailableGoals().stream().filter(goal -> goal.getGoal() instanceof GuardGoal).toList();
        require(goals.size() == 1, goals.size() + " assignments");
        return (GuardGoal) goals.getFirst().getGoal();
    }

    private static int visited() {
        return (int) corners.stream().filter(corner -> corner >= 0).count();
    }

    private static boolean near(BlockPos pos, double distance) {
        return pos.closerToCenterThan(guard.position(), distance);
    }

    private static ServerLevel level() {
        return running.overworld();
    }

    private static BarrelBlockEntity barrel() {
        if (level().getBlockEntity(depot) instanceof BarrelBlockEntity barrel) return barrel;
        throw new IllegalStateException("AF5 reopen: no barrel");
    }

    /** The first slot that differs from what the owner had when leaving, or null. */
    private static String difference(Container inventory) {
        var expected = belongings;
        for (int slot = 0; slot < expected.size(); slot++)
            if (!ItemStack.matches(inventory.getItem(slot), expected.get(slot)))
                return "slot " + slot + " holds " + inventory.getItem(slot) + " instead of " + expected.get(slot);
        return null;
    }

    private static int count(Container store) {
        int count = 0;
        for (int slot = 0; slot < store.getContainerSize(); slot++) count += loose(store.getItem(slot));
        return count;
    }

    private static int loose(ItemStack stack) {
        return GuardWeapon.KNOWN.stream().anyMatch(weapon -> weapon.ammo(stack).equals(caliber)) ? stack.getCount() : 0;
    }

    /** Magazine and chamber. */
    private static int rounds(ItemStack stack) {
        return stack.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : -1;
    }

    private static String state() {
        return "opening " + opening + ", gun " + (guard == null ? null : rounds(guard.getMainHandItem()) + ", hand "
                + guard.getOffhandItem().getCount() + ", guard at " + guard.blockPosition().toShortString())
                + ", steps " + steps + ", reloading " + reloading + ", corners " + corners + ", client inventory " + shown;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 reopen at " + stage + ": " + reason);
    }
}
