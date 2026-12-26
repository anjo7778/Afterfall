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
    private static final Codec<Construction.Order> ORDER = RecordCodecBuilder.create(b -> b.group(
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

    private final SettlementRoster roster = new SettlementRoster();
    private boolean readable = true;
    private boolean placing;

    static Optional<SettlementData> get(MinecraftServer server) {
        if (!AfterfallConfig.ALPHA4_SETTLEMENTS.get()) return Optional.empty();
        return fromStorage(server.overworld().getDataStorage());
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
        if (data == null) return Offer.UNAVAILABLE;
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
        return changed(readable && roster.register(new Survivor(id, role, skills, needs, personality, Optional.empty())));
    }

    boolean recruit(UUID id, UUID home) {
        return changed(readable && roster.recruit(id, home));
    }

    boolean sponsor(UUID founder, int x, int z, long now) {
        if (!readable || placing || now < 0 || !roster.foundCamp(UUID.randomUUID(), founder, x, z)) return false;
        rations.put(founder, new Ration(1, now, false));
        return changed(true);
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
        return rations.entrySet().stream().filter(e -> now - e.getValue().lastTick() >= Ration.INTERVAL)
                .map(Map.Entry::getKey).toList();
    }

    boolean simulate(UUID id, long now, boolean loaded, boolean safe) {
        return simulate(id, now, loaded, safe, false);
    }

    boolean simulate(UUID id, long now, boolean loaded, boolean safe, boolean distantSite) {
        var stock = rations.get(id);
        if (!readable || placing || stock == null || (!loaded && !stock.unloaded())) return false;
        var person = roster.survivor(id).orElseThrow();
        var result = stock.step(person.needs(), now, !loaded || safe);
        if (result.stock() == stock) return false;
        rations.put(id, result.stock().presence(!loaded));
        roster.needs(person, result.needs());
        // Advance food and construction on the same clock so repeated observations cannot stage extra work.
        if (!loaded && distantSite && result.needs().hunger() < 20) {
            var site = civilianHome(id);
            var depot = depot(site);
            if (depot != null && depot.worker().filter(id::equals).isPresent()) {
                store(site.id(), depot.prepare(site));
            }
        }
        return changed(true);
    }

    boolean advance(UUID home, UUID project, int completed) {
        return changed(readable && roster.advance(home, project, completed));
    }

    boolean enqueue(Settlement site, Construction.Order order) {
        return readable && !placing && !assigned(site) && changed(roster.replace(site, Construction.enqueue(site, order)));
    }

    boolean fundWall(Settlement site, Construction.Order order, Depot stock) {
        if (!readable || placing || site.kind() != Owner.FACTION || !site.queue().isEmpty()
                || depot(site) != null || order.plan() != Construction.Plan.BARRICADE_V1
                || stock.ready() || stock.sponsor().isEmpty() || !rations.containsKey(site.owner())) return false;
        var next = Construction.enqueue(site, order);
        if (next == site || !valid(next, stock) || !roster.replace(site, next)) return false;
        store(site.id(), stock);
        return changed(true);
    }

    boolean reclaim(Settlement site, UUID donor, Depot expected) {
        if (!readable || placing || expected == null || depot(site) != expected || site.kind() != Owner.FACTION
                || expected.sponsor().filter(donor::equals).isEmpty()
                || !roster.replace(site, Construction.cancel(site, 0))) return false;
        depots.remove(site.id());
        return changed(true);
    }

    boolean cancel(Settlement site, int index) {
        if (!readable || placing || (site.kind() == Owner.FACTION && assigned(site))
                || !roster.replace(site, Construction.cancel(site, index))) return false;
        if (assigned(site)) store(site.id(), depot(site).assign(Optional.empty()));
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
            if (depot.sponsor().isEmpty() || depot.worker().filter(site.owner()::equals).isEmpty()
                    || site.queue().size() != 1 || site.queue().getFirst().plan() != Construction.Plan.BARRICADE_V1
                    || depot.stone() != 3 - Construction.completed(site) || depot.logs() != 0 || depot.planks() != 0) {
                return false;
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

    boolean update(Settlement site, Depot before, Depot after) {
        if (!readable || placing || !roster.current(site) || before != depot(site)
                || before == after || !valid(site, after)) return false;
        store(site.id(), after);
        return changed(true);
    }

    private void store(UUID id, Depot depot) {
        if (depot.worker().isEmpty() && depot.stone() + depot.logs() + depot.planks() == 0) depots.remove(id);
        else depots.put(id, depot);
    }

    // NeoForge placement callbacks can re-enter the command handler. Never charge a stale step.
    boolean work(Settlement site, Construction.Material offered, BooleanSupplier place) {
        return !assigned(site) && place(site, offered, null, place);
    }

    boolean deliver(Settlement site, Depot trip, BooleanSupplier place) {
        return trip != null && trip == depot(site) && trip.ready() && roster.current(site)
                && place(site, required(site), trip, place);
    }

    private boolean place(Settlement site, Construction.Material offered, Depot trip, BooleanSupplier place) {
        if (!readable || placing || !roster.current(site) || site.queue().isEmpty()) return false;
        var next = Construction.next(site, site.project().orElseThrow(), offered);
        if (next == site) return false;
        placing = true;
        try {
            if (!place.getAsBoolean() || !roster.replace(site, next)) return false;
            if (trip != null) {
                var remaining = trip.delivered(offered);
                store(site.id(), next.queue().isEmpty() ? remaining.assign(Optional.empty()) : remaining);
            }
            return changed(true);
        } finally {
            placing = false;
        }
    }

    private boolean changed(boolean accepted) {
        if (accepted) setDirty();
        return accepted;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (!readable) throw new IllegalStateException("Cannot overwrite unreadable settlement data");
        tag.putInt("Version", SaveVersion.CURRENT);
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
            if (tag.contains("Depots")) {
                DEPOTS.parse(NbtOps.INSTANCE, tag.get("Depots")).getOrThrow().forEach((id, depot) -> {
                    if (!data.valid(data.settlement(id), depot)) throw new IllegalArgumentException("Invalid depot");
                    data.store(id, depot);
                });
            }
            if (tag.contains("Rations")) {
                RATIONS.parse(NbtOps.INSTANCE, tag.get("Rations")).getOrThrow().forEach((id, stock) -> {
                    if (data.civilianHome(id) == null) throw new IllegalArgumentException("Orphan ration");
                    data.rations.put(id, stock);
                });
            }
            return data;
        } catch (RuntimeException error) {
            LogUtils.getLogger().warn("Settlement data unavailable. Leaving original file untouched.", error);
            var blocked = new SettlementData();
            blocked.readable = false;
            return blocked;
        }
    }
}
