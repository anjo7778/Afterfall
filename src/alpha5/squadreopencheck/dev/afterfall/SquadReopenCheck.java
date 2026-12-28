package dev.afterfall;

import static dev.afterfall.SquadSupply.Status.*;

import com.mojang.logging.LogUtils;
import dev.afterfall.SquadSupply.Refill;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.item.component.ItemContainerContents;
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
 * Squad supply in a single-player world, interrupted by two chunk unloads and two orderly exits. Each time the work is at
 * another point: a refill that is one round short, a used magazine lying on the bench, everything finished. Every barrel,
 * soldier and owner slot has to come back exactly, and repeating the last steps may not move anything.
 *
 * <p>The single-player form of the squad trial, without its dedicated server. Bricks stand in for magazines. The two
 * calibers are arrows that differ only in their data. Only for a hosted runner, in its own new world, without keys or mouse.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class SquadReopenCheck {
    private static final String WORLD = "squad-reopen-" + UUID.randomUUID();
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_squad_reopen", Comparator.comparingLong(ChunkPos::toLong));
    /** Far from the owner, so that only the ticket loads it. */
    private static final ChunkPos CHUNK = new ChunkPos(400, 400);
    private static final BlockPos BELL = CHUNK.getBlockAt(7, -60, 7), OWN_BENCH = CHUNK.getBlockAt(7, -60, 8),
            OTHER_BENCH = CHUNK.getBlockAt(9, -60, 6), INBOX = CHUNK.getBlockAt(5, -60, 6);
    private static final List<BlockPos> STANDS = List.of(CHUNK.getBlockAt(6, -60, 8), CHUNK.getBlockAt(8, -60, 8),
            CHUNK.getBlockAt(7, -60, 9));
    private static final AABB AREA = new AABB(CHUNK.getMinBlockX(), -64, CHUNK.getMinBlockZ(),
            CHUNK.getMaxBlockX() + 1, -40, CHUNK.getMaxBlockZ() + 1);
    private static final int OWN = 1, OTHER = 2, OWN_CAPACITY = 12, OTHER_CAPACITY = 8;
    /** Server ticks for one stage and between two steps, then client ticks for everything. */
    private static final int PATIENCE = 1200, REST = 40, CLIENT = 20 * 60 * 8;
    private static final int OPENINGS = 3;

    private enum Stage { TITLE, GENERATING, LOADING, RESTING, UNLOADING, QUIT, CLOSING, REOPEN, CLOSED }

    /** One barrel or soldier with everything it holds and the number of its last transfer. */
    private record Side(UUID id, long number, BlockPos at, List<ItemStack> items) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, saved;

    // Client thread
    private static int clientTicks;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static MinecraftServer running;
    private static ServerLevel level;
    /** How often the chunk came back. */
    private static int waited, loads, records, checked;
    private static boolean held;
    private static UUID owner;
    private static List<ItemStack> belongings = List.of();
    private static List<UUID> ids = List.of();
    private static List<Side> state = List.of();
    private static BarrelBlockEntity ownBench, otherBench, inbox;
    private static List<Responder> soldiers = List.of();

    private SquadReopenCheck() {}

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
                opening++;
                stage = Stage.LOADING;
                LogUtils.getLogger().info("AF5 supply opening world, number {}", opening);
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 supply: refused"); });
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
        mc.disconnect(new TitleScreen());
        require(saved == opening, "the server ended without a checked save");
        if (opening == OPENINGS) {
            stage = Stage.CLOSED;
            LogUtils.getLogger().info("AF5 supply PASS unloaded twice and reopened twice");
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
        if (server.isDedicatedServer() || now.compareTo(Stage.GENERATING) < 0 || now.compareTo(Stage.UNLOADING) > 0
                || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        if (now == Stage.GENERATING) {
            if (player.tickCount < 100) return;
            start(server);
            equip(player);
            next(Stage.LOADING);
            return;
        }
        require(++waited < PATIENCE, "stuck, load " + loads + ", chunk loaded " + chunkLoaded());
        if (server != running) {
            start(server);
            int pending = TransferJournal.get(level).pending();
            require(pending == records, "the log has " + pending + " transfers instead of " + records);
        }
        owner(player);
        switch (now) {
            case LOADING -> {
                if (!held) {
                    require(!chunkLoaded(), "something else loaded the chunk");
                    held = true;
                    level.getChunkSource().addRegionTicket(TICKET, CHUNK, 2, CHUNK);
                }
                if (!level.areEntitiesLoaded(CHUNK.toLong()) || !level.isPositionEntityTicking(BELL)) return;
                // Soldiers follow some ticks after their chunk.
                if (!ids.stream().allMatch(id -> level.getEntity(id) instanceof Responder)) return;
                if (ids.isEmpty()) build();
                else loaded();
                same("after the step");
                next(Stage.RESTING);
            }
            case RESTING -> {
                same("while resting");
                if (waited < REST) return;
                // Unload, exit, unload, exit, and the last exit.
                if (loads % 2 != 0 || loads == 4) {
                    next(Stage.QUIT);
                    return;
                }
                held = false;
                level.getChunkSource().removeRegionTicket(TICKET, CHUNK, 2, CHUNK);
                next(Stage.UNLOADING);
            }
            case UNLOADING -> {
                // The old objects are gone for good, so whatever comes back was read from saved data.
                if (chunkLoaded() || !List.of(ownBench, otherBench, inbox).stream().allMatch(BarrelBlockEntity::isRemoved)
                        || !soldiers.stream().allMatch(old -> old.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK))
                    return;
                next(Stage.LOADING);
            }
            default -> { }
        }
    }

    private static void start(MinecraftServer server) {
        running = server;
        level = server.overworld();
        held = false;
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 supply stage={} opening={} loads={} after={}", to, opening, loads, waited);
        waited = 0;
        stage = to;
    }

    private static boolean chunkLoaded() {
        return level.getChunkSource().getChunkNow(CHUNK.x, CHUNK.z) != null;
    }

    /** Owner's own stock, which has nothing to do with the depot and must not change either. */
    private static void equip(ServerPlayer player) {
        owner = player.getUUID();
        player.setItemSlot(EquipmentSlot.CHEST, worn(Items.IRON_CHESTPLATE, "Owner's plate", 23));
        player.getInventory().setItem(9, own("A owner", 6));
        player.getInventory().setItem(10, magazine("B owner", rounds(OTHER, 5)));
        var items = new ArrayList<ItemStack>();
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++)
            items.add(player.getInventory().getItem(slot).copy());
        belongings = List.copyOf(items);
    }

    private static void owner(ServerPlayer player) {
        require(running.isSingleplayer() && !running.isPublished() && running.isSingleplayerOwner(player.getGameProfile())
                && player.connection.getConnection().isMemoryConnection() && running.getPlayerList().getPlayerCount() == 1
                && !player.hasPermissions(1) && player.getUUID().equals(owner),
                "not the same owner of a closed world without cheats");
        for (int slot = 0; slot < belongings.size(); slot++) {
            var now = player.getInventory().getItem(slot);
            require(ItemStack.matches(now, belongings.get(slot)), "owner slot " + slot + " holds " + now);
        }
    }

    // Steps

    /** Places everything, then stops with a refill that is one round short. */
    private static void build() {
        level.setBlockAndUpdate(BELL, Blocks.BELL.defaultBlockState());
        for (var pos : List.of(OWN_BENCH, OTHER_BENCH, INBOX)) level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
        findBarrels();
        var found = new ArrayList<Responder>();
        for (var stand : STANDS) {
            var soldier = Responder.Role.SOLDIER.type.get().create(level);
            soldier.moveTo(stand.getBottomCenter());
            soldier.station(BELL);
            soldier.getMainHandItem().setDamageValue(11);
            require(level.addFreshEntity(soldier) && soldier.onDuty(), "fixture: soldier not on duty");
            found.add(soldier);
        }
        soldiers = List.copyOf(found);
        ids = soldiers.stream().map(Entity::getUUID).toList();
        soldiers.get(0).setItemSlot(EquipmentSlot.HEAD, worn(Items.IRON_HELMET, "Soldier's helmet", 40));

        require(ownSupply().bench().depositEquipment(worn(Items.IRON_HELMET, "Stored helmet", 17))
                && otherSupply().bench().depositEquipment(worn(Items.IRON_BOOTS, "Stored boots", 5)), "equipment refused");
        ownBench.setItem(SquadSupply.FIRST, own("A1", OWN_CAPACITY));
        ownBench.setItem(Armory.SUPPLY, rounds(OWN, 2));
        ownBench.setItem(24, rounds(OWN, 10));
        otherBench.setItem(SquadSupply.FIRST, other("B1", OTHER_CAPACITY));
        otherBench.setItem(Armory.SUPPLY, rounds(OTHER, 3));
        inbox.setItem(0, mixed());
        inbox.setItem(1, own("A2", 9));
        inbox.setItem(2, other("B2", 5));
        inbox.setItem(3, own("A3", 4));

        issued(ownSupply(), ISSUED, 1, 0);
        issued(otherSupply(), ISSUED, 1, 1);
        require(ownSupply().queueNext(level, inbox) && otherSupply().queueNext(level, inbox), "not sorted");
        refill(ownSupply(), Refill.SHORT, 1);
        refill(otherSupply(), Refill.READY, 0);

        holds(ownBench, Map.of(0, worn(Items.IRON_HELMET, "Stored helmet", 17), 2, rounds(OWN, 2), 15, own("A2", 9),
                24, rounds(OWN, 10)));
        holds(otherBench, Map.of(0, worn(Items.IRON_BOOTS, "Stored boots", 5), 3, other("B2", OTHER_CAPACITY)));
        holds(inbox, Map.of(0, mixed(), 3, own("A3", 4)));
        hands(own("A1", OWN_CAPACITY), other("B1", OTHER_CAPACITY), ItemStack.EMPTY);
        records(5);
        state = snapshot();
        totals();
    }

    private static void loaded() {
        loads++;
        var old = soldiers;
        var oldBench = ownBench;
        findBarrels();
        soldiers = ids.stream().map(id -> (Responder) level.getEntity(id)).toList();
        require(ownBench != oldBench && soldiers.stream().noneMatch(old::contains), "still the old objects");
        for (var soldier : soldiers)
            require(soldier.role == Responder.Role.SOLDIER && soldier.assignedTo(BELL) && soldier.getRestrictCenter().equals(BELL)
                    && soldier.getRestrictRadius() == 5 && soldier.onDuty(), "a soldier lost its post");
        same("after load " + loads);

        // An unload keeps the records, a new session forgets them because both sides were saved.
        boolean reopened = loads % 2 == 0;
        var journal = TransferJournal.get(level);
        require(journal.recover(level) && journal.replayed() == 0 && journal.pending() == 0, "a transfer was repeated or left open");
        records(reopened ? 0 : records);
        for (var side : state) require(!journal.departed(side.id()), "unloading was logged as a loss");
        switch (loads) {
            case 1 -> {
                issued(ownSupply(), FULL, 0, 0);
                issued(otherSupply(), FULL, 0, 1);
                issued(ownSupply(), BLOCKED, 0, 1);
                refill(ownSupply(), Refill.SHORT, 1);
                refill(otherSupply(), Refill.IDLE, 0);
                require(!otherSupply().queueNext(level, inbox), "sorted twice");
            }
            case 2 -> {
                issued(ownSupply(), SHORT, 1, 0);
                issued(otherSupply(), FULL, 0, 1, 2);
                refill(ownSupply(), Refill.BLOCKED, 0);
                require(!ownSupply().acceptReturn(level, soldiers.get(0)) && !ownSupply().queueNext(level, inbox)
                        && !otherSupply().queueNext(level, inbox), "returned or sorted twice");
            }
            default -> {
                issued(ownSupply(), FULL, 0, 0);
                issued(otherSupply(), FULL, 0, 1, 2);
                refill(ownSupply(), Refill.IDLE, 0);
                refill(otherSupply(), Refill.IDLE, 0);
                require(!ownSupply().rack(level) && !ownSupply().queueNext(level, inbox)
                        && !otherSupply().queueNext(level, inbox), "racked or sorted twice");
            }
        }
        same("after repeating the steps of load " + loads);
        LogUtils.getLogger().info("AF5 supply load={} after={} own={} other={} magazines={} replayed={} records={}", loads,
                reopened ? "rejoin" : "unload", total(OWN), total(OTHER), magazines(), journal.replayed(), journal.size());

        if (loads == 1) useAndReturn();
        else if (loads == 2) finish();
        state = snapshot();
        totals();
    }

    /** One soldier has used 5 rounds and returns its magazine. It stays on the bench. */
    private static void useAndReturn() {
        var user = soldiers.get(0);
        // The five rounds go into a separate slot. No gun and no shot.
        var tray = new SimpleContainer(3);
        tray.setItem(Armory.MAGAZINE, user.getOffhandItem().copy());
        ownBench.setItem(25, new Armory(tray, Items.BRICK, caliber(OWN), OWN_CAPACITY).unpack(5));
        user.setItemSlot(EquipmentSlot.OFFHAND, tray.getItem(Armory.MAGAZINE));
        require(ownSupply().acceptReturn(level, user) && ownSupply().queueNext(level, inbox), "not returned or sorted");
        issued(otherSupply(), ISSUED, 1, 1, 2);

        holds(ownBench, Map.of(0, worn(Items.IRON_HELMET, "Stored helmet", 17), 1, own("A1", 7), 2, rounds(OWN, 2),
                15, own("A2", 9), 16, own("A3", 4), 24, rounds(OWN, 10), 25, rounds(OWN, 5)));
        holds(otherBench, Map.of(0, worn(Items.IRON_BOOTS, "Stored boots", 5)));
        holds(inbox, Map.of(0, mixed()));
        hands(ItemStack.EMPTY, other("B1", OTHER_CAPACITY), other("B2", OTHER_CAPACITY));
        records(8);
    }

    /** The saved loose rounds complete every magazine of their caliber. */
    private static void finish() {
        supply(25, 5, 7);
        require(ownSupply().bench().fill(OWN_CAPACITY) == 5 && ownSupply().rack(level), "not filled and racked");
        issued(ownSupply(), ISSUED, 1, 0);
        supply(24, 10, 12);
        refill(ownSupply(), Refill.READY, 0);
        refill(ownSupply(), Refill.READY, 0);

        holds(ownBench, Map.of(0, worn(Items.IRON_HELMET, "Stored helmet", 17), 2, rounds(OWN, 1),
                3, own("A2", OWN_CAPACITY), 4, own("A3", OWN_CAPACITY)));
        holds(otherBench, Map.of(0, worn(Items.IRON_BOOTS, "Stored boots", 5)));
        holds(inbox, Map.of(0, mixed()));
        hands(own("A1", OWN_CAPACITY), other("B1", OTHER_CAPACITY), other("B2", OTHER_CAPACITY));
        records(4);
    }

    /** Moves loose rounds of one slot to the rounds in the supply slot. */
    private static void supply(int from, int count, int result) {
        var all = ownBench.getItem(Armory.SUPPLY).copy();
        var delivery = ownBench.removeItem(from, count);
        require(ItemStack.isSameItemSameComponents(all, delivery), "loose rounds differ");
        all.grow(delivery.getCount());
        require(all.getCount() == result, "wrong loose rounds, " + all);
        ownBench.setItem(Armory.SUPPLY, all);
    }

    private static void findBarrels() {
        ownBench = barrel(OWN_BENCH);
        otherBench = barrel(OTHER_BENCH);
        inbox = barrel(INBOX);
    }

    private static BarrelBlockEntity barrel(BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel) return barrel;
        throw new IllegalStateException("AF5 supply: no barrel at " + pos);
    }

    private static SquadSupply ownSupply() {
        return new SquadSupply(new Armory(ownBench, Items.BRICK, caliber(OWN), OWN_CAPACITY), BELL);
    }

    private static SquadSupply otherSupply() {
        return new SquadSupply(new Armory(otherBench, Items.BRICK, caliber(OTHER), OTHER_CAPACITY), BELL);
    }

    // Exit

    /** After the last tick and before the last save. */
    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        if (stage != Stage.CLOSING) return;
        same("before closing");
        records = TransferJournal.get(level).size();
        checked = opening;
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        // Also called after a crash. Then this opening was not checked.
        if (checked == opening) saved = opening;
    }

    // Comparison

    private static List<Side> snapshot() {
        var sides = new ArrayList<Side>();
        for (var barrel : List.of(ownBench, otherBench, inbox)) {
            var items = new ArrayList<ItemStack>();
            for (int slot = 0; slot < barrel.getContainerSize(); slot++) items.add(barrel.getItem(slot).copy());
            var place = new TransferJournal.Store(barrel);
            sides.add(new Side(place.id(), place.sequence(), barrel.getBlockPos(), items));
        }
        for (var soldier : soldiers) {
            var items = new ArrayList<ItemStack>();
            for (var slot : EquipmentSlot.values()) items.add(soldier.getItemBySlot(slot).copy());
            sides.add(new Side(soldier.getUUID(), new TransferJournal.Hand(soldier).sequence(), soldier.blockPosition(), items));
        }
        return sides;
    }

    private static void same(String when) {
        var now = snapshot();
        for (int i = 0; i < state.size(); i++) {
            var before = state.get(i);
            var after = now.get(i);
            require(after.id().equals(before.id()) && after.number() == before.number() && after.at().equals(before.at()),
                    when + ": side " + i + " is another one, moved or has another number, " + before + ", " + after);
            for (int slot = 0; slot < before.items().size(); slot++)
                require(ItemStack.matches(after.items().get(slot), before.items().get(slot)), when + ": side " + i + ", slot " + slot
                        + " holds " + after.items().get(slot) + " instead of " + before.items().get(slot));
        }
        require(level.getEntitiesOfClass(Responder.class, AREA).size() == STANDS.size(), when + ": other soldiers");
        require(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), when + ": items on the ground");
    }

    private static void holds(BarrelBlockEntity barrel, Map<Integer, ItemStack> expected) {
        for (int slot = 0; slot < barrel.getContainerSize(); slot++)
            require(ItemStack.matches(barrel.getItem(slot), expected.getOrDefault(slot, ItemStack.EMPTY)),
                    "load " + loads + ": " + barrel.getBlockPos().toShortString() + ", slot " + slot + " holds " + barrel.getItem(slot));
    }

    private static void hands(ItemStack... expected) {
        for (int i = 0; i < expected.length; i++)
            require(ItemStack.matches(soldiers.get(i).getOffhandItem(), expected[i]),
                    "load " + loads + ": soldier " + i + " holds " + soldiers.get(i).getOffhandItem());
    }

    private static void records(int expected) {
        int size = TransferJournal.get(level).size();
        require(size == expected, "load " + loads + ": " + size + " transfers in the log instead of " + expected);
        records = size;
    }

    private static void issued(SquadSupply supply, SquadSupply.Status status, int count, int... roster) {
        var members = new ArrayList<Responder>();
        for (int i : roster) members.add(soldiers.get(i));
        var result = supply.issue(level, members);
        require(result.equals(new SquadSupply.Result(status, count)),
                "load " + loads + ": expected " + status + " " + count + ", got " + result);
    }

    private static void refill(SquadSupply supply, Refill status, int missing) {
        var result = supply.refillNext(level);
        require(result.equals(new SquadSupply.RefillResult(status, missing)),
                "load " + loads + ": expected " + status + " " + missing + ", got " + result);
    }

    // Counting, over barrels, soldiers and owner together

    private static void totals() {
        require(total(OWN) == 45 && total(OTHER) == 22 && magazines() == 8,
                "load " + loads + ": own " + total(OWN) + ", other " + total(OTHER) + ", magazines " + magazines());
    }

    private static List<ItemStack> everything() {
        var all = new ArrayList<>(belongings);
        for (var side : state) all.addAll(side.items());
        return all;
    }

    private static int total(int caliber) {
        var fits = caliber(caliber);
        int count = 0;
        for (var stack : everything()) {
            if (fits.test(stack)) count += stack.getCount();
            for (var inside : stack.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).stream().toList())
                if (fits.test(inside)) count += inside.getCount();
        }
        return count;
    }

    private static int magazines() {
        return everything().stream().filter(stack -> stack.is(Items.BRICK)).mapToInt(ItemStack::getCount).sum();
    }

    private static Predicate<ItemStack> caliber(int number) {
        var wanted = new CustomModelData(number);
        return stack -> stack.is(Items.ARROW) && wanted.equals(stack.get(DataComponents.CUSTOM_MODEL_DATA));
    }

    private static ItemStack rounds(int caliber, int count) {
        var stack = new ItemStack(Items.ARROW, count);
        stack.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(caliber));
        return stack;
    }

    private static ItemStack magazine(String name, ItemStack... contents) {
        var stack = new ItemStack(Items.BRICK);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(contents)));
        return stack;
    }

    private static ItemStack own(String name, int count) {
        return magazine(name, rounds(OWN, count));
    }

    private static ItemStack other(String name, int count) {
        return magazine(name, rounds(OTHER, count));
    }

    /** Neither bench can read this one, so it stays in the inbox to the end. */
    private static ItemStack mixed() {
        return magazine("Mixed", rounds(OWN, 2), rounds(OTHER, 1));
    }

    private static ItemStack worn(Item item, String name, int damage) {
        var stack = new ItemStack(item);
        stack.setDamageValue(damage);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return stack;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 supply at " + stage + ", opening " + opening + ": " + reason);
    }
}
