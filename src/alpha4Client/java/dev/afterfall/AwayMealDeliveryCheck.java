package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;
import static dev.afterfall.SupplyWarehouse.Good.*;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Opt-in companion to the hosted Recruitment client. The ledger never joins world storage. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class AwayMealDeliveryCheck {
    private static final UUID HOME = new UUID(301, 1);
    private static final UUID CARRIER = new UUID(301, 2);
    private static final UUID BUILDER = new UUID(301, 3);
    private static final List<UUID> RESIDENTS = List.of(CARRIER, BUILDER);
    // Same chunk as the existing client destination, above its village. No extra chunk ticket.
    private static final BlockPos DROP = new BlockPos(-935, 308, -459);
    private static final BlockPos PICKUP = DROP.west(6);
    private static final Construction.Order WALL = new Construction.Order(new UUID(301, 4),
            Construction.Plan.BARRICADE_V1, DROP.getX(), DROP.getY(), DROP.getZ() + 6);
    private static final SupplyWarehouse.Trip HAUL = new SupplyWarehouse.Trip(CARRIER, STONE, WALL.id(), true);
    private static AwayMealDeliveryCheck active;
    private static boolean finished;

    // Diagnostics contain only these constants. No coordinates, paths or entity identifiers.
    private enum Stage {
        HOST, WAIT_FOUNDER, WORLD, FOUNDER, ROUTE, SETUP, PAUSE, AUTO, COLLECTING, CARRYING, DISPUTE,
        FIRST_RATION, SECOND_RATION, EATING, REOPEN, ARRIVAL, SUPPORTS, CARRIER_READY,
        DELIVERY, REPLAY, CLEANUP, RECRUITMENT
    }

    private static Stage stage = Stage.HOST;

    private static void enter(Stage next) {
        stage = next;
        LogUtils.getLogger().info("AF_AWAY_STAGE {}", stage);
    }

    private final ServerLevel level;
    private final UUID founder;
    private final Path checkpoints;
    private SettlementData data = new SettlementData();
    private Settlement site;
    private int reopens;
    private int waiting;

    private AwayMealDeliveryCheck(ServerLevel level, UUID founder, Path work) throws IOException {
        this.level = level;
        this.founder = founder;
        checkpoints = Files.createTempDirectory(work, "away-meal-");
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_AWAY_STONE " + reason);
    }

    // Observe the destination before the ordinary recruitment harness moves its founder.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void tick(ServerTickEvent.Post event) {
        if (finished || !"true".equals(System.getenv("AF_AWAY_MEAL_CHECK"))) return;
        try {
            advance(event);
        } catch (IOException failure) {
            LogUtils.getLogger().error("AF_AWAY_FAIL IO");
            throw new UncheckedIOException(failure);
        } catch (RuntimeException | Error failure) {
            LogUtils.getLogger().error("AF_AWAY_FAIL {}", stage);
            throw failure;
        }
    }

    private static void advance(ServerTickEvent.Post event) throws IOException {
        var server = event.getServer();
        require("true".equals(System.getenv("GITHUB_ACTIONS"))
                && "github-hosted".equals(System.getenv("AF_RUNNER"))
                && server.isSameThread() && server.isSingleplayer() && !server.isPublished(), "hosted client required");
        if (stage == Stage.HOST) enter(Stage.WAIT_FOUNDER);
        var level = server.overworld();
        if (level.players().isEmpty()) {
            require(active == null, "founder disconnected");
            return;
        }
        if (active == null) {
            enter(Stage.WORLD);
            var world = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            var work = world.getParent().getParent();
            require(work.getFileName().toString().startsWith("alpha4-client-")
                    && world.equals(work.resolve("saves/Recruitment"))
                    && level.players().size() == 1 && AfterfallConfig.ALPHA4_SETTLEMENTS.get()
                    && CampExpansion.enabled(level), "wrong disposable world");
            enter(Stage.FOUNDER);
            var owner = level.players().getFirst().getUUID();
            require(GovernorCommands.founder(level, owner), "Survival founder unavailable");
            active = new AwayMealDeliveryCheck(level, owner, work);
            active.unloadedMeals();
            enter(Stage.ARRIVAL);
            return;
        }
        active.waiting++;
        require(active.level == level && active.waiting <= 400, "delivery destination timeout");
        if (!level.isPositionEntityTicking(DROP) || !level.isPositionEntityTicking(PICKUP)) return;
        active.returnStone();
        require(active.reopens == 5, "missing checkpoint");
        finished = true;
        active = null;
        enter(Stage.RECRUITMENT);
        LogUtils.getLogger().info("AF_AWAY_STONE PASS reopens=5 residents=2 eaten=2 drops=1 stone=3 replay=0");
    }

    private void reopen() throws IOException {
        Stage previous = stage;
        enter(Stage.REOPEN);
        require(data.isDirty(), "missing save request");
        var tag = data.save(new CompoundTag(), level.registryAccess());
        reopens++;
        var file = checkpoints.resolve(reopens + ".dat");
        NbtIo.writeCompressed(tag, file);
        data = SettlementData.load(NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()), level.registryAccess());
        site = data.settlement(HOME);
        require(site != null && !data.isDirty() && tag.equals(data.save(new CompoundTag(), level.registryAccess())),
                "checkpoint changed on reopen " + reopens);
        enter(previous);
    }

    private void absent() {
        require(!level.hasChunkAt(PICKUP) && !level.hasChunkAt(DROP)
                && level.getEntity(CARRIER) == null && level.getEntity(BUILDER) == null, "expected unloaded route");
    }

    private void unloadedMeals() throws IOException {
        enter(Stage.ROUTE);
        absent();
        enter(Stage.SETUP);
        require(data.found(HOME, Owner.PLAYER, founder, DROP.getX(), DROP.getZ(), Optional.empty()), "found");
        require(data.enqueue(data.settlement(HOME), WALL), "queue");
        site = data.settlement(HOME);
        for (var id : RESIDENTS) {
            require(data.register(id, Role.CIVILIAN, new Skills(4, 1, 1), new Needs(20, 0, 0), Personality.BOLD)
                    && data.recruit(id, HOME), "enrollment");
            data.enroll(id, 0);
            data.presence(id, true);
        }
        var depot = new Depot(DROP.getX(), DROP.getY(), DROP.getZ(), 3, 0, 0, Optional.empty(), false);
        require(data.update(site, null, depot) && data.governors.appoint(site, founder, CARRIER, 0)
                && data.governors.setMode(site, founder, Governor.Mode.PAUSED)
                && data.warehouse.mark(site, founder, PICKUP) && data.warehouse.reserve(site, founder, STONE), "stock");
        for (int i = 0; i < 2; i++) {
            require(data.deposit(site, founder, 0) && data.warehouse.reserve(site, founder, BREAD), "bread reserve");
        }
        // Seed only the post-pickup trip. Its one stone is already part of warehouse stock.
        data.warehouse.get(site).trip = HAUL;
        reopen();
        enter(Stage.PAUSE);
        int due = Ration.INTERVAL;
        data.warehouse.feedAway(level, site, CARRIER, due);
        require(!data.isDirty(), "paused withdrawal");
        balance(2, 0, false, Governor.Mode.PAUSED);
        enter(Stage.AUTO);
        require(data.governors.setMode(site, founder, Governor.Mode.AUTO), "enable Auto");
        data.warehouse.feedAway(level, site, CARRIER, due - 1);
        balance(2, 0, false, Governor.Mode.AUTO);
        checkReservationControls();

        for (int i = 0; i < RESIDENTS.size(); i++) {
            enter(i == 0 ? Stage.FIRST_RATION : Stage.SECOND_RATION);
            var id = RESIDENTS.get(i);
            data.warehouse.feedAway(level, site, id, due);
            data.warehouse.feedAway(level, site, id, due);
            require(data.camps.bread(site) == 1 && data.warehouse.get(site).count(BREAD) == 1 - i,
                    "duplicate or missing pantry transfer");
            require(data.simulate(id, due, false, false), "ration allocation");
            reopen();
            balance(1 - i, 0, false, Governor.Mode.AUTO);
            data.warehouse.feedAway(level, site, id, due);
            require(!data.simulate(id, due, false, false) && !data.isDirty(), "repeated ration tick");
        }
        enter(Stage.EATING);
        for (var id : RESIDENTS) {
            data.warehouse.feedAway(level, site, id, 2L * due);
            require(data.simulate(id, 2L * due, false, false), "unloaded meal");
        }
        data.warehouse.tick(level);
        absent();
        reopen();
        balance(0, 2, false, Governor.Mode.AUTO);
        for (var id : RESIDENTS) {
            require(!data.simulate(id, 2L * due, false, false), "meal replay after reload");
        }
        require(!data.isDirty(), "replay changed ledger");
    }

    private void checkReservationControls() {
        // Each copy starts with the same two loaves. The real stone trip stays untouched.
        var tag = data.save(new CompoundTag(), level.registryAccess());
        for (boolean carrying : new boolean[] {false, true}) {
            enter(carrying ? Stage.CARRYING : Stage.COLLECTING);
            var bread = SettlementData.load(tag.copy(), level.registryAccess());
            var home = bread.settlement(HOME);
            require(home != null && !bread.disputed(home) && !bread.isDirty(), "unreadable bread control");
            var store = bread.warehouse.get(home);
            var trip = new SupplyWarehouse.Trip(CARRIER, BREAD, null, carrying);
            require(store.count(BREAD) == 2 && bread.camps.bread(home) == 0, "wrong starting stock");
            store.trip = trip;
            bread.warehouse.feedAway(level, home, CARRIER, Ration.INTERVAL);
            require(bread.isDirty() && trip.equals(store.trip) && store.count(BREAD) == 1
                    && bread.camps.bread(home) == 1, "surplus loaf unavailable or trip changed");
            require(bread.simulate(CARRIER, Ration.INTERVAL, false, false), "surplus ration allocation");

            var saved = bread.save(new CompoundTag(), level.registryAccess());
            var restored = SettlementData.load(saved.copy(), level.registryAccess());
            var site = restored.settlement(HOME);
            var stock = restored.warehouse.get(site);
            require(trip.equals(stock.trip) && stock.count(BREAD) == 1 && restored.camps.bread(site) == 0
                    && stock.count(STONE) == 1 && data.depot(this.site).equals(restored.depot(site))
                    && new Ration(1, Ration.INTERVAL, true).equals(restored.ration(CARRIER))
                    && new Ration(0, 0, true).equals(restored.ration(BUILDER)) && !restored.canWorkAway(BUILDER),
                    "lost bread reservation or ineligible second resident");
            requireBlocked(restored, BUILDER, "last courier loaf spent");

            // Same hungry resident and same one loaf. Only the reservation changes.
            var free = SettlementData.load(saved, level.registryAccess());
            var freeSite = free.settlement(HOME);
            var freeStore = free.warehouse.get(freeSite);
            freeStore.trip = null;
            free.warehouse.feedAway(level, freeSite, BUILDER, Ration.INTERVAL);
            require(free.isDirty() && freeStore.count(BREAD) == 0 && free.camps.bread(freeSite) == 1
                    && freeStore.trip == null, "unreserved loaf unavailable");
        }

        enter(Stage.DISPUTE);
        var rows = new CompoundTag();
        rows.putUUID(HOME.toString(), new UUID(301, 5));
        tag.put("RainPaymentHolds", rows);
        var held = SettlementData.load(tag, level.registryAccess());
        require(held.settlement(HOME) != null && held.disputed(held.settlement(HOME)), "missing dispute");
        requireBlocked(held, CARRIER, "payment hold");
        LogUtils.getLogger().info("AF_AWAY_BREAD PASS phases=2 initial=2 surplus=1 reserved=1 unreserved=1");
    }

    private void requireBlocked(SettlementData copy, UUID resident, String reason) {
        var before = copy.save(new CompoundTag(), level.registryAccess());
        require(!copy.isDirty(), "dirty control before " + reason);
        copy.warehouse.feedAway(level, copy.settlement(HOME), resident, Ration.INTERVAL);
        require(!copy.isDirty() && before.equals(copy.save(new CompoundTag(), level.registryAccess())), reason);
    }

    private void balance(int bread, int eaten, boolean delivered, Governor.Mode mode) {
        var store = data.warehouse.get(site);
        require(site.owner().equals(founder) && site.queue().equals(List.of(WALL)) && Construction.completed(site) == 0
                && !data.disputed(site) && !data.assigned(site) && data.survivors().size() == 2
                && new Governor.Office(CARRIER, mode, null).equals(data.governors.office(site)), "authority or progress");
        require(store != null && PICKUP.equals(store.pickup) && DROP.equals(store.drop)
                && (delivered ? store.trip == null : HAUL.equals(store.trip))
                && store.count(STONE) == (delivered ? 0 : 1) && store.count(LOG) == 0 && store.count(PLANK) == 0
                && store.count(BREAD) == bread && data.camps.bread(site) == 0, "cargo or reserve changed");
        require(new Depot(DROP.getX(), DROP.getY(), DROP.getZ(), delivered ? 3 : 2, 0, 0, Optional.empty(), false)
                .equals(data.depot(site)), "stone debit or credit");
        int total = bread + eaten;
        for (int i = 0; i < RESIDENTS.size(); i++) {
            var id = RESIDENTS.get(i);
            var food = data.ration(id);
            var person = data.survivors().stream().filter(p -> id.equals(p.id())).findFirst().orElseThrow();
            boolean supplied = i < 2 - bread;
            int step = eaten == 2 ? 2 : supplied ? 1 : 0;
            require(data.civilianHome(id) == site && food.unloaded() == !(delivered && id.equals(CARRIER))
                    && food.lastTick() == (long) step * Ration.INTERVAL && food.bread() == (step == 1 ? 1 : 0)
                    && person.needs().hunger() == (step == 2 ? 8 : step == 1 ? 24 : 20), "resident ration mismatch");
            total += food.bread();
        }
        require(total == 2, "bread not conserved");
    }

    private void returnStone() throws IOException {
        require(GovernorCommands.founder(level, founder), "owner changed");
        balance(0, 2, false, Governor.Mode.AUTO);
        var carrier = EntityType.VILLAGER.create(level);
        require(carrier != null && level.getEntity(CARRIER) == null, "carrier identity");
        carrier.setUUID(CARRIER);
        carrier.moveTo(DROP.getX() + 0.5, DROP.getY(), DROP.getZ() + 0.5, 0, 0);
        // Temporary supports exist only in the disposable client's empty air, for this server tick.
        enter(Stage.SUPPORTS);
        var endpoints = List.of(PICKUP, DROP);
        for (var pos : endpoints) {
            require(level.isEmptyBlock(pos.below()) && level.isEmptyBlock(pos) && level.isEmptyBlock(pos.above()),
                    "occupied test endpoint");
        }
        var supports = new java.util.ArrayList<BlockPos>();
        try {
            for (var pos : endpoints) {
                require(level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState()), "support placement");
                supports.add(pos.below());
            }
            enter(Stage.CARRIER_READY);
            require(level.addFreshEntity(carrier) && level.getEntity(CARRIER) == carrier, "carrier return");
            data.presence(CARRIER, false);
            require(GovernorCommands.available(level, data, site, CARRIER) && data.canWorkAway(CARRIER),
                    "carrier cannot work after meals");
            enter(Stage.DELIVERY);
            data.warehouse.tick(level);
            balance(0, 2, true, Governor.Mode.AUTO);
            reopen();
            enter(Stage.REPLAY);
            data.warehouse.tick(level);
            balance(0, 2, true, Governor.Mode.AUTO);
            require(!data.isDirty(), "duplicate delivery after reload");
        } finally {
            if (level.getEntity(CARRIER) == carrier) carrier.discard();
            for (var pos : supports) {
                if (level.getBlockState(pos).is(Blocks.STONE)) level.removeBlock(pos, false);
            }
        }
        enter(Stage.CLEANUP);
        require(level.getEntity(CARRIER) == null && supports.stream().allMatch(level::isEmptyBlock),
                "temporary fixture cleanup");
    }
}
