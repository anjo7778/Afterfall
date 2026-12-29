package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;

import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;

/** One independent Overworld ledger. No chunk loads, entity spawning or tick hooks. */
final class SettlementData extends SavedData {
    static final String FILE_NAME = "afterfall_settlements";
    private static final Factory<SettlementData> FACTORY = new Factory<>(SettlementData::new, SettlementData::load);
    private static final Codec<UUID> ID = Codec.STRING.xmap(UUID::fromString, UUID::toString);
    private static final Codec<Skills> SKILLS = RecordCodecBuilder.create(b -> b.group(
            Codec.INT.fieldOf("Construction").forGetter(Skills::construction),
            Codec.INT.fieldOf("Policing").forGetter(Skills::policing),
            Codec.INT.fieldOf("Combat").forGetter(Skills::combat)
    ).apply(b, Skills::new));
    private static final Codec<Needs> NEEDS = RecordCodecBuilder.create(b -> b.group(
            Codec.INT.fieldOf("Hunger").forGetter(Needs::hunger),
            Codec.INT.fieldOf("Thirst").forGetter(Needs::thirst),
            Codec.INT.fieldOf("Fatigue").forGetter(Needs::fatigue)
    ).apply(b, Needs::new));
    private static final Codec<Survivor> PERSON = RecordCodecBuilder.create(b -> b.group(
            ID.fieldOf("Id").forGetter(Survivor::id),
            Codec.STRING.xmap(Role::valueOf, Role::name).fieldOf("Role").forGetter(Survivor::role),
            SKILLS.fieldOf("Skills").forGetter(Survivor::skills),
            NEEDS.fieldOf("Needs").forGetter(Survivor::needs),
            Codec.STRING.xmap(Personality::valueOf, Personality::name).fieldOf("Personality")
                    .forGetter(Survivor::personality),
            ID.optionalFieldOf("Settlement").forGetter(Survivor::settlement)
    ).apply(b, Survivor::new));
    private static final Codec<Project> PROJECT = RecordCodecBuilder.create(b -> b.group(
            ID.fieldOf("Id").forGetter(Project::id),
            Codec.STRING.fieldOf("Blueprint").forGetter(Project::blueprint),
            Codec.INT.fieldOf("Completed").forGetter(Project::completed),
            Codec.INT.fieldOf("Required").forGetter(Project::required)
    ).apply(b, Project::new));
    static final Codec<Construction.Order> ORDER = RecordCodecBuilder.create(b -> b.group(
            ID.fieldOf("Id").forGetter(Construction.Order::id),
            Codec.STRING.xmap(Construction.Plan::valueOf, Construction.Plan::name)
                    .fieldOf("Plan").forGetter(Construction.Order::plan),
            Codec.INT.fieldOf("X").forGetter(Construction.Order::x),
            Codec.INT.fieldOf("Y").forGetter(Construction.Order::y),
            Codec.INT.fieldOf("Z").forGetter(Construction.Order::z)
    ).apply(b, Construction.Order::new));
    private static final Codec<Settlement> SITE = RecordCodecBuilder.create(b -> b.group(
            ID.fieldOf("Id").forGetter(Settlement::id),
            Codec.STRING.xmap(Owner::valueOf, Owner::name).fieldOf("Kind").forGetter(Settlement::kind),
            ID.fieldOf("Owner").forGetter(Settlement::owner),
            Codec.INT.fieldOf("X").forGetter(Settlement::x),
            Codec.INT.fieldOf("Z").forGetter(Settlement::z),
            PROJECT.optionalFieldOf("Project").forGetter(Settlement::project),
            ORDER.listOf().optionalFieldOf("Queue", List.of()).forGetter(Settlement::queue)
    ).apply(b, Settlement::new));

    private static final Codec<Depot> DEPOT = RecordCodecBuilder.create(b -> b.group(
            Codec.INT.fieldOf("X").forGetter(Depot::x),
            Codec.INT.fieldOf("Y").forGetter(Depot::y),
            Codec.INT.fieldOf("Z").forGetter(Depot::z),
            Codec.INT.fieldOf("Stone").forGetter(Depot::stone),
            Codec.INT.fieldOf("Logs").forGetter(Depot::logs),
            Codec.INT.fieldOf("Planks").forGetter(Depot::planks),
            ID.optionalFieldOf("Worker").forGetter(Depot::worker),
            Codec.BOOL.fieldOf("Carrying").forGetter(Depot::carrying),
            Codec.INT.optionalFieldOf("Prepared", 0).forGetter(Depot::prepared),
            ID.optionalFieldOf("Sponsor").forGetter(Depot::sponsor)
    ).apply(b, Depot::new));
    private static final Codec<Map<UUID, Depot>> DEPOTS = Codec.unboundedMap(ID, DEPOT);
    private final Map<UUID, Depot> depots = new LinkedHashMap<>();

