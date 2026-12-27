package dev.afterfall;

import static dev.afterfall.GovernorLots.Outcome.*;
import dev.afterfall.GovernorLots.Choice;
import dev.afterfall.GovernorLots.Outcome;
import dev.afterfall.GovernorLots.Scope;
import dev.afterfall.GovernorSurvey.Box;
import dev.afterfall.SettlementRoster.Settlement;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/** Overworld-only, server-local contract. No network messages or blueprint deserializer.
 * Frame and sequence are server-owned. A report cannot install or revise either one. */
final class GovernorReports {
    record Frame(UUID home, UUID founder, String district, BlockPos origin, BlockPos localHome, Box bounds) {
        Frame {
            origin=origin.immutable();
            localHome=localHome.immutable();
            if (Math.abs((long)origin.getX()+bounds.left())>30000000
                    || Math.abs((long)origin.getX()+bounds.right())>30000000
                    || Math.abs((long)origin.getZ()+bounds.north())>30000000
                    || Math.abs((long)origin.getZ()+bounds.south())>30000000
                    || district.isBlank() || !BlockPos.of(origin.asLong()).equals(origin)
                    || !BlockPos.of(localHome.asLong()).equals(localHome)
                    || bounds.right()-bounds.left()>96 || bounds.south()-bounds.north()>96
                    || !bounds.contains(localHome.getX(),localHome.getZ()))
                throw new IllegalArgumentException("Invalid native survey frame");
        }

        BlockPos world(BlockPos local) {
            return new BlockPos(Math.addExact(origin.getX(),local.getX()),Math.addExact(origin.getY(),local.getY()),
                    Math.addExact(origin.getZ(),local.getZ()));
        }

        boolean matches(Settlement site) {
            var anchor=world(localHome);
            return site!=null && home.equals(site.id()) && founder.equals(site.owner())
                    && site.kind()==SettlementRoster.Owner.PLAYER && anchor.getX()==site.x() && anchor.getZ()==site.z();
        }

        Scope scope(String need) { return new Scope(home,district,origin,need); }
    }

    record Request(Frame frame, String need, long sequence, UUID requestId, long tick) {}
    record Report(Request request, Box observed, boolean complete, int revision, String notice,
                  Box lot, Box road, Construction.Order localOrder) {}

    // Only a validated server response can mint a permit. It is never stored or returned.
    static final class Permit {
        private final Request request;
        private Permit(Request request) { this.request=request; }
    }

    private static final class State {
        final Frame frame;
        long sequence;
        Request active;
        Governor.Office office;
        ServerLevel level;
        Choice published;
        GovernorAnnex.Survey observation;
        State(Frame frame, long sequence) { this.frame=frame; this.sequence=sequence; }
    }

    private final SettlementData data;
    private final Map<UUID,State> states=new LinkedHashMap<>();
    GovernorReports(SettlementData data) { this.data=data; }

    void invalidate(UUID home) {
        var state=states.get(home);
        if (state!=null) {
            state.active=null;
            state.observation=null;
            state.office=null;
            state.level=null;
            state.published=null;
        }
    }

    private boolean eligible(ServerLevel level, Settlement site, Player owner, Frame frame) {
        return level.getServer().isSameThread() && level.dimension()==Level.OVERWORLD && owner!=null && owner.level()==level
                && frame.matches(site) && owner.getUUID().equals(frame.founder()) && owner.isAlive() && owner.mayBuild()
                && data.mutable(site) && GovernorSurvey.required(data,site) && !data.disputed(site)
                && site.queue().isEmpty() && site.project().isEmpty() && !data.assigned(site);
    }

    private static boolean covered(ServerLevel level, Frame f) {
        return GovernorSurvey.complete(level,f.scope("bounds").world(f.bounds()),
                f.world(f.localHome()).getY(),3);
    }

    // Only the settlement authority calls this with its known frame, never values from the response.
    Request issue(ServerLevel level, Settlement site, Player owner, Frame frame, String need) {
        if (frame==null || need==null || need.isBlank() || !eligible(level,site,owner,frame)) return null;
        var old=states.get(site.id());
        if (old!=null && (!old.frame.equals(frame) || old.sequence==Long.MAX_VALUE)) return null;
        if (!data.lots.compatible(frame.scope(need)) || !covered(level,frame)) return null;
        var state=states.computeIfAbsent(site.id(),id->new State(frame,0));
        state.active=new Request(frame,need,++state.sequence,UUID.randomUUID(),level.getGameTime());
        state.observation=null;
        state.office=data.governors.office(site);
        state.level=level;
        state.published=null;
        data.setDirty();
        return state.active;
    }

    private static final String ANNEX="provisional:clinic_annex";

    // Bind the server's observation to the ticket. Invalid observations never advance the sequence.
    Request observe(ServerLevel level, Settlement site, Player owner, Frame frame, GovernorAnnex.Survey survey) {
        if (frame==null || !eligible(level,site,owner,frame)) return null;
        var prior=states.get(site.id());
        if (prior!=null && prior.observation!=null && prior.frame.equals(frame)) invalidate(site.id());
        if (survey==null || !survey.matches(frame)) return null;
        var ticket=issue(level,site,owner,frame,ANNEX);
        if (ticket!=null) states.get(site.id()).observation=data.lots.withHistory(frame,survey);
        return ticket;
    }

