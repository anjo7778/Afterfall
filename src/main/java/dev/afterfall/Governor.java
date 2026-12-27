// Colony Autopilot - Copyright (C) 2026 Backwards - GPL-3.0
// Modified 2026-12-26 for Afterfall. Native founder directives, readiness, staffing and depot accounting.
// See docs/ALPHA4_GOVERNOR.md for source files and changes.
package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** One optional delegation per player settlement. The native queue and depot remain authoritative. */
final class Governor {
    static final int CADENCE = 200;

    enum Mode {
        AUTO("auto"), ADVISORY("advisory"), PAUSED("paused");
        final String key;

        Mode(String key) { this.key = key; }

        static Mode parse(String key) {
            for (var mode : values()) {
                if (mode.key.equals(key)) return mode;
            }
            return PAUSED;
        }
    }

    record Office(UUID citizen, Mode mode, UUID order) {}
    record Review(String reason, UUID builder) {}

    private final SettlementData data;
    private final Map<UUID, Office> offices = new LinkedHashMap<>();

    Governor(SettlementData data) { this.data = data; }

    Office office(Settlement site) { return offices.get(site.id()); }

    boolean managed(Settlement site) {
        return office(site) != null && office(site).order() != null;
    }

    private boolean authorized(Settlement site, UUID founder) {
        return site.kind() == Owner.PLAYER && site.owner().equals(founder) && data.mutable(site);
    }

    boolean appoint(Settlement site, UUID founder, UUID citizen, long now) {
        if (!authorized(site, founder) || data.civilianHome(citizen) != site || now < 0) return false;
        data.enroll(citizen, now);
        var old = office(site);
        offices.put(site.id(), new Office(citizen, Mode.ADVISORY, old == null ? null : old.order()));
        data.setDirty();
        return true;
    }

    boolean setMode(Settlement site, UUID founder, Mode mode) {
        var current = office(site);
        if (current == null || !authorized(site, founder)) return false;
        offices.put(site.id(), new Office(current.citizen(), mode, current.order()));
        data.setDirty();
        return true;
    }

    boolean dismiss(Settlement site, UUID founder) {
        if (!authorized(site, founder) || office(site) == null) return false;
        var depot = data.depot(site);
        if (managed(site) && !data.update(site, depot, depot.assign(Optional.empty()))) return false;
        offices.remove(site.id());
        data.setDirty();
        return true;
    }

    // Remove only the matching office. Return whether it controlled the current assignment.
    boolean removeOfficeOf(Settlement site, UUID citizen) {
        var current = office(site);
        if (current == null || !current.citizen().equals(citizen)) return false;
        offices.remove(site.id());
        return current.order() != null;
    }

    // Called in the same mutation as cancellation, direct worker changes or completion.
    void release(Settlement site, boolean override) {
        var old = office(site);
        if (old != null) offices.put(site.id(), new Office(old.citizen(), override ? Mode.PAUSED : old.mode(), null));
    }

    static boolean shell(Construction.Plan plan) {
        return plan == Construction.Plan.SHELTER_V1 || plan == Construction.Plan.BARRICADE_V1;
    }

    boolean permitted(Settlement site, Predicate<UUID> present) {
        var current = office(site);
        return managed(site) && current.mode() == Mode.AUTO && !site.queue().isEmpty()
                && current.order().equals(site.queue().getFirst().id()) && shell(site.queue().getFirst().plan())
                && ready(site, current.citizen(), present) && data.assigned(site)
                && ready(site, data.depot(site).worker().orElseThrow(), present);
    }

    private boolean ready(Settlement site, UUID id, Predicate<UUID> present) {
        return data.civilianHome(id) == site && data.canWorkAway(id) && present.test(id);
    }

    /** Review is read-only. The founder's first project outranks every later goal, even when blocked. */
    Review review(Settlement site, Predicate<UUID> present) {
        var current = office(site);
        if (current == null) return new Review("no governor", null);
        if (current.mode() == Mode.PAUSED) return new Review("paused", null);
        if (data.assigned(site) && !managed(site)) return new Review("player assignment", null);
        if (!ready(site, current.citizen(), present)) return new Review("governor unavailable or hungry", null);
        if (site.queue().isEmpty()) return new Review("awaiting /afterfall build queue", null);
        var plan = site.queue().getFirst().plan();
        if (!shell(plan)) return new Review("requires player construction", null);
        var depot = data.depot(site);
        for (var material : Construction.Material.values()) {
            int missing = plan.remaining(material, Construction.completed(site)) - (depot == null ? 0 : depot.count(material));
            if (missing > 0) return new Review("supply " + missing + " " + material, null);
        }
        if (managed(site)) {
            var id = depot.worker().orElseThrow();
            return ready(site, id, present) ? new Review("assigned", id) : new Review("builder unavailable or hungry", null);
        }
        // Stable priority and tie-break from GrowthProfiles, applied to local builders instead of hut types.
        return data.survivors().stream().filter(p -> p.skills().construction() > 0 && ready(site, p.id(), present))
                .min(Comparator.comparingInt((Survivor p) -> p.skills().construction()).reversed()
                        .thenComparing(Survivor::id))
                .map(p -> new Review("ready", p.id())).orElse(new Review("no available builder", null));
    }

    boolean dispatch(Settlement site, Predicate<UUID> present) {
        if (!data.mutable(site) || office(site) == null || office(site).mode() != Mode.AUTO || data.assigned(site)) return false;
        var builder = review(site, present).builder();
        if (builder == null) return false;
        var depot = data.depot(site);
        if (!data.update(site, depot, depot.assign(Optional.of(builder)))) return false;
        offices.put(site.id(), new Office(office(site).citizen(), Mode.AUTO, site.queue().getFirst().id()));
        return true;
    }

    void save(CompoundTag tag) {
        if (offices.isEmpty()) return;
        var rows = new ListTag();
        offices.forEach((site, office) -> {
            var row = new CompoundTag();
            row.putUUID("Site", site);
            row.putUUID("Citizen", office.citizen());
            row.putString("Mode", office.mode().key);
            if (office.order() != null) row.putUUID("Order", office.order());
            rows.add(row);
        });
        tag.put("Governors", rows);
    }

    void load(CompoundTag tag) {
        if (!tag.contains("Governors")) return;
        if (!(tag.get("Governors") instanceof ListTag rows)) throw new IllegalArgumentException("Invalid offices");
        for (Tag entry : rows) {
            var row = (CompoundTag) entry;
            var site = data.settlement(row.getUUID("Site"));
            UUID order = row.contains("Order") ? row.getUUID("Order") : null;
            var office = new Office(row.getUUID("Citizen"), Mode.parse(row.getString("Mode")), order);
            if (site == null || site.kind() != Owner.PLAYER || offices.putIfAbsent(site.id(), office) != null
                    || (order != null && (!data.assigned(site) || !order.equals(site.queue().getFirst().id())
                    || !shell(site.queue().getFirst().plan())))) throw new IllegalArgumentException("Invalid delegation");
        }
    }
}
