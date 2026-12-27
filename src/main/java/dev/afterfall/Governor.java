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
        ahead.remove(site.id());
        offices.remove(site.id());
        data.setDirty();
        return true;
    }

    // Remove only the matching office. Return whether it controlled the current assignment.
    boolean removeOfficeOf(Settlement site, UUID citizen) {
        var current = office(site);
        if (current == null || !current.citizen().equals(citizen)) return false;
        ahead.remove(site.id());
        offices.remove(site.id());
        return current.order() != null;
    }

    // Called in the same mutation as cancellation, direct worker changes or completion.
    void release(Settlement site, boolean override) {
        ahead.remove(site.id());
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
        if (data.disputed(site)) return new Review("interrupted delivery, stock held", null);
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

    // Planning credit only. Both bills remain in the depot until live placements commit.
    private record Ahead(Construction.Order target, int cells) {}
    private final Map<UUID, Ahead> ahead = new LinkedHashMap<>();

    private boolean fundedPair(Settlement site, Depot depot) {
        if (depot == null || site.queue().size() < 2 || !managed(site)
                || !office(site).order().equals(site.queue().getFirst().id())
                || !shell(site.queue().get(1).plan()) || depot.worker().isEmpty()) return false;
        var head = site.queue().getFirst().plan();
        int built = Construction.completed(site);
        if (depot.prepared() != head.cells.size() - built) return false;
        for (var material : Construction.Material.values()) {
            if (depot.count(material) < head.remaining(material, built)
                    + site.queue().get(1).plan().remaining(material, 0)) return false;
        }
        return true;
    }

    // Called only from the assigned unloaded builder's successful ration step.
    void prepareNext(Settlement site, Depot depot) {
        if (!fundedPair(site, depot) || office(site).mode() != Mode.AUTO) return;
        var target = site.queue().get(1);
        var old = ahead.get(site.id());
        int count = old != null && target.equals(old.target()) ? old.cells() : 0;
        if (count < target.plan().cells.size()) ahead.put(site.id(), new Ahead(target, count + 1));
    }

    Depot finishHead(Settlement site, Settlement next, Depot remaining, boolean replay) {
        var staged = ahead.remove(site.id());
        var current = office(site);
        if (staged != null && (replay || current.mode() == Mode.AUTO) && fundedPair(site, data.depot(site))
                && !next.queue().isEmpty() && staged.target().equals(next.queue().getFirst())
                && remaining.covers(next, staged.cells())) {
            offices.put(site.id(), new Office(current.citizen(), current.mode(), staged.target().id()));
            return new Depot(remaining.x(), remaining.y(), remaining.z(), remaining.stone(),
                    remaining.logs(), remaining.planks(), remaining.worker(), false, staged.cells(), Optional.empty());
        }
        release(site, false);
        return remaining.assign(Optional.empty());
    }

    private void saveNext(UUID site, CompoundTag row) {
        var staged = ahead.get(site);
        if (staged == null) return;
        var order = staged.target();
        row.putUUID("NextOrder", order.id());
        row.putString("NextPlan", order.plan().key);
        row.putIntArray("NextPlot", new int[]{order.x(), order.y(), order.z()});
        row.putInt("NextCells", staged.cells());
    }

    private void loadNext(Settlement site, CompoundTag row) {
        if (!row.hasUUID("NextOrder") || !row.contains("NextCells", Tag.TAG_INT)
                || !fundedPair(site, data.depot(site))) return;
        var order = site.queue().get(1);
        int cells = row.getInt("NextCells");
        if (order.id().equals(row.getUUID("NextOrder")) && order.plan().key.equals(row.getString("NextPlan"))
                && java.util.Arrays.equals(row.getIntArray("NextPlot"), new int[]{order.x(), order.y(), order.z()})
                && cells > 0 && cells <= order.plan().cells.size()) {
            ahead.put(site.id(), new Ahead(order, cells));
        }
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
            saveNext(site, row);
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
            loadNext(site, row);
        }
    }
}
