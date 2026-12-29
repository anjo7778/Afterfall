// Colony Autopilot - Copyright (C) 2026 Backwards - GPL-3.0
// Modified 2026-12-26 for Afterfall. Native founder directives, readiness, staffing and depot accounting.
// Modified 2026-12-29 for single-use founder permission for rain shelter.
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

    // A dirty flag or an NBT serialization is not evidence of a completed disk write.
    // Offices are immutable. A new command replaces the instance even for the same mode.
    private final Map<UUID, Office> restored = new LinkedHashMap<>();
    String modeEvidence(Settlement site) {
        return office(site) != null && office(site) == restored.get(site.id())
                ? "Mode restored from save." : "Mode active. Save unconfirmed. Use Save and Quit before leaving.";
    }

    boolean managed(Settlement site) {
        return office(site) != null && office(site).order() != null;
    }

    private boolean authorized(Settlement site, UUID founder) {
        return site.kind() == Owner.PLAYER && site.owner().equals(founder) && data.mutable(site);
    }

    boolean appoint(Settlement site, UUID founder, UUID citizen, long now) {
        if (!authorized(site, founder) || data.civilianHome(citizen) != site || now < 0) return false;
        data.enroll(citizen, now);
        forgetNotice(site);
        rainPlots.remove(site.id());
        var old = office(site);
        // A replacement must not clear an explicit stop or inherit autonomous authority.
        var mode = old != null && old.mode() == Mode.PAUSED ? Mode.PAUSED : Mode.ADVISORY;
        offices.put(site.id(), new Office(citizen, mode, old == null ? null : old.order()));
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
        forgetNotice(site);
        rainPlots.remove(site.id());
        data.setDirty();
        return true;
    }

    // Remove only the matching office. Return whether it controlled the current assignment.
    boolean removeOfficeOf(Settlement site, UUID citizen) {
        var current = office(site);
        if (current == null || !current.citizen().equals(citizen)) return false;
        ahead.remove(site.id());
        offices.remove(site.id());
        forgetNotice(site);
        rainPlots.remove(site.id());
        return current.order() != null;
    }

    // Later cancellations pause the active crew without discarding work on unaffected orders.
    void cancel(Settlement site, int index) {
        rainPlots.remove(site.id());
        if (index == 0 || !managed(site)) {
            release(site, true);
            return;
        }
        var active = office(site);
        forgetNotice(site);
        if (index == 1) ahead.remove(site.id());
        offices.put(site.id(), new Office(active.citizen(), Mode.PAUSED, active.order()));
    }

    // Release the current job on head cancellation, direct worker changes or completion.
    void release(Settlement site, boolean override) {
        forgetNotice(site);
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

    // A materials recommendation is never a plot, reservation, assignment or building order.
    // Set only when the final approved order finishes. No catch-up timers or per-tick reminders.
    private final Map<UUID,UUID> awaitingAdvice=new LinkedHashMap<>();

    void forgetNotice(Settlement site) { awaitingAdvice.remove(site.id()); }
    boolean pendingNotice(Settlement site) { return awaitingAdvice.containsKey(site.id()); }

    // Claim before chat. A crash or disconnect after creation can lose a hint, never a payment.
    // Status is always recomputed independently and remains available.
    private boolean claim(java.nio.file.Path root,UUID site,UUID order) {
        try {
            var notices=root.resolve("data/afterfall_notices");
            java.nio.file.Files.createDirectories(notices);
            java.nio.file.Files.createFile(notices.resolve(site+"-"+order+".claimed"));
            return true;
        } catch(java.nio.file.FileAlreadyExistsException duplicate) {
            return false;
        } catch(java.io.IOException | SecurityException failure) {
            com.mojang.logging.LogUtils.getLogger().warn("Governor notification unavailable. Check governor status.");
            return false;
        }
    }

    Optional<Construction.Plan> takeNotice(Settlement site,Predicate<UUID> present,java.nio.file.Path root) {
        if(!pendingNotice(site) || office(site)==null || office(site).mode()!=Mode.AUTO) return Optional.empty();
        var choice=suggestion(site,present);
        if(choice.isPresent()) {
            var order=awaitingAdvice.get(site.id());
            forgetNotice(site);
            data.setDirty();
            if(!claim(root,site.id(),order)) return Optional.empty();
        }
        return choice;
    }

    private final Map<UUID,java.util.EnumSet<Construction.Plan>> declined=new LinkedHashMap<>();

    private final Map<UUID,Construction.Order> rainPlots=new LinkedHashMap<>();

    Construction.Order rainPlot(Settlement site) { return rainPlots.get(site.id()); }

    void forgetRain(Settlement site) { rainPlots.remove(site.id()); }

    boolean revokeRain(Settlement site,UUID founder) {
        if(!authorized(site,founder) || rainPlots.remove(site.id())==null) return false;
        data.setDirty();
        return true;
    }

    boolean markRain(net.minecraft.server.level.ServerPlayer player, Settlement site, net.minecraft.core.BlockPos pos) {
        var level=player.serverLevel();
        if(!authorized(site,player.getUUID()) || !GovernorCommands.founder(level,site.owner())
                || !CampExpansion.enabled(level) || office(site)==null || rainPlot(site)!=null
                || data.lots.pending(site) || data.disputed(site) || site.project().isPresent() || !site.queue().isEmpty()
                || data.assigned(site) || data.warehouse.busy(site)
                || declined.containsKey(site.id()) && declined.get(site.id()).contains(Construction.Plan.SHELTER_V1))
            return false;
        var plot=new Construction.Order(UUID.randomUUID(),Construction.Plan.SHELTER_V1,pos.getX(),pos.getY(),pos.getZ());
        if(GovernorSurvey.check(level,data,site,player,plot,null,false)!=GovernorSurvey.Result.CLEAR) return false;
        rainPlots.put(site.id(),plot);
        forgetNotice(site);
        data.setDirty();
        return true;
    }

    boolean shelterIfExposed(net.minecraft.server.level.ServerLevel level, Settlement site) {
        var plot=rainPlot(site);
        if(plot==null || office(site)==null || office(site).mode()!=Mode.AUTO || !level.isRaining()
                || !CampExpansion.enabled(level) || !GovernorCommands.founder(level,site.owner())
                || !(level.getPlayerByUUID(site.owner()) instanceof net.minecraft.server.level.ServerPlayer player)
                || data.depot(site)==null || data.depot(site).logs()<plot.plan().remaining(Construction.Material.OAK_LOG,0)
                || data.depot(site).planks()<plot.plan().remaining(Construction.Material.OAK_PLANKS,0)
                || suggestion(site,id->GovernorCommands.available(level,data,site,id)).orElse(null)!=plot.plan()) return false;
        for(var person:data.survivors()) {
            if(person.skills().construction()==0 || !ready(site,person.id(),id->GovernorCommands.available(level,data,site,id))) continue;
            var worker=level.getEntity(person.id());
            if(worker!=null && level.hasChunkAt(worker.blockPosition()) && level.isRainingAt(worker.blockPosition())
                    && level.players().stream().noneMatch(p->Math.abs(p.getX()-plot.x()-0.5)<2
                    && Math.abs(p.getZ()-plot.z()-0.5)<2 && Math.abs(p.getY()-plot.y())<4))
                return GovernorSurvey.approve(level,data,site,player,plot)==GovernorSurvey.Result.CLEAR;
        }
        return false;
    }

    boolean preference(Settlement site, UUID founder, Construction.Plan plan, boolean decline) {
        if(!authorized(site,founder) || office(site)==null || !shell(plan)) return false;
        var plans=declined.get(site.id());
        if(decline) {
            if(!declined.computeIfAbsent(site.id(),k->java.util.EnumSet.noneOf(Construction.Plan.class)).add(plan)) return false;
            if(plan==Construction.Plan.SHELTER_V1) rainPlots.remove(site.id());
        } else {
            if(plans==null || !plans.remove(plan)) return false;
            if(plans.isEmpty()) declined.remove(site.id());
        }
        forgetNotice(site);
        data.setDirty();
        return true;
    }

    Optional<Construction.Plan> suggestion(Settlement site,Predicate<UUID> present) {
        if(site==null || site.kind()!=Owner.PLAYER || !data.mutable(site) || data.disputed(site)
                || site.project().isPresent() || !site.queue().isEmpty() || data.assigned(site)
                || data.warehouse.busy(site) || data.lots.pending(site)) return Optional.empty();
        var current=office(site);
        if(current==null || current.mode()==Mode.PAUSED || current.order()!=null
                || !ready(site,current.citizen(),present)) return Optional.empty();
        var depot=data.depot(site);
        var store=data.warehouse.get(site);
        if(store!=null && depot!=null && !store.drop.equals(CivilianDelivery.position(depot))) store=null;
        // Stable tie break for an idle home. Do not infer a threat or choose a location.
        for(var plan:java.util.List.of(Construction.Plan.SHELTER_V1,Construction.Plan.BARRICADE_V1)) {
            if(declined.containsKey(site.id()) && declined.get(site.id()).contains(plan)) continue;
            boolean funded=true;
            for(var material:Construction.Material.values()) {
                int stock=depot==null?0:depot.count(material);
                if(store!=null) for(var good:SupplyWarehouse.Good.values())
                    if(good.material==material) stock+=store.count(good);
                if(stock<plan.remaining(material,0)) { funded=false; break; }
            }
            if(funded) return Optional.of(plan);
        }
        return Optional.empty();
    }

    static String suggestionText(Construction.Plan plan) {
        String shell=plan==Construction.Plan.SHELTER_V1?"shelter":"barricade";
        return "Supplies can cover a "+shell+". To approve a plot, aim at clear ground and use /afterfall build queue "+shell+". To stop these suggestions use /afterfall governor decline "+shell+".";
    }

    /** Review is read-only. The founder's first project outranks every later goal, even when blocked. */
    Review review(Settlement site, Predicate<UUID> present) {
        var current = office(site);
        if (current == null) return new Review("no governor", null);
        if (data.disputed(site)) return new Review("interrupted delivery, stock held", null);
        if (current.mode() == Mode.PAUSED) return new Review("paused", null);
        if (data.assigned(site) && !managed(site)) return new Review("player assignment", null);
        if (!ready(site, current.citizen(), present)) return new Review("governor unavailable or hungry", null);
        if (site.queue().isEmpty()) return new Review(suggestion(site,present)
                .map(Governor::suggestionText).orElse("awaiting /afterfall build queue"),null);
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
        if(next.queue().isEmpty() && current.mode()==Mode.AUTO) awaitingAdvice.put(site.id(),current.order());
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
        var vetoes=new ListTag();
        declined.forEach((id,plans)->{
            var site=data.settlement(id);
            if(site==null || site.kind()!=Owner.PLAYER) return;
            var row=new CompoundTag();
            row.putUUID("Site",id);
            row.putUUID("Founder",site.owner());
            for(var plan:plans) row.putBoolean(plan.key,true);
            vetoes.add(row);
        });
        if(!vetoes.isEmpty()) tag.put("GovernorDeclinedShells",vetoes);
        if (offices.isEmpty()) return;
        var rows = new ListTag();
        offices.forEach((site, office) -> {
            var row = new CompoundTag();
            row.putUUID("Site", site);
            row.putUUID("Citizen", office.citizen());
            row.putString("Mode", office.mode().key);
            var plot=rainPlots.get(site);
            if(plot!=null) {
                row.putUUID("RainOwner",data.settlement(site).owner());
                row.putUUID("RainOrder",plot.id());
                row.putIntArray("RainPlot",new int[]{plot.x(),plot.y(),plot.z()});
            }
            if (office.order() != null) row.putUUID("Order", office.order());
            if(awaitingAdvice.containsKey(site)) {
                row.putBoolean("PendingAdvice",true);
                row.putUUID("AdviceOrder",awaitingAdvice.get(site));
            }
            saveNext(site, row);
            rows.add(row);
        });
        tag.put("Governors", rows);
    }

    void load(CompoundTag tag) {
        for(Tag entry:tag.getList("GovernorDeclinedShells",Tag.TAG_COMPOUND)) {
            var row=(CompoundTag)entry;
            if(!row.hasUUID("Site") || !row.hasUUID("Founder")) continue;
            var site=data.settlement(row.getUUID("Site"));
            if(site==null || site.kind()!=Owner.PLAYER || !site.owner().equals(row.getUUID("Founder"))) continue;
            for(var plan:Construction.Plan.values()) if(shell(plan) && row.getBoolean(plan.key))
                declined.computeIfAbsent(site.id(),k->java.util.EnumSet.noneOf(Construction.Plan.class)).add(plan);
        }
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
            // Old pending flags without a stable origin remain visible via status only.
            if(row.getBoolean("PendingAdvice") && row.hasUUID("AdviceOrder") && site.queue().isEmpty() && order==null)
                awaitingAdvice.put(site.id(),row.getUUID("AdviceOrder"));
            loadNext(site, row);
            int[] pos=row.getIntArray("RainPlot");
            if(pos.length==3 && row.hasUUID("RainOrder") && row.hasUUID("RainOwner")
                    && site.owner().equals(row.getUUID("RainOwner")) && order==null && site.queue().isEmpty()
                    && site.project().isEmpty() && pos[1]>=-2048 && pos[1]<=2047
                    && Math.abs((long)pos[0])<=30000000 && Math.abs((long)pos[2])<=30000000
                    && Math.hypot((double)pos[0]-site.x(),(double)pos[2]-site.z())<=32
                    && !(declined.containsKey(site.id()) && declined.get(site.id()).contains(Construction.Plan.SHELTER_V1)))
                rainPlots.put(site.id(),new Construction.Order(row.getUUID("RainOrder"),Construction.Plan.SHELTER_V1,
                        pos[0],pos[1],pos[2]));
            if (office.mode().key.equals(row.getString("Mode"))) restored.put(site.id(), office);
        }
    }
}
