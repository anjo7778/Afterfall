package dev.afterfall;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Server-thread model. The survivor row is the sole membership index across all settlements. */
final class SettlementRoster {
    enum Owner { PLAYER, FACTION }
    enum Personality { CAUTIOUS, BOLD, PRACTICAL }

    record Skills(int construction, int policing, int combat) {
        Skills {
            check(construction, 10);
            check(policing, 10);
            check(combat, 10);
        }
    }

    enum Role {
        CIVILIAN(new Skills(6, 1, 1)),
        POLICE(new Skills(2, 7, 4)),
        MILITARY(new Skills(2, 3, 8));

        final Skills initial;
        Role(Skills initial) {
            this.initial = initial;
        }
    }

    // Higher numbers mean more unmet need.
    record Needs(int hunger, int thirst, int fatigue) {
        Needs {
            check(hunger, 100);
            check(thirst, 100);
            check(fatigue, 100);
        }
    }

    record Survivor(UUID id, Role role, Skills skills, Needs needs, Personality personality,
                    Optional<UUID> settlement) {
        Survivor {
            Objects.requireNonNull(id);
            Objects.requireNonNull(role);
            Objects.requireNonNull(skills);
            Objects.requireNonNull(needs);
            Objects.requireNonNull(personality);
            Objects.requireNonNull(settlement);
        }

        Survivor join(UUID home) {
            return new Survivor(id, role, skills, needs, personality, Optional.of(home));
        }
    }

    record Project(UUID id, String blueprint, int completed, int required) {
        Project {
            Objects.requireNonNull(id);
            if (blueprint.isBlank() || required < 1) throw new IllegalArgumentException("Invalid project");
            check(completed, required);
        }
    }

    record Settlement(UUID id, Owner kind, UUID owner, int x, int z, Optional<Project> project,
                      List<Construction.Order> queue) {
        Settlement(UUID id, Owner kind, UUID owner, int x, int z, Optional<Project> project) {
            this(id, kind, owner, x, z, project, List.of());
        }

        Settlement {
            Objects.requireNonNull(id);
            Objects.requireNonNull(kind);
            Objects.requireNonNull(owner);
            Objects.requireNonNull(project);
            queue = List.copyOf(queue);
            Construction.validate(queue, project);
        }
    }

    private final Map<UUID, Settlement> homes = new LinkedHashMap<>();
    private final Map<UUID, Survivor> people = new LinkedHashMap<>();

    Settlement settlement(UUID id) {
        return homes.get(id);
    }

    List<Settlement> settlements() {
        return List.copyOf(homes.values());
    }

    Optional<Survivor> survivor(UUID id) {
        return Optional.ofNullable(people.get(id));
    }

    boolean canCommand(UUID player, UUID id, Role role) {
        Survivor survivor = people.get(id);
        if (survivor == null || role == Role.CIVILIAN || survivor.role() != role) return false;
        Settlement home = homes.get(survivor.settlement().orElse(null));
        return home != null && home.kind() == Owner.PLAYER && home.owner().equals(player);
    }

    List<Survivor> survivors() {
        return List.copyOf(people.values());
    }

    boolean found(Settlement home) {
        return !conflicts(home) && homes.putIfAbsent(home.id(), home) == null;
    }

    private boolean conflicts(Settlement home) {
        if (home.queue().isEmpty()) return false;
        for (var other : homes.values()) {
            if (other.id().equals(home.id())) continue;
            for (var order : home.queue()) {
                if (other.queue().stream().anyMatch(order::conflicts)) return true;
            }
        }
        return false;
    }

    boolean replace(Settlement before, Settlement after) {
        return before != after && before.id().equals(after.id()) && homes.get(before.id()) == before
                && !conflicts(after) && homes.replace(before.id(), before, after);
    }

    boolean current(Settlement site) {
        return homes.get(site.id()) == site;
    }

    boolean register(Survivor person) {
        if (person.settlement().isPresent() && !homes.containsKey(person.settlement().get())) return false;
        return people.putIfAbsent(person.id(), person) == null;
    }