    private static final Codec<Ration> RATION = RecordCodecBuilder.create(b -> b.group(
            Codec.INT.fieldOf("Bread").forGetter(Ration::bread),
            Codec.LONG.fieldOf("LastTick").forGetter(Ration::lastTick),
            Codec.BOOL.fieldOf("Unloaded").forGetter(Ration::unloaded)
    ).apply(b, Ration::new));
    private static final Codec<Map<UUID, Ration>> RATIONS = Codec.unboundedMap(ID, RATION);
    private final Map<UUID, Ration> rations = new LinkedHashMap<>();

    final Governor governors = new Governor(this);
    final SupplyWarehouse warehouse = new SupplyWarehouse(this);
    final GovernorLots lots = new GovernorLots(this);
    final GovernorReports reports = new GovernorReports(this);
    final CampMarket camps = new CampMarket();
    final CampOrigins origins = new CampOrigins();
    private final SettlementRoster roster = new SettlementRoster();
    final ResidentGuardDuty guards=new ResidentGuardDuty(this);

    boolean guardMember(UUID owner, UUID member, Role role) {
        return readable && !losses.contains(member) && roster.canCommand(owner,member,role);
    }
    private boolean readable = true;
    private boolean placing;
    private final CampSalvage salvage = new CampSalvage();

    private void recoverIndependent(Settlement site) {
        if (losses.contains(site.owner()) || placing || refunds.held(site) || !disputed(site) || site.kind()!=Owner.FACTION || site.queue().size()!=1
                || !roster.current(site)) return;
        var depot=depot(site);
        if (depot==null || !valid(site,depot)) return;
        int through=receipts.uncertainThrough(site,depot);
        if (through<=Construction.completed(site)) return;
        var idle=Construction.cancel(site,0);
        if (!roster.replace(site,idle)) return;
        camps.put(idle,salvage.retire(site,camps.get(site),through,depot));
        depots.remove(site.id());
        receipts.retired(site);
        setDirty();
    }

    private final DeliveryReceipts receipts = new DeliveryReceipts();

    final RefundJournal refunds = new RefundJournal();

    final ResidentLosses losses = new ResidentLosses();

    void holdForReview() { readable = false; }

    boolean disputed(Settlement site) {
        return losses.contains(site.owner()) || receipts.held(site) || refunds.held(site);
    }

    static ResidentGuardDuty guardLedger(ServerLevel level) {
        var data=level.getDataStorage().get(FACTORY,FILE_NAME);
        return data!=null && data.readable ? data.guards : null;
    }

    void openReceipts(java.nio.file.Path directory) {
        guards.attach(directory);
        receipts.attach(directory, this, (site, depot) -> place(site, required(site), depot, () -> true, true));
        refunds.attach(directory, this);
    }
    private final Map<UUID, Long> deferredDeaths = new LinkedHashMap<>();

    static Optional<SettlementData> get(MinecraftServer server) {
        if (!AfterfallConfig.ALPHA4_SETTLEMENTS.get()) return Optional.empty();
        var data = fromStorage(server.overworld().getDataStorage());
        if (data.isEmpty()) return data;
        var directory = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("data");
        var ledger = data.get();
        if (server.isSingleplayer()) ledger.activate(server.overworld(),directory,
                server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("afterfall_resident_history"));
        else ledger.openReceipts(directory.resolve("afterfall_deliveries"));
        return ledger.readable ? data : Optional.empty();
    }

