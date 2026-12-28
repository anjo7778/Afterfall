package dev.afterfall;

import dev.afterfall.Construction.Order;
import dev.afterfall.GovernorSurvey.Box;
import dev.afterfall.SettlementRoster.Settlement;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/** Server-side bridge for one selected native shell. No blueprint reader or automatic annex approval. */
final class GovernorLots {
    enum Outcome { WAIT, BLOCKED, REFUSED, SHOW, PENDING, ACCEPTED }
    record Scope(UUID home, String district, BlockPos origin, String need) {
        Scope {
            if (district.isBlank() || need.isBlank()) throw new IllegalArgumentException("Missing district or need");
            origin=origin.immutable();
        }
        Box world(Box local) {
            return new Box(Math.addExact(local.left(),origin.getX()), Math.addExact(local.north(),origin.getZ()),
                    Math.addExact(local.right(),origin.getX()), Math.addExact(local.south(),origin.getZ()));
        }
    }

    // Inputs already resolved by the server. A revision is a proposal sequence, not a blueprint format.
    record Choice(int revision, String notice, Box lot, Box road, Order order) {
        Choice {
            if (revision<1 || notice.isBlank() || !Governor.shell(order.plan())
                    || !contains(lot,Box.plot(order).grow(1)) || road.overlaps(lot)
                    || !road.grow(1).overlaps(lot)) throw new IllegalArgumentException("Invalid shell proposal");
        }
        private static boolean contains(Box a,Box b) {
            return a.contains(b.left(),b.north()) && a.contains(b.right(),b.south());
        }
    }

    private static final class History {
        final Set<Box> refused=new LinkedHashSet<>();
        String shown="";
        int latest;
        Choice pending, accepted;
    }

    private final SettlementData data;
    private final Map<Scope,History> records=new LinkedHashMap<>();
    GovernorLots(SettlementData data) { this.data=data; }

    private boolean owner(Settlement home, Player player, Scope scope) {
        return player!=null && home!=null && home.id().equals(scope.home()) && home.kind()==SettlementRoster.Owner.PLAYER
                && player.level().dimension()==Level.OVERWORLD && home.owner().equals(player.getUUID())
                && data.mutable(home);
    }

    private Outcome inspect(ServerLevel level, Settlement home, Player player, Scope scope, Choice choice) {
        if (scope.need().startsWith(CLINIC) || !owner(home,player,scope) || !GovernorSurvey.required(data,home)
                || data.assigned(home) || !home.queue().isEmpty() || home.project().isPresent()) return Outcome.BLOCKED;
        if (!compatible(scope)) return Outcome.WAIT;
        var history=records.get(scope);
        if (history!=null) {
            if (history.refused.stream().anyMatch(choice.lot()::overlaps)) return Outcome.REFUSED;
            if (history.accepted!=null || choice.revision()<history.latest ||
                    (choice.revision()==history.latest && !choice.equals(history.pending))) return Outcome.BLOCKED;
        }
        for (var row : records.entrySet()) {
            if (row.getKey().equals(scope)) continue;
            var other=row.getValue().pending;
            if (other!=null && (other.lot().overlaps(choice.lot()) || other.road().overlaps(choice.lot())
                    || other.lot().overlaps(choice.road()))) return Outcome.BLOCKED;
        }
        return switch (GovernorSurvey.checkLot(level,data,home,player,choice)) {
            case WAIT -> Outcome.WAIT;
            case BLOCKED -> Outcome.BLOCKED;
            case CLEAR -> Outcome.PENDING;
        };
    }

    // Clinic advice uses only a refusal set. No shell, reservation or acceptance is stored here.
    private static final String CLINIC="provisional:clinic_annex/";
    private static Scope clinic(GovernorReports.Frame frame,String need) {
        return frame.scope(CLINIC+need);
    }

