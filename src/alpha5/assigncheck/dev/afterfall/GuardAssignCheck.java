package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import dev.afterfall.GuardDuty.Step;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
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
 * The command /afterfall_guard itself, through the server's own dispatcher. Every refusal has to leave soldiers and barrels as
 * they are. One valid command has to assign the nearest fit soldier and nobody else. Then the world is left and opened again,
 * and that soldier, assigned by nothing but the command, has to fetch its rounds from that barrel.
 *
 * <p>All commands run within one tick, so nobody has moved in between. The guard trial is switched off from then until the
 * world is open again, so the bare assignment is what gets saved. Only for a hosted runner, in its own new world, without
 * keys, mouse or chat input and without a network.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardAssignCheck {
    private static final String WORLD = "guard-assign-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guard_assign", Comparator.comparingLong(ChunkPos::toLong));
    /** Neighbors, far from the owner. Only this check's ticket loads them. */
    private static final ChunkPos STORE = new ChunkPos(399, 400), HOME = new ChunkPos(400, 400), AWAY = new ChunkPos(450, 450);
    private static final BlockPos DEPOT = STORE.getBlockAt(15, -60, 5), BELL = HOME.getBlockAt(8, -60, 5);
    /** Near enough to the post, but not to a soldier south of it. */
    private static final BlockPos EDGE = BELL.north(11);
    /** Its soldier may stand next to the depot, but its post is 14 blocks away. */
    private static final BlockPos OTHER_BELL = DEPOT.west(14);
    private static final BlockPos CHEST = BELL.north();
    private static final int WIDE = 3;
    /** Ticks for one stage, then client ticks for all. */
    private static final int PATIENCE = 2400, CLIENT = 20 * 60 * 8;
    private static final int OPENINGS = 2;
    private static final String NEEDS = "Needs a barrel and a soldier on duty within 12 blocks", UNKNOWN = "command.unknown.command";

    private enum Stage { TITLE, GENERATING, LOADING, SUPPLY, PATROLLING, QUIT, CLOSING, REOPEN, CLOSED }

    /** @param result ran:n with the command's own result, failed for a refused argument, none if it was never started */
    private record Answer(String result, String text) {}

    private record Before(ItemStack gun, ItemStack hand, CompoundTag duty) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, saved;
    private static volatile boolean leaving;

    // Client thread
    private static int clientTicks;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static MinecraftServer running;
    private static int waited, needed, stack, checked, refusals;
    private static boolean held;
    private static BarrelBlockEntity store, edge;
    private static String caliber;
    private static ItemStack round;
    /** Everybody, and the one that the command has to choose. */
    private static List<Responder> people = List.of();
    private static Responder guard;
    /** What the valid command wrote, empty before it. */
    private static CompoundTag assignment = new CompoundTag();
    private static final Map<UUID, Before> before = new HashMap<>();
    private static UUID receipt;
    private static final Set<Integer> corners = new HashSet<>();

    private GuardAssignCheck() {}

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
                LogUtils.getLogger().info("AF5 assign opening world, number {}", opening);
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 assign: refused"); });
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
            LogUtils.getLogger().info("AF5 assign PASS refused, assigned, world reopened once, supplied");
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
            load(player);
            return;
        }
        balance();
        if (now == Stage.SUPPLY) {
            if (receipt == null || step() != Step.PATROL || !guard.getOffhandItem().isEmpty()) return;
            require(rounds(guard) == needed + 2 && count(store) == stack - needed, "wrong load, " + state());
            LogUtils.getLogger().info("AF5 assign supplied={} gun={} barrel={}", needed, rounds(guard), count(store));
            next(Stage.PATROLLING);
            return;
        }
        require(step() == Step.PATROL && guard.getOffhandItem().isEmpty(), "not on patrol, " + state());
        for (int corner = 0; corner < 4; corner++)
            if (BELL.offset(corner < 2 ? 3 : -3, 0, corner % 2 == 0 ? 3 : -3).closerToCenterThan(guard.position(), 2)) corners.add(corner);
        if (corners.size() == 4) leave();
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 assign stage={} opening={} after={}", to, opening, waited);
        waited = 0;
        stage = to;
    }

    private static void load(ServerPlayer player) {
        var chunks = level().getChunkSource();
        if (!held) {
            require(chunks.getChunkNow(STORE.x, STORE.z) == null && chunks.getChunkNow(HOME.x, HOME.z) == null,
                    "something else loaded the chunks");
            held = true;
            chunks.addRegionTicket(TICKET, STORE, WIDE, STORE);
        }
        // GuardHold blocks a depot for a moment while its surroundings are loading.
        for (int x = -2; x <= 2; x++)
            for (int z = -2; z <= 2; z++)
                if (!level().areEntitiesLoaded(ChunkPos.asLong(STORE.x + x, STORE.z + z))) return;
        if (!level().isPositionEntityTicking(BELL)) return;
        if (opening == 1) {
            commands(player);
            // Until the world is open again. Otherwise the guard would set out before the save.
            AfterfallConfig.ALPHA5_LOGISTICS.set(false);
            leave();
            return;
        }
        var back = new ArrayList<Responder>();
        for (var old : people) if (level().getEntity(old.getUUID()) instanceof Responder found) back.add(found);
        // They were saved in two chunks. Nobody can set out while the trial is off.
        if (back.size() < people.size()) return;
        returned(back);
        AfterfallConfig.ALPHA5_LOGISTICS.set(true);
        next(Stage.SUPPLY);
    }

    // Commands, all in one tick

    private static void commands(ServerPlayer player) {
        level().setBlockAndUpdate(BELL, Blocks.BELL.defaultBlockState());
        level().setBlockAndUpdate(OTHER_BELL, Blocks.BELL.defaultBlockState());
        level().setBlockAndUpdate(CHEST, Blocks.CHEST.defaultBlockState());
        var ammo = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId();
        caliber = ammo.toString();
        round = AmmoItemBuilder.create().setId(ammo).setCount(1).build().copy();
        stack = round.getMaxStackSize();
        store = stocked(DEPOT);
        edge = stocked(EDGE);

        refused("nobody", source(3), DEPOT, "ran:0", NEEDS);

        // All of them stand closer to the depot than the soldier that has to be chosen.
        var police = person(Responder.Role.POLICE, DEPOT.north(2), BELL);
        var stray = person(Responder.Role.SOLDIER, DEPOT.west(2), OTHER_BELL);
        var idle = person(Responder.Role.SOLDIER, DEPOT.south(2), null);
        require(police.onDuty() && stray.onDuty() && !idle.onDuty(), "wrong duties, fault of this check");
        refused("unfit", source(3), DEPOT, "ran:0", NEEDS);

        // The depot at the edge is 11 blocks from this soldier's post and 15 from the soldier.
        var farther = person(Responder.Role.SOLDIER, BELL.south(4), BELL);
        require(farther.onDuty(), "not on duty, fault of this check");
        refused("reach", source(3), EDGE, "ran:0", NEEDS);

        guard = person(Responder.Role.SOLDIER, BELL.west(3), BELL);
        var gun = GuardWeapon.of(guard).flatMap(weapon -> weapon.gun(guard)).orElse(null);
        require(guard.onDuty() && gun != null && gun.loaded() == 1, "no guard with a gun that TaCZ counts: " + gun);
        needed = gun.capacity() - gun.loaded();
        require(stack >= needed, "this gun does not suit the check: " + gun);

        // From here on a valid command would succeed.
        refused("chest", source(3), CHEST, "ran:0", NEEDS);
        refused("air", source(3), BELL.north(2), "ran:0", NEEDS);
        refused("outside", source(3), DEPOT.atY(level().getMaxBuildHeight() + 10), "failed", "argument.pos.outofworld");
        require(level().getChunkSource().getChunkNow(AWAY.x, AWAY.z) == null, "the far chunk is loaded, fault of this check");
        refused("unloaded", source(3), AWAY.getBlockAt(8, -60, 8), "failed", "argument.pos.unloaded");
        require(level().getChunkSource().getChunkNow(AWAY.x, AWAY.z) == null, "the command loaded a chunk");
        refused("level2", source(2), DEPOT, "none", UNKNOWN);
        // The player's own source with its own permissions. Only the answer comes here instead of the chat.
        refused("owner", player.createCommandSourceStack(), DEPOT, "none", UNKNOWN);
        AfterfallConfig.ALPHA5_LOGISTICS.set(false);
        refused("off", source(4), DEPOT, "none", UNKNOWN);
        AfterfallConfig.ALPHA5_LOGISTICS.set(true);

        var answer = run(source(3), DEPOT);
        require(answer.equals(new Answer("ran:1", "Guard assigned to depot " + DEPOT.toShortString())), "not accepted, " + answer);
        assignment = duty(guard).copy();
        // Exactly the depot, without a request, a receipt or a hold.
        require(assignment.size() == 2 && assignment.getLong("depot") == DEPOT.asLong() && assignment.contains("held")
                && !assignment.getBoolean("held"), "wrong assignment " + assignment + ", " + state());
        untouched();
        LogUtils.getLogger().info("AF5 assign accepted soldiers={} assigned={} nearest={}",
                people.stream().filter(person -> person.role == Responder.Role.SOLDIER).count(),
                people.stream().filter(person -> !duty(person).isEmpty()).count(), !duty(guard).isEmpty());

        // A refusal does not take the assignment back either.
        refused("chest-again", source(3), CHEST, "ran:0", NEEDS);
        refused("level2-again", source(2), DEPOT, "none", UNKNOWN);
    }

    private static CommandSourceStack source(int permission) {
        return running.createCommandSourceStack().withPermission(permission);
    }

    /** The way every command of the console or a player takes, without anybody typing it. */
    private static Answer run(CommandSourceStack source, BlockPos pos) {
        var said = new ArrayList<Component>();
        var results = new ArrayList<String>();
        var listener = new CommandSource() {
            @Override public void sendSystemMessage(Component message) { said.add(message); }
            @Override public boolean acceptsSuccess() { return true; }
            @Override public boolean acceptsFailure() { return true; }
            @Override public boolean shouldInformAdmins() { return false; }
        };
        running.getCommands().performPrefixedCommand(
                source.withSource(listener).withCallback((success, result) -> results.add(success ? "ran:" + result : "failed")),
                "afterfall_guard " + pos.getX() + " " + pos.getY() + " " + pos.getZ());
        require(results.size() < 2, "more than one result, " + results);
        return new Answer(results.isEmpty() ? "none" : results.getFirst(), said.isEmpty() ? "" : text(said.getFirst()));
    }

    /** Minecraft puts a failure into an empty red text. Keys do not depend on the language. */
    private static String text(Component message) {
        var inner = message.getSiblings().isEmpty() ? message : message.getSiblings().getFirst();
        return inner.getContents() instanceof TranslatableContents words ? words.getKey() : inner.getString();
    }

    private static void refused(String name, CommandSourceStack source, BlockPos pos, String result, String text) {
        var answer = run(source, pos);
        require(answer.equals(new Answer(result, text)), "wrong answer for " + name + ", " + answer);
        untouched();
        refusals++;
        LogUtils.getLogger().info("AF5 assign refused={} result={} text={}", name, answer.result(), answer.text());
    }

    /** Only the guard has an assignment, and only the one from the valid command. Neither barrel has moved or promised a round. */
    private static void untouched() {
        for (var person : people) assigned(person);
        for (var barrel : List.of(store, edge))
            require(count(barrel) == stack && GuardGoal.ledger(barrel).save().isEmpty(), "a barrel changed, " + state());
    }

    private static void assigned(Responder person) {
        var wanted = person == guard ? assignment : new CompoundTag();
        require(duty(person).equals(wanted) && goals(person).size() == (wanted.isEmpty() ? 0 : 1),
                "wrong assignment of " + person + ", " + duty(person) + " instead of " + wanted + ", goals " + goals(person).size());
    }

    private static BarrelBlockEntity stocked(BlockPos pos) {
        level().setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
        var barrel = barrel(pos);
        barrel.setItem(0, round.copyWithCount(stack));
        return barrel;
    }

    /** @param bell null for a soldier that was never stationed */
    private static Responder person(Responder.Role role, BlockPos at, BlockPos bell) {
        var person = role.type.get().create(level());
        person.moveTo(at.getBottomCenter());
        if (bell != null) person.station(bell);
        // Every soldier has the same nearly empty gun, so the wrong one would set out too.
        if (role == Responder.Role.SOLDIER) person.setItemSlot(EquipmentSlot.MAINHAND,
                GunItemBuilder.create().setId(GUN).setAmmoCount(1).setAmmoInBarrel(true).build());
        require(level().addFreshEntity(person), "not added, " + person);
        var all = new ArrayList<>(people);
        all.add(person);
        people = List.copyOf(all);
        require(level().getEntitiesOfClass(Responder.class, new AABB(BELL).inflate(32)).size() == people.size(), "not found, fault of this check");
        return person;
    }

    // After the world was opened again

    /** What came back, while the trial is still off. */
    private static void returned(List<Responder> back) {
        require(!AfterfallConfig.ALPHA5_LOGISTICS.get(), "the trial is on already, fault of this check");
        var chosen = guard.getUUID();
        for (int i = 0; i < back.size(); i++) {
            var person = back.get(i);
            var was = before.get(person.getUUID());
            require(person != people.get(i), "still the old " + person);
            require(ItemStack.matches(person.getMainHandItem(), was.gun()) && ItemStack.matches(person.getOffhandItem(), was.hand())
                    && duty(person).equals(was.duty()), "came back changed, " + person + ", " + duty(person));
            if (person.getUUID().equals(chosen)) guard = person;
        }
        people = List.copyOf(back);
        var old = store;
        store = barrel(DEPOT);
        edge = barrel(EDGE);
        require(store != old && guard.assignedTo(BELL) && guard.onDuty(), "still the old barrel, or not on duty");
        // GuardTrial has to restore the goal itself. This check never attaches one.
        untouched();
        LogUtils.getLogger().info("AF5 assign restored people={} assigned={}", people.size(),
                people.stream().filter(person -> !duty(person).isEmpty()).count());
    }

    /** Every tick after that: only the assigned soldier gets rounds, only from its barrel, and only once. */
    private static void balance() {
        require(barrel(DEPOT) == store && barrel(EDGE) == edge, "another barrel");
        int now = count(store) + rounds(guard) + guard.getOffhandItem().getCount();
        require(now == stack + 2, stack + 2 + " rounds became " + now + ", " + state());
        require(count(edge) == stack && GuardGoal.ledger(edge).save().isEmpty(), "the other barrel changed, " + state());
        for (var person : people) {
            require(person.isAlive(), "lost " + person);
            if (person == guard) continue;
            assigned(person);
            require(ItemStack.matches(person.getMainHandItem(), before.get(person.getUUID()).gun()) && person.getOffhandItem().isEmpty(),
                    "somebody else got rounds, " + person);
        }
        require(level().getEntitiesOfClass(ItemEntity.class, new AABB(BELL).inflate(32)).isEmpty(), "rounds on the ground");
        var duty = goal().duty().saved();
        require(duty(guard).getLong("depot") == DEPOT.asLong() && !duty.held(), "another depot, or held, " + state());
        var entries = GuardGoal.ledger(store).save();
        require(entries.stream().noneMatch(entry -> entry.until() == Long.MAX_VALUE), "depot is blocked");
        for (var entry : entries) {
            if (!entry.collected()) continue;
            require((receipt == null || receipt.equals(entry.request())) && entry.guard().equals(guard.getUUID())
                    && entry.request().equals(duty.last()) && entry.count() == needed, "wrong withdrawal, " + entry);
            receipt = entry.request();
        }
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
        if (opening == 1) {
            untouched();
            for (var person : people) before.put(person.getUUID(), new Before(person.getMainHandItem().copy(),
                    person.getOffhandItem().copy(), duty(person).copy()));
        } else {
            balance();
        }
        checked = opening;
        LogUtils.getLogger().info("AF5 assign opening={} refusals={} gun={} hand={} barrel={} other={} withdrawals={} corners={}", opening,
                refusals, rounds(guard), guard.getOffhandItem().getCount(), count(store), count(edge), receipt == null ? 0 : 1, corners.size());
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

    /** Empty for a soldier without an assignment. */
    private static CompoundTag duty(Responder person) {
        return person.getPersistentData().getCompound(GuardGoal.GUARD);
    }

    private static List<GuardGoal> goals(Responder person) {
        var goals = new ArrayList<GuardGoal>();
        for (var entry : person.goalSelector.getAvailableGoals()) if (entry.getGoal() instanceof GuardGoal goal) goals.add(goal);
        return goals;
    }

    private static GuardGoal goal() {
        var goals = goals(guard);
        require(goals.size() == 1, goals.size() + " assignments");
        return goals.getFirst();
    }

    private static Step step() {
        return goal().duty().step();
    }

    private static ServerLevel level() {
        return running.overworld();
    }

    private static BarrelBlockEntity barrel(BlockPos pos) {
        if (level().getBlockEntity(pos) instanceof BarrelBlockEntity barrel) return barrel;
        throw new IllegalStateException("AF5 assign: no barrel at " + pos);
    }

    private static int count(BarrelBlockEntity barrel) {
        int count = 0;
        for (int slot = 0; slot < barrel.getContainerSize(); slot++) {
            var item = barrel.getItem(slot);
            if (GuardWeapon.KNOWN.stream().anyMatch(weapon -> weapon.ammo(item).equals(caliber))) count += item.getCount();
        }
        return count;
    }

    /** Magazine and chamber. */
    private static int rounds(Responder person) {
        var item = person.getMainHandItem();
        return item.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(item) + (type.hasBulletInBarrel(item) ? 1 : 0) : -1;
    }

    private static String state() {
        return "opening " + opening + ", refusals " + refusals + (guard == null ? ", no guard yet" : ", gun " + rounds(guard)
                + ", hand " + guard.getOffhandItem().getCount() + ", duty " + duty(guard) + ", goals " + goals(guard).size()
                + ", guard at " + guard.blockPosition().toShortString()) + ", receipt " + receipt + ", corners " + corners;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 assign at " + stage + ": " + reason);
    }
}