    static boolean confirmedDead(MinecraftServer server, UUID id) {
        if (!AfterfallConfig.ALPHA4_SETTLEMENTS.get()) return false;
        var active = get(server);
        // A held ledger cannot run, but its independently validated tombstones remain authoritative.
        var ledger = active.orElseGet(() -> server.overworld().getDataStorage().computeIfAbsent(FACTORY, FILE_NAME));
        if (!ledger.readable && server.isSingleplayer())
            ledger.losses.readHeld(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT));
        return ledger.losses.contains(id);
    }

    private boolean activated;
    private void activate(net.minecraft.server.level.ServerLevel level, java.nio.file.Path directory,
                          java.nio.file.Path witness) {
        if (!readable || activated) return;
        losses.validate(directory.resolve("afterfall_resident_deaths"), witness, this);
        if (!readable) return;
        activated = true;
        // Paid transport is proven against the saved assignment before removing the deceased worker.
        openReceipts(directory.resolve("afterfall_deliveries"));
        losses.cleanup(this,level);
    }

    /** Resolve on demand by vanilla UUID. Never retain entity references or create a replacement on load. */
    static Optional<Survivor> resolve(AbstractVillager villager) {
        return liveData(villager).flatMap(data -> data.roster.survivor(villager.getUUID()));
    }

    static boolean canCommand(UUID player, Responder guard) {
        Role role = switch (guard.role) {
            case POLICE -> Role.POLICE;
            case SOLDIER -> Role.MILITARY;
            default -> null;
        };
        if (role == null) return false;
        var data = liveData(guard).orElse(null);
        return data != null && data.roster.canCommand(player, guard.getUUID(), role);
    }

    static boolean register(Villager villager, Role role, Skills skills, Needs needs, Personality personality) {
        return liveData(villager).map(data -> data.register(villager.getUUID(), role, skills, needs, personality))
                .orElse(false);
    }

    static boolean recruit(Villager villager, UUID home) {
        return liveData(villager).map(data -> data.recruit(villager.getUUID(), home)).orElse(false);
    }

    static Offer offer(AbstractVillager villager, UUID player) {
        var data = liveData(villager).orElse(null);
        if (data == null || data.losses.contains(villager.getUUID())) return Offer.UNAVAILABLE;
        Role role = Role.CIVILIAN;
        if (villager instanceof Responder staff) {
            if (data.roster.survivor(staff.getUUID()).flatMap(Survivor::settlement).isPresent()) return Offer.MEMBER;
            if (!staff.canTransfer()) return Offer.UNAVAILABLE;
            role = staff.role == Responder.Role.POLICE ? Role.POLICE : Role.MILITARY;
        } else if (!(villager instanceof Villager)) {
            return Offer.UNAVAILABLE;
        }
        Offer result = data.roster.offer(player, villager.getUUID(), villager.getBlockX(), villager.getBlockZ(), role);
        if (result == Offer.FOUNDED || result == Offer.JOINED) {
            data.setDirty();
            data.enroll(villager.getUUID(), villager.level().getGameTime());
            if (villager instanceof Responder staff) staff.leavePost();
        }
        return result;
    }

    private static Optional<SettlementData> liveData(AbstractVillager villager) {
        if (!(villager.level() instanceof ServerLevel level) || !level.getServer().isSameThread()
                || !villager.isAlive() || level.getEntity(villager.getUUID()) != villager) {
            return Optional.empty();
        }
        return get(level.getServer());
    }

    static Optional<SettlementData> fromStorage(DimensionDataStorage storage) {
        var data = storage.computeIfAbsent(FACTORY, FILE_NAME);
        return data.readable ? Optional.of(data) : Optional.empty();
    }

    List<Settlement> settlements() {
        return roster.settlements();
    }

    List<Survivor> survivors() {
        return roster.survivors();
    }

    boolean found(UUID id, Owner kind, UUID owner, int x, int z, Optional<Project> project) {
        return changed(readable && roster.found(new Settlement(id, kind, owner, x, z, project)));
    }

    boolean register(UUID id, Role role, Skills skills, Needs needs, Personality personality) {
        return changed(readable && !losses.contains(id) && roster.register(new Survivor(id, role, skills, needs, personality, Optional.empty())));
    }

    boolean recruit(UUID id, UUID home) {
        return changed(readable && !losses.contains(id) && roster.recruit(id, home));
    }

    boolean sponsor(UUID founder, int x, int z, long now) {
        if (losses.contains(founder)) return false;
        if (!readable || placing || now < 0 || !roster.foundCamp(UUID.randomUUID(), founder, x, z)) return false;
        rations.put(founder, new Ration(1, now, false));
        return changed(true);
    }

    void stopTrading(UUID founder, long now) {
        var site = civilianHome(founder);
        if (site != null && site.owner().equals(founder) && camps.get(site).safe(now)) {
            camps.close(site, now);
            setDirty();
        }
    }

    boolean establish(long seed, CampHistory.Site location, CampHistory.Past past, int x, int z, long now) {
        var id = location.identity(seed, 0);
        if (!readable || placing || now < 0 || origins.firstDay(seed, location) != 0 || settlement(id) != null
                || settlements().stream().anyMatch(s -> Math.hypot(s.x() - x, s.z() - z) < 64)) return false;
        var completed = new java.util.EnumMap<Construction.Plan, Integer>(Construction.Plan.class);
        for (var plan : past.buildings()) completed.merge(plan, 1, Integer::sum);
        if (past.stock().building() || !completed.equals(past.stock().growth().counts())) return false;
        if (past.residents() == 0) return changed(origins.record(id, x, z, past));
        for (int i = 1; i <= past.residents(); i++) {
            if (losses.contains(location.identity(seed, i)) || roster.survivor(location.identity(seed, i)).isPresent()) return false;
        }
        if (!roster.foundCamp(id, location.identity(seed, 1), x, z)) return false;
        var site = settlement(id);
        for (int i = 1; i <= past.residents(); i++) {
            var person = location.identity(seed, i);
            if (i != 1) {
                var traits = Personality.values();
                roster.register(new Survivor(person, Role.CIVILIAN, Role.CIVILIAN.initial, new Needs(0, 0, 0),
                        traits[Math.floorMod(person.hashCode(), traits.length)], Optional.of(id)));
            }
            rations.put(person, new Ration(0, now, false));
        }
        // The arrival transaction placed every paid building before registering this camp.
        camps.put(site, past.stock().observe(past.residents(), null, now));
        return changed(origins.record(id, x, z, past));
    }

    boolean foundIndependent(UUID founder, int x, int z, long now) {
        if (losses.contains(founder)) return false;
        if (!readable || placing || now < 0 || !roster.foundCamp(UUID.randomUUID(), founder, x, z)) return false;
        rations.put(founder, new Ration(0, now, false));
        return changed(true);
    }

    Settlement memberHome(UUID id) {
        return roster.survivor(id).flatMap(Survivor::settlement).map(roster::settlement).orElse(null);
    }

    boolean uniformed(UUID id) {
        return roster.survivor(id).filter(person -> person.role() != Role.CIVILIAN).isPresent();
    }

    void enroll(UUID id, long now) {
        if (readable && !placing && now >= 0 && !rations.containsKey(id) && memberHome(id) != null) {
            rations.put(id, new Ration(0, now, false));
            setDirty();
        }
    }

    boolean deposit(Settlement site, UUID owner, long now) {
        if (!readable || placing || now < 0 || !roster.current(site) || !camps.deposit(site, owner)) return false;
        for (var person : survivors()) {
            if (person.settlement().filter(site.id()::equals).isPresent()) enroll(person.id(), now);
        }
        return changed(true);
    }

    boolean joinCamp(Settlement site, UUID id, long now) {
        return joinCamp(site, id, now, Role.CIVILIAN);
    }

    boolean joinCamp(Settlement site, UUID id, long now, Role role) {
        if (losses.contains(id)) return false;
        if (!readable || placing || !roster.current(site) || site.kind() != Owner.FACTION || now < 0) return false;
        var stock = camps.get(site);
        int residents = roster.population(site.id());
        if (!stock.safe(now) || residents >= stock.growth().beds()
                || stock.food() < Math.min(CampStock.Good.FOOD.cap, residents + 2)) return false;
        // A full pantry can precede the next meal tick. Feed existing residents before admitting another.
        if (role != Role.CIVILIAN && !CampGuard.vacancy(site, stock, survivors())) return false;
        if (roster.survivors().stream().anyMatch(resident -> resident.settlement().filter(site.id()::equals).isPresent()
                && resident.needs().hunger() >= Ration.MEAL)) return false;
        var traits = Personality.values();
        var person = new Survivor(id, role, role.initial, new Needs(0, 0, 0),
                traits[Math.floorMod(id.hashCode(), traits.length)], Optional.of(site.id()));
        if (!roster.register(person)) return false;
        rations.put(id, new Ration(1, now, false));
        camps.put(site, stock.feed().observe(residents + 1, null, now));
        return changed(true);
    }

    void residentKilled(UUID id, long now) {
        var site = memberHome(id);
        if (!readable || site == null) return;
        boolean player = site.kind() == Owner.PLAYER;
        if (!losses.contains(id)) {
            losses.record(id);
            setDirty();
        }
        // Death is confirmed here, even if construction must defer roster cleanup.
        if (losses.contains(id)) guards.confirmedDeath(id);
        // Keep an independent camp's structural owner key until succession is defined.
        if (losses.contains(id) && id.equals(site.owner())) return;
        if (placing) {
            // Finish or reject the current cell before releasing its reservation.
            deferredDeaths.putIfAbsent(id, now);
            return;
        }
        if (!player && !camps.contains(site)) return;
        if (!roster.removeResident(roster.survivor(id).orElseThrow(), losses.contains(id))) return;
        rations.remove(id);
        if (player) {
            boolean delegated = governors.removeOfficeOf(site, id);
            var depot = depot(site);
            // Stock already includes carried and prepared materials. Never refund it twice.
            if (depot != null && (delegated || depot.worker().filter(id::equals).isPresent())) {
                if (governors.managed(site)) governors.release(site, true);
                store(site.id(), depot.assign(Optional.empty()));
            }
        } else {
            camps.put(site, camps.get(site).observe(roster.population(site.id()), CampStock.DANGER, now));
        }
        setDirty();
    }

    Settlement civilianHome(UUID id) {
        var person = roster.survivor(id).orElse(null);
        if (person == null || person.role() != Role.CIVILIAN) return null;
        return person.settlement().map(roster::settlement).orElse(null);
    }

    boolean supply(UUID donor, UUID id, long now) {
        var home = civilianHome(id);
        if (!readable || placing || home == null || now < 0
                || (home.kind() == Owner.PLAYER && !home.owner().equals(donor))) return false;
        var stock = rations.getOrDefault(id, new Ration(0, now, false));
        var next = stock.supply();
        if (stock == next) return false;
        rations.put(id, next.presence(false));
        return changed(true);
    }

    Ration ration(UUID id) {
        return rations.get(id);
    }

    void presence(UUID id, boolean unloaded) {
        var stock = rations.get(id);
        if (stock != null && stock.unloaded() != unloaded) {
            rations.put(id, stock.presence(unloaded));
            setDirty();
        }
    }

    List<UUID> due(long now) {
        return rations.entrySet().stream().filter(e -> !losses.contains(e.getKey()) && now - e.getValue().lastTick() >= Ration.INTERVAL)
                .map(Map.Entry::getKey).toList();
    }

    boolean canWorkAway(UUID id) {
        return rations.containsKey(id) && roster.survivor(id).filter(s -> s.needs().hunger() < Ration.MEAL).isPresent();
    }

    boolean simulate(UUID id, long now, boolean loaded, boolean safe) {
        return simulate(id, now, loaded, safe, false);
    }

    boolean simulate(UUID id, long now, boolean loaded, boolean safe, boolean distantSite) {
        return simulate(id, now, loaded, safe, distantSite, false, null);
    }

    boolean simulate(UUID id, long now, boolean loaded, boolean safe, boolean distantSite,
                     boolean autonomous, Integer survey) {
        var stock = rations.get(id);
        if (!readable || placing || stock == null || (!loaded && !stock.unloaded())) return false;
        var person = roster.survivor(id).orElseThrow();
        var result = stock.step(person.needs(), now, !loaded || safe);
        if (result.stock() == stock) return false;
        var food = result.stock().presence(!loaded);
        var home = memberHome(id);
        if (autonomous && home != null && home.kind() == Owner.FACTION && home.owner().equals(id)) {
            if (disputed(home)) {
                recoverIndependent(home);
                home=memberHome(id);
            }
            var stored=camps.get(home);
            var collected=salvage.collect(home,stored);
            if (stored!=collected) camps.put(home,collected);
            Integer observed = loaded && !safe && !Integer.valueOf(CampStock.DANGER).equals(survey)
                    ? Integer.valueOf(CampStock.UNSAFE) : survey;
            if (camps.turn(roster, home, now, observed, food.bread() == 0, !loaded && distantSite && !disputed(home), depot(home))) {
                food = food.supply();
            }
        } else if (home != null && food.bread() == 0 && (autonomous || home.kind() == Owner.PLAYER)
                && camps.takeMeal(home)) {
            food = food.supply();
        }
        rations.put(id, food);
        roster.needs(person, result.needs());
        // Advance food and construction on the same clock so repeated observations cannot stage extra work.
        if (distantSite && person.role() == Role.CIVILIAN && (!loaded || safe) && canWorkAway(id)) {
            var site = civilianHome(id);
            var depot = depot(site);
            if (depot != null && !disputed(site) && (!governors.managed(site) || governors.permitted(site, who -> ration(who).unloaded()))
                    && (!camps.get(site).building() || (autonomous && camps.get(site).safe(now)))
                    && (!loaded || site.kind() == Owner.FACTION)
                    && depot.worker().filter(id::equals).isPresent()) {
                var prepared = depot.prepare(site);
                store(site.id(), prepared);
                if (!loaded && prepared == depot && site.kind() == Owner.PLAYER) governors.prepareNext(site, depot);
                if (prepared == depot && depot.prepared() == site.queue().getFirst().plan().cells.size()
                        - Construction.completed(site) && camps.get(site).building() && !loaded && autonomous) {
                    camps.put(site, camps.workshop.prepare(site, camps.get(site), now));
                }
            } else if (depot == null && autonomous && !loaded && site.kind() == Owner.FACTION
                    && site.owner().equals(id) && site.queue().isEmpty() && site.project().isEmpty()) {
                camps.put(site, camps.workshop.prepare(site, camps.get(site), now));
            }
        }
        return changed(true);
    }

    boolean advance(UUID home, UUID project, int completed) {
        return changed(readable && roster.advance(home, project, completed));
    }

    boolean enqueue(Settlement site, Construction.Order order) {
        if (disputed(site)) return false;
        if (!readable || placing || assigned(site) || !roster.replace(site, Construction.enqueue(site, order))) return false;
        governors.forgetNotice(site);
        governors.forgetRain(site);
        lots.override(site.id());
        return changed(true);
    }

    CampSalvage.SponsorReturn pendingReturn(Settlement site, UUID donor) {
        return readable && roster.current(site) && site.kind()==Owner.FACTION ? salvage.available(site,donor) : null;
    }

    boolean reclaimReturn(Settlement site, UUID donor, CampSalvage.SponsorReturn expected) {
        return changed(!placing && expected!=null && !disputed(site) && pendingReturn(site,donor)==expected
                && refunds.commit(new RefundJournal.Credit(site.id(), site.owner(), expected.order(), donor,
                        expected.x(), expected.y(), expected.z(), expected.stone(), true))
                && salvage.collectReturn(site,donor,expected));
    }

    boolean fundWall(Settlement site, Construction.Order order, Depot stock) {
        if (disputed(site) || salvage.blocked(order) || refunds.recorded(site, order.id())) return false;
        if (!readable || placing || site.kind() != Owner.FACTION || !site.queue().isEmpty()
                || depot(site) != null || order.plan() != Construction.Plan.BARRICADE_V1
                || stock.ready() || stock.sponsor().isEmpty() || !rations.containsKey(site.owner())) return false;
        var next = Construction.enqueue(site, order);
        if (next == site || !valid(next, stock) || !roster.replace(site, next)) return false;
        store(site.id(), stock);
        return changed(true);
    }

    boolean expand(Settlement site, Construction.Order order, int groundY, long now) {
        var stock = camps.get(site);
        var kit = camps.workshop.first(site);
        if (!readable || placing || !roster.current(site) || site.kind() != Owner.FACTION || stock.building()
                || disputed(site) || salvage.blocked(order) || refunds.recorded(site, order.id())
                || !stock.safe(now) || !site.queue().isEmpty()
                || (kit == null ? !stock.ready() || stock.plan() != order.plan()
                        : kit.plan() != order.plan() || !kit.id().equals(order.id()))
                || depot(site) != null || !canWorkAway(site.owner())
                || Math.hypot(order.x() - site.x(), order.z() - site.z()) > stock.growth().radius()) return false;
        var next = Construction.enqueue(site, order);
        if (next == site || !roster.replace(site, next)) return false;
        var plan = order.plan();
        if (kit != null) camps.workshop.transfer(site, kit);
        camps.put(site, kit == null ? stock.commit() : stock.activate(plan));
        store(site.id(), new Depot(site.x(), groundY, site.z(), plan.remaining(Construction.Material.COBBLESTONE, 0),
                plan.remaining(Construction.Material.OAK_LOG, 0), plan.remaining(Construction.Material.OAK_PLANKS, 0),
                Optional.of(site.owner()), false, kit == null ? 0 : kit.prepared(), Optional.empty()));
        return changed(true);
    }

    boolean reclaim(Settlement site, UUID donor, Depot expected) {
        if (disputed(site)) return false;
        if (!readable || placing || expected == null || depot(site) != expected || site.kind() != Owner.FACTION
                || expected.sponsor().filter(donor::equals).isEmpty() || !roster.current(site)
                || site.queue().size()!=1 || !valid(site,expected)
                || !refunds.commit(new RefundJournal.Credit(site.id(), site.owner(), site.queue().getFirst().id(),
                        donor, expected.x(), expected.y(), expected.z(), expected.stone(), false))
                || !roster.replace(site, Construction.cancel(site, 0))) return false;
        depots.remove(site.id());
        return changed(true);
    }

    // Delivery proofs have already advanced any paid prefix. Retire only the exact old
    // balance, never the next construction order that may now occupy the same depot.
    boolean reconcileReturn(RefundJournal.Credit credit) {
        var site = settlement(credit.site());
        boolean active = site.queue().stream().anyMatch(o -> o.id().equals(credit.order()));
        if (active && credit.retired()) {
            // A still older cut may precede salvage. Require the same pending delivery proof.
            var original = depot(site);
            if (original == null || original.sponsor().filter(credit.donor()::equals).isEmpty()
                    || original.x()!=credit.x() || original.y()!=credit.y() || original.z()!=credit.z()
                    || receipts.uncertainThrough(site, original) != 3 - credit.stone()) return false;
            recoverIndependent(site);
            site = settlement(credit.site());
            if (!site.queue().isEmpty() || salvage.byOrder(credit.order()) == null) return false;
            active = false;
        }
        var due = salvage.byOrder(credit.order());
        if (active) {
            var stock = depot(site);
            return !credit.retired() && stock != null && credit.stone() == stock.stone()
                    && reclaim(site, credit.donor(), stock);
        }
        if (due == null) return true;
        if (!credit.retired() || !salvage.consumeRecorded(credit)) return false;
        return changed(true);
    }

    boolean cancel(Settlement site, int index) {
        if (disputed(site)) return false;
        if (!readable || placing || (site.kind() == Owner.FACTION && assigned(site))
                || !roster.replace(site, Construction.cancel(site, index))) return false;
        lots.cancel(site.id(),site.queue().get(index).id());
        governors.cancel(site, index);
        if (assigned(site) && !governors.managed(site))
            store(site.id(), depot(site).assign(Optional.empty()));
        return changed(true);
    }

    Depot depot(Settlement site) {
        return depots.get(site.id());
    }

    boolean assigned(Settlement site) {
        return depot(site) != null && depot(site).worker().isPresent();
    }

    List<UUID> deliverySites() {
        return List.copyOf(depots.keySet());
    }

    Settlement settlement(UUID id) {
        return roster.settlement(id);
    }

    private boolean valid(Settlement site, Depot depot) {
        if (site == null
                || Math.hypot((double) depot.x() - site.x(), (double) depot.z() - site.z()) > 32) return false;
        if (site.kind() == Owner.FACTION) {
            var stock = camps.get(site);
            if (stock.building() == depot.sponsor().isPresent() || depot.worker().filter(site.owner()::equals).isEmpty()
                    || site.queue().size() != 1) return false;
            var plan = site.queue().getFirst().plan();
            if (plan != (stock.building() ? stock.plan() : Construction.Plan.BARRICADE_V1)) return false;
            for (var material : Construction.Material.values()) {
                if (depot.count(material) != plan.remaining(material, Construction.completed(site))) return false;
            }
        } else if (depot.sponsor().isPresent()) return false;
        if (depot.worker().isEmpty()) return true;
        var person = roster.survivor(depot.worker().get()).orElse(null);
        return person != null && person.role() == Role.CIVILIAN && person.skills().construction() > 0
                && person.settlement().filter(site.id()::equals).isPresent() && !site.queue().isEmpty()
                && depot.covers(site, depot.carrying() ? 1 : depot.prepared());
    }

    static Construction.Material required(Settlement site) {
        return site.queue().getFirst().plan().cells.get(Construction.completed(site)).material();
    }

    boolean mutable(Settlement site) {
        return readable && !placing && roster.current(site) && !losses.contains(site.owner());
    }

    boolean update(Settlement site, Depot before, Depot after) {
        if (disputed(site)) return false;
        if (!readable || placing || !roster.current(site) || before != depot(site)
                || before == after || !valid(site, after)) return false;
        if (before != null && !before.worker().equals(after.worker())) governors.release(site, true);
        store(site.id(), after);
        return changed(true);
    }

    private void store(UUID id, Depot depot) {
        if (depot.worker().isEmpty() && depot.stone() + depot.logs() + depot.planks() == 0) depots.remove(id);
        else depots.put(id, depot);
    }

    // NeoForge placement callbacks can re-enter the command handler. Never charge a stale step.
    boolean work(Settlement site, Construction.Material offered, BooleanSupplier place) {
        return !assigned(site) && place(site, offered, null, place, false);
    }

    boolean deliver(Settlement site, Depot trip, BooleanSupplier place) {
        return trip != null && trip == depot(site) && trip.ready() && roster.current(site)
                && (!governors.managed(site) || governors.permitted(site, who -> true))
                && place(site, required(site), trip, place, false);
    }

    private boolean place(Settlement site, Construction.Material offered, Depot trip, BooleanSupplier place, boolean replay) {
        if (disputed(site)) return false;
        if (!readable || placing || !roster.current(site) || site.queue().isEmpty()) return false;
        var next = Construction.next(site, site.project().orElseThrow(), offered);
        if (next == site) return false;
        placing = true;
        try {
            if (!replay && !(trip == null ? place.getAsBoolean() : receipts.record(site, trip, place))) return false;
            if (!roster.replace(site, next)) return false;
            if (trip != null) {
                var remaining = replay ? trip.payRecorded(offered) : trip.delivered(offered);
                if (next.queue().isEmpty() && camps.get(site).building()) camps.put(site, camps.get(site).finish());
                boolean finished = governors.managed(site) && site.queue().size() != next.queue().size();
                if (finished) remaining = governors.finishHead(site, next, remaining, replay);
                store(site.id(), next.queue().isEmpty() ? remaining.assign(Optional.empty()) : remaining);
            }
            return changed(true);
        } finally {
            placing = false;
            if (!deferredDeaths.isEmpty()) {
                deferredDeaths.forEach(this::residentKilled);
                deferredDeaths.clear();
            }
        }
    }

    private boolean changed(boolean accepted) {
        if (accepted) setDirty();
        return accepted;
    }

    // Same NBT envelope as vanilla. Never expose a partially compressed file as the current ledger.
    @Override
    public void save(java.io.File file, HolderLookup.Provider registries) {
        if (!isDirty() || !readable) return;
        boolean marked = losses.flushPending();
        var target = file.toPath().toAbsolutePath();
        try {
            var envelope = new CompoundTag();
            envelope.put("data", save(new CompoundTag(), registries));
            net.minecraft.nbt.NbtUtils.addCurrentDataVersion(envelope);
            var temp = java.nio.file.Files.createTempFile(target.getParent(), "afterfall-ledger-", ".tmp");
            try {
                net.minecraft.nbt.NbtIo.writeCompressed(envelope, temp);
                try (var out = java.nio.channels.FileChannel.open(temp, java.nio.file.StandardOpenOption.WRITE)) {
                    out.force(true);
                }
                java.nio.file.Files.move(temp, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                setDirty(!marked);
            } finally { java.nio.file.Files.deleteIfExists(temp); }
        } catch (java.io.IOException | SecurityException failure) {
            LogUtils.getLogger().error("Keeping previous settlement checkpoint. Will retry on save.", failure);
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (!readable) throw new IllegalStateException("Cannot overwrite unreadable settlement data");
        tag.putInt("Version", SaveVersion.CURRENT);
        camps.save(tag);
        salvage.save(tag);
        origins.save(tag);
        governors.save(tag);
        guards.save(tag);
        receipts.savePermitHolds(tag);
        warehouse.save(tag);
        losses.save(tag);
        lots.save(tag);
        reports.save(tag);
        tag.put("Settlements", SITE.listOf().encodeStart(NbtOps.INSTANCE, settlements()).getOrThrow());
        tag.put("Survivors", PERSON.listOf().encodeStart(NbtOps.INSTANCE, survivors()).getOrThrow());
        if (!depots.isEmpty()) tag.put("Depots", DEPOTS.encodeStart(NbtOps.INSTANCE, depots).getOrThrow());
        if (!rations.isEmpty()) tag.put("Rations", RATIONS.encodeStart(NbtOps.INSTANCE, rations).getOrThrow());
        return tag;
    }

    static SettlementData load(CompoundTag tag, HolderLookup.Provider registries) {
        var data = new SettlementData();
        try {
            if (tag.getInt("Version") != SaveVersion.CURRENT) throw new IllegalArgumentException("Unknown version");
            var sites = SITE.listOf().parse(NbtOps.INSTANCE, tag.get("Settlements")).getOrThrow();
            var people = PERSON.listOf().parse(NbtOps.INSTANCE, tag.get("Survivors")).getOrThrow();
            for (Settlement site : sites) {
                if (!data.roster.found(site)) throw new IllegalArgumentException("Duplicate settlement");
            }
            for (Survivor person : people) {
                if (!data.roster.register(person)) throw new IllegalArgumentException("Duplicate or orphan survivor");
            }
            if (tag.contains("Rations")) {
                RATIONS.parse(NbtOps.INSTANCE, tag.get("Rations")).getOrThrow().forEach((id, stock) -> {
                    if (data.memberHome(id) == null) throw new IllegalArgumentException("Orphan ration");
                    data.rations.put(id, stock);
                });
            }
            data.camps.load(tag, data);
            data.camps.workshop.load(tag, data);
            if (tag.contains("Depots")) {
                DEPOTS.parse(NbtOps.INSTANCE, tag.get("Depots")).getOrThrow().forEach((id, depot) -> {
                    if (!data.valid(data.settlement(id), depot)) throw new IllegalArgumentException("Invalid depot");
                    data.store(id, depot);
                });
            }
            data.camps.verifyOrders(data);
            for (var site : sites) {
                // Legacy manual queues have no enrolled founder. A sponsored wall always
                // has one, while the camp's own active orders are checked by verifyOrders.
                if (site.kind() == Owner.FACTION && data.rations.containsKey(site.owner())
                        && site.queue().size() == 1
                        && site.queue().getFirst().plan() == Construction.Plan.BARRICADE_V1 && !data.assigned(site))
                    throw new IllegalArgumentException("Missing funded camp depot");
            }
            data.origins.load(tag, data);
            data.governors.load(tag);
            data.guards.load(tag);
            data.receipts.loadPermitHolds(tag,data);
            data.warehouse.load(tag);
            data.losses.load(tag);
            data.lots.load(tag);
            data.reports.load(tag);
            data.salvage.load(tag,data);
            return data;
        } catch (RuntimeException error) {
            LogUtils.getLogger().warn("Settlement data unavailable. Leaving original file untouched.", error);
            var blocked = new SettlementData();
            blocked.readable = false;
            return blocked;
        }
    }
}