    GovernorAnnex.Survey withHistory(GovernorReports.Frame frame, GovernorAnnex.Survey survey) {
        var refused=new ArrayList<>(survey.declined());
        for (var need:survey.needs()) {
            var row=records.get(clinic(frame,need.id()));
            if (row!=null) for (var area:row.refused)
                refused.add(new GovernorAnnex.Refusal(frame.district(),need.id(),area));
        }
        return new GovernorAnnex.Survey(survey.district(),survey.bounds(),survey.home(),survey.width(),
                survey.roads(),survey.occupied(),survey.hazards(),refused,survey.pending(),survey.needs(),
                survey.complete(),survey.current());
    }

    boolean declineClinic(ServerLevel level,Settlement home,Player player,GovernorReports.Request ticket,
                          GovernorAnnex.Answer selected) {
        if (player==null || selected==null || selected.proposal().isEmpty()
                || data.reports.advise(level,home,player,ticket).filter(rows->rows.contains(selected)).isEmpty())
            return false;
        var scope=clinic(ticket.frame(),selected.need().id());
        var row=records.computeIfAbsent(scope,k->new History());
        if (!row.refused.add(selected.proposal().get().lot())) return false;
        row.latest=1; // v1 advisory history has no order revision
        data.reports.invalidate(home.id());
        data.setDirty();
        return true;
    }

    boolean reconsiderClinic(Settlement site,Player owner,GovernorReports.Frame frame,String need,Box lot) {
        return frame.matches(site) && reconsider(site,owner,clinic(frame,need),lot);
    }

    boolean compatible(Scope scope) {
        return records.keySet().stream().noneMatch(key -> key.home().equals(scope.home())
                && (!key.district().equals(scope.district()) || !key.origin().equals(scope.origin())));
    }

    Outcome offer(ServerLevel level, Settlement home, Player player, Scope scope, Choice fresh) {
        return publishReport(level,home,player,scope,fresh,null);
    }

    Outcome publishReport(ServerLevel level, Settlement home, Player player, Scope scope, Choice fresh,
                          GovernorReports.Permit permit) {
        if (!data.reports.authorized(scope,permit)) return Outcome.BLOCKED;
        var result=inspect(level,home,player,scope,fresh);
        if (result!=Outcome.PENDING) return result;
        var history=records.computeIfAbsent(scope,k->new History());
        if (!fresh.equals(history.pending)) {
            history.pending=fresh;
            history.latest=fresh.revision();
            data.setDirty();
        }
        return fresh.notice().equals(history.shown) ? Outcome.PENDING : Outcome.SHOW;
    }

    // Call only after successful display. A dismissed notice is never a refusal.
    boolean shown(Settlement home, Player player, Scope scope, Choice displayed) {
        var history=records.get(scope);
        if (!owner(home,player,scope) || history==null || !displayed.equals(history.pending)) return false;
        history.shown=displayed.notice();
        data.setDirty();
        return true;
    }

    boolean decline(Settlement home, Player player, Scope scope, Choice choice) {
        var history=records.get(scope);
        if (!owner(home,player,scope) || history==null || !choice.equals(history.pending)) return false;
        data.reports.invalidate(home.id());
        history.refused.add(choice.lot());
        history.pending=null;
        data.setDirty();
        return true;
    }

    boolean reconsider(Settlement home, Player player, Scope scope, Box lot) {
        var history=records.get(scope);
        if (!owner(home,player,scope) || history==null || !history.refused.remove(lot)) return false;
        data.reports.invalidate(home.id());
        data.setDirty();
        return true;
    }

    Outcome approve(ServerLevel level, Settlement home, Player player, Scope scope, Choice selected, Choice fresh) {
        return acceptReport(level,home,player,scope,selected,fresh,null);
    }