    // A sponsored founder is the faction leader, never a member of the sponsor's settlement.
    boolean foundCamp(UUID id, UUID founder, int x, int z) {
        if (people.containsKey(founder) || homes.values().stream().anyMatch(home ->
                Math.hypot((double) x - home.x(), (double) z - home.z()) < 32)) return false;
        var person = new Survivor(founder, Role.CIVILIAN, Role.CIVILIAN.initial, new Needs(0, 0, 0),
                Personality.values()[Math.floorMod(founder.hashCode(), Personality.values().length)], Optional.of(id));
        if (!found(new Settlement(id, Owner.FACTION, founder, x, z, Optional.empty()))) return false;
        people.put(founder, person);
        return true;
    }

    int population(UUID home) {
        return (int) people.values().stream().filter(p -> p.settlement().filter(home::equals).isPresent()).count();
    }

    boolean removeResident(Survivor person) {
        return removeResident(person, false);
    }

    boolean removeResident(Survivor person, boolean confirmed) {
        var home = person.settlement().map(homes::get).orElse(null);
        return home != null && !home.owner().equals(person.id())
                && (confirmed || home.kind() == Owner.FACTION || person.role() == Role.CIVILIAN)
                && people.remove(person.id(), person);
    }

    void needs(Survivor person, Needs needs) {
        people.replace(person.id(), person, new Survivor(person.id(), person.role(), person.skills(), needs,
                person.personality(), person.settlement()));
    }

    enum Offer { FOUNDED, JOINED, MEMBER, AMBIGUOUS, UNAVAILABLE }

    // Resolve the destination before mutating either map. Never guess between two owned sites.
    Offer offer(UUID player, UUID id, int x, int z) {
        return offer(player, id, x, z, Role.CIVILIAN);
    }

    Offer offer(UUID player, UUID id, int x, int z, Role source) {
        Objects.requireNonNull(source);
        Objects.requireNonNull(player);
        Objects.requireNonNull(id);
        Survivor person = people.get(id);
        if (person != null && person.settlement().isPresent()) return Offer.MEMBER;
        // Legacy villagers can already have trained profiles. Uniformed personnel must match their type.
        if (source != Role.CIVILIAN && person != null && person.role() != source) return Offer.UNAVAILABLE;
        Settlement destination = null;
        for (Settlement site : homes.values()) {
            if (site.kind() != Owner.PLAYER || !site.owner().equals(player)) continue;
            if (destination != null) return Offer.AMBIGUOUS;
            destination = site;
        }
        if (person == null) {
            Personality[] traits = Personality.values();
            person = new Survivor(id, source, source.initial, new Needs(0, 0, 0),
                    traits[Math.floorMod(id.hashCode(), traits.length)], Optional.empty());
        }
        boolean founding = destination == null;
        if (founding) {
            destination = new Settlement(UUID.randomUUID(), Owner.PLAYER, player, x, z, Optional.empty());
            if (!found(destination)) return Offer.UNAVAILABLE;
        }
        people.put(id, person.join(destination.id()));
        return founding ? Offer.FOUNDED : Offer.JOINED;
    }

    boolean recruit(UUID id, UUID home) {
        Survivor person = people.get(id);
        if (person == null || person.settlement().isPresent() || !homes.containsKey(home)) return false;
        people.put(id, person.join(home));
        return true;
    }

    // A checkpoint from the executor is absolute. Replaying it cannot spend work twice.
    boolean advance(UUID home, UUID project, int completed) {
        Settlement site = homes.get(home);
        if (site == null || !site.queue().isEmpty() || site.project().isEmpty()) return false;
        Project current = site.project().get();
        if (!current.id().equals(project) || completed <= current.completed() || completed > current.required()) {
            return false;
        }
        Project next = new Project(project, current.blueprint(), completed, current.required());
        homes.put(home, new Settlement(home, site.kind(), site.owner(), site.x(), site.z(), Optional.of(next)));
        return true;
    }

    private static void check(int value, int maximum) {
        if (value < 0 || value > maximum) throw new IllegalArgumentException("Out of range " + value);
    }
}