    Optional<List<GovernorAnnex.Answer>> advise(ServerLevel level, Settlement site, Player owner, Request ticket) {
        if (site==null || ticket==null || !level.getServer().isSameThread()) return Optional.empty();
        var s=states.get(site.id());
        if (s==null || s.active!=ticket || s.observation==null || s.level!=level || s.office!=data.governors.office(site)
                || ticket.tick()!=level.getGameTime() || !eligible(level,site,owner,s.frame)
                || !covered(level,s.frame)) return Optional.empty();
        return Optional.of(GovernorAnnex.plan(s.observation,s.frame.world(s.frame.localHome()).getY()));
    }

    private static boolean contains(Box bounds, Box area) {
        return bounds.contains(area.left(),area.north()) && bounds.contains(area.right(),area.south());
    }

    private static Choice translate(Request request, Report report) {
        var f=request.frame();
        var order=report.localOrder();
        if (order==null || report.lot()==null || report.road()==null || report.notice()==null
                || !contains(f.bounds(),report.lot()) || !contains(f.bounds(),report.road())
                || order.y()!=f.localHome().getY()) return null;
        var pos=f.world(new BlockPos(order.x(),order.y(),order.z()));
        var nativeOrder=new Construction.Order(order.id(),order.plan(),pos.getX(),pos.getY(),pos.getZ());
        var scope=f.scope(request.need());
        return new Choice(report.revision(),report.notice(),scope.world(report.lot()),scope.world(report.road()),nativeOrder);
    }

    Outcome review(ServerLevel level, Settlement site, Player owner, Report report) {
        return apply(level,site,owner,report,null);
    }

    Outcome approve(ServerLevel level, Settlement site, Player owner, Report report, Choice selected) {
        return selected==null ? BLOCKED : apply(level,site,owner,report,selected);
    }

    private Outcome apply(ServerLevel level, Settlement site, Player owner, Report report, Choice selected) {
        if (site==null || report==null || !level.getServer().isSameThread()) return BLOCKED;
        var state=states.get(site.id());
        if (state==null || state.active==null || state.level!=level || !state.active.equals(report.request())
                || state.office!=data.governors.office(site) || !eligible(level,site,owner,state.frame)) return BLOCKED;
        if (ANNEX.equals(state.active.need())) return BLOCKED;
        var request=state.active;
        if (request.tick()!=level.getGameTime() || !report.complete() || !state.frame.bounds().equals(report.observed())
                || !covered(level,state.frame)) return WAIT;
        Choice fresh;
        try { fresh=translate(request,report); }
        catch (IllegalArgumentException | ArithmeticException malformed) { return BLOCKED; }
        if (fresh==null || (state.published!=null && !state.published.equals(fresh))) return BLOCKED;
        var scope=state.frame.scope(request.need());
        if (selected!=null) {
            if (!selected.equals(state.published)) return BLOCKED;
            return data.lots.acceptReport(level,site,owner,scope,selected,fresh,new Permit(state.active));
        }
        var result=data.lots.publishReport(level,site,owner,scope,fresh,new Permit(state.active));
        if (result==SHOW || result==PENDING) state.published=fresh;
        return result;
    }

    Choice published(Request request) {
        if (request==null) return null;
        var s=states.get(request.frame().home());
        return s!=null && s.active==request ? s.published : null;
    }

    boolean authorized(Scope key, Permit permit) {
        var s=states.get(key.home());
        return s==null ? permit==null : permit!=null && s.active==permit.request
                && s.frame.scope(permit.request.need()).equals(key);
    }

    void save(CompoundTag root) {
        if (states.isEmpty()) return;
        var rows=new ListTag();
        for (var state:states.values()) {
            var tag=new CompoundTag();
            var f=state.frame;
            tag.putUUID("Home",f.home());
            tag.putUUID("Founder",f.founder());
            tag.putString("District",f.district());
            tag.putLong("Origin",f.origin().asLong());
            tag.putLong("Anchor",f.localHome().asLong());
            var b=f.bounds();
            tag.putIntArray("Bounds",new int[]{b.left(),b.north(),b.right(),b.south()});
            tag.putLong("Sequence",state.sequence);
            rows.add(tag);
        }
        root.put("GovernorOverworldReports",rows);
    }

    void load(CompoundTag root) {
        if (!root.contains("GovernorOverworldReports")) return;
        for (var raw:(ListTag)root.get("GovernorOverworldReports")) {
            var row=(CompoundTag)raw;
            int[] b=row.getIntArray("Bounds");
            if (b.length!=4 || !row.contains("Origin",Tag.TAG_LONG) || !row.contains("Anchor",Tag.TAG_LONG)
                    || !row.contains("Sequence",Tag.TAG_LONG) || row.getLong("Sequence")<1)
                throw new IllegalArgumentException("Incomplete survey authority");
            var f=new Frame(row.getUUID("Home"),row.getUUID("Founder"),row.getString("District"),
                    BlockPos.of(row.getLong("Origin")),BlockPos.of(row.getLong("Anchor")),new Box(b[0],b[1],b[2],b[3]));
            if (!f.matches(data.settlement(f.home())) || !data.lots.compatible(f.scope("bounds"))
                    || states.putIfAbsent(f.home(),new State(f,row.getLong("Sequence")))!=null)
                throw new IllegalArgumentException("Conflicting survey authority");
        }
    }
}