    Outcome acceptReport(ServerLevel level, Settlement home, Player player, Scope scope, Choice selected, Choice fresh,
                         GovernorReports.Permit permit) {
        if (!data.reports.authorized(scope,permit)) return Outcome.BLOCKED;
        var history=records.get(scope);
        if (history==null || !selected.equals(history.pending) || !selected.equals(fresh)) return Outcome.BLOCKED;
        var result=inspect(level,home,player,scope,fresh);
        if (result!=Outcome.PENDING) return result;
        if (!data.enqueue(home,fresh.order())) return Outcome.BLOCKED;
        history.accepted=fresh;
        data.setDirty();
        return Outcome.ACCEPTED;
    }

    void override(UUID home) {
        data.reports.invalidate(home);
        records.forEach((scope,row)->{ if (scope.home().equals(home)) row.pending=null; });
    }

    void cancel(UUID home, UUID order) {
        override(home);
        records.forEach((scope,row)->{
            if (scope.home().equals(home) && row.accepted!=null && row.accepted.order().id().equals(order))
                row.accepted=null;
        });
    }

    boolean pending(Settlement home) {
        return records.entrySet().stream().anyMatch(e->e.getKey().home().equals(home.id()) && e.getValue().pending!=null);
    }

    List<Choice> constraints(Settlement home) {
        if (records.isEmpty()) return List.of();
        return records.entrySet().stream().filter(e->e.getKey().home().equals(home.id()))
                .map(e->e.getValue().accepted).filter(Objects::nonNull)
                .filter(c->home.queue().contains(c.order())).toList();
    }

    private static int[] coordinates(Box b) { return new int[]{b.left(),b.north(),b.right(),b.south()}; }
    private static Box box(int[] a) {
        if (a.length!=4) throw new IllegalArgumentException("Missing lot coordinates");
        return new Box(a[0],a[1],a[2],a[3]);
    }

    void save(CompoundTag root) {
        if (records.isEmpty()) return;
        var rows=new ListTag();
        records.forEach((key,value)->{
            var row=new CompoundTag();
            row.putUUID("Home",key.home());
            row.putString("District",key.district());
            row.putLong("Origin",key.origin().asLong());
            row.putString("Need",key.need());
            row.putString("Shown",value.shown);
            row.putInt("Latest",value.latest);
            var declined=new ListTag();
            for (var b:value.refused) declined.add(new IntArrayTag(coordinates(b)));
            row.put("Declined",declined);
            var c=value.pending!=null ? value.pending : value.accepted;
            if (c!=null) {
                row.putBoolean("Accepted",value.accepted!=null);
                row.putString("Notice",c.notice());
                row.putIntArray("Lot",coordinates(c.lot()));
                row.putIntArray("Road",coordinates(c.road()));
                row.put("Order",SettlementData.ORDER.encodeStart(NbtOps.INSTANCE,c.order()).getOrThrow());
            }
            rows.add(row);
        });
        root.put("GovernorOverworldLots",rows);
    }

    void load(CompoundTag root) {
        if (!root.contains("GovernorOverworldLots")) return;
        for (Tag raw:(ListTag)root.get("GovernorOverworldLots")) {
            var row=(CompoundTag)raw;
            var scope=new Scope(row.getUUID("Home"),row.getString("District"),
                    BlockPos.of(row.getLong("Origin")),row.getString("Need"));
            var history=new History();
            history.shown=row.getString("Shown");
            history.latest=row.getInt("Latest");
            if (!row.contains("Origin",Tag.TAG_LONG) || history.latest<1 || data.settlement(scope.home())==null
                    || records.putIfAbsent(scope,history)!=null) throw new IllegalArgumentException("Invalid lot history");
            for (var b:(ListTag)row.get("Declined")) history.refused.add(box(((IntArrayTag)b).getAsIntArray()));
            if (row.contains("Order")) {
                var choice=new Choice(history.latest,row.getString("Notice"),box(row.getIntArray("Lot")),
                        box(row.getIntArray("Road")),SettlementData.ORDER.parse(NbtOps.INSTANCE,row.get("Order")).getOrThrow());
                if (row.getBoolean("Accepted")) history.accepted=choice;
                else history.pending=choice;
            }
        }
    }
}
