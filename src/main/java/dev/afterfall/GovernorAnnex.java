package dev.afterfall;

import dev.afterfall.GovernorSurvey.Box;
import dev.afterfall.GovernorReports.Frame;
import java.util.*;
import net.minecraft.core.BlockPos;

/** Provisional, read-only clinic annex search. No building permit or layout import. */
final class GovernorAnnex {
    record Need(String id,String blueprint,int revision,int priority) {}
    record Refusal(String home,String need,Box area) {}
    record Road(String id,Box area) {}
    record Survey(String district,Box bounds,Box home,int width,List<Road> roads,List<Box> occupied,
                  List<Box> hazards,List<Refusal> declined,Map<String,Box> pending,List<Need> needs,
                  boolean complete,boolean current) {
        Survey {
            roads=List.copyOf(roads);
            occupied=List.copyOf(occupied);
            hazards=List.copyOf(hazards);
            declined=List.copyOf(declined);
            pending=Map.copyOf(pending);
            needs=List.copyOf(needs);
        }
        boolean matches(Frame f) {
            var anchor=f.world(f.localHome());
            return complete && current && district.equals(f.district()) && width==3
                    && bounds.equals(f.scope("bounds").world(f.bounds())) && inside(bounds,home)
                    && home.contains(anchor.getX(),anchor.getZ()) && !roads.isEmpty()
                    && roads.stream().allMatch(r->inside(bounds,r.area))
                    && needs.size()<=8 && needs.stream().map(Need::id).distinct().count()==needs.size()
                    && needs.stream().allMatch(n->n.blueprint.equals("afterfall:clinic") && n.revision==1);
        }
    }
    record Proposal(Box lot,BlockPos world,int rotation,String road,List<String> warnings) {}
    record Answer(Need need,String result,Optional<Proposal> proposal) {}
    private record Point(int x,int z) {}
    private record Candidate(int tight,int distance,int x,int z,int turn,Proposal proposal) {}
    private static final Comparator<Candidate> RANK=Comparator.comparingInt(Candidate::tight)
            .thenComparingInt(Candidate::distance).thenComparingInt(Candidate::x)
            .thenComparingInt(Candidate::z).thenComparingInt(Candidate::turn);

    private static boolean inside(Box b,Box a) {
        return b.contains(a.left(),a.north()) && b.contains(a.right(),a.south());
    }

    private static boolean beside(Box a,Box b) {
        return ((a.left()==b.right()+1 || b.left()==a.right()+1)
                && a.north()<=b.south() && b.north()<=a.south())
                || ((a.north()==b.south()+1 || b.north()==a.south()+1)
                && a.left()<=b.right() && b.left()<=a.right());
    }

    private static Box square(Point p) { return new Box(p.x,p.z,p.x+2,p.z+2); }

    // Flood only continuous three-wide road, including joins between different named roads.
    private static Map<Point,Integer> access(Survey s) {
        var free=new HashSet<Point>();
        var steps=new HashMap<Point,Integer>();
        var queue=new ArrayDeque<Point>();
        var b=s.bounds;
        for (int x=b.left();x<=b.right();x++) for (int z=b.north();z<=b.south();z++) {
            boolean road=false;
            for (var r:s.roads) if (r.area.contains(x,z)) { road=true; break; }
            if (!road) continue;
            for (var h:s.hazards) if (h.contains(x,z)) { road=false; break; }
            for (var h:s.occupied) if (h.contains(x,z)) { road=false; break; }
            if (road) free.add(new Point(x,z));
        }
        var open=new HashSet<Point>();
        outer: for (var p:free) {
            for (int i=0;i<3;i++) for (int j=0;j<3;j++)
                if (!free.contains(new Point(p.x+i,p.z+j))) continue outer;
            if (beside(square(p),s.home)) { steps.put(p,0); queue.add(p); }
            else open.add(p);
        }
        while (!queue.isEmpty()) {
            var p=queue.remove();
            for (var n:List.of(new Point(p.x-1,p.z),new Point(p.x+1,p.z),
                    new Point(p.x,p.z-1),new Point(p.x,p.z+1))) {
                if (open.remove(n)) { steps.put(n,steps.get(p)+1); queue.add(n); }
            }
        }
        return steps;
    }

    private static Box trim(Box a,Box body,Box b) {
        if (b.right()<body.left()) return new Box(b.right()+1,a.north(),a.right(),a.south());
        if (b.left()>body.right()) return new Box(a.left(),a.north(),b.left()-1,a.south());
        if (b.south()<body.north()) return new Box(a.left(),b.south()+1,a.right(),a.south());
        return new Box(a.left(),a.north(),a.right(),b.north()-1);
    }

    // Clinic v1 example only. Rotate body, clearance and entrance approach together.
    private static Box rotate(Box local,int turn,int x,int z) {
        int depth=11;
        for (int i=0;i<turn;i++) {
            local=new Box(depth-1-local.south(),local.left(),depth-1-local.north(),local.right());
            depth=24-depth;
        }
        return new Box(x+local.left(),z+local.north(),x+local.right(),z+local.south());
    }

    private static Candidate find(Survey s,Need n,List<Box> claims,Map<Point,Integer> steps,int floor) {
        var hard=new ArrayList<>(s.occupied);
        for (var r:s.roads) hard.add(r.area);
        hard.add(s.home);
        int softEnd=hard.size();
        hard.addAll(s.hazards);
        hard.addAll(claims);
        for (var d:s.declined) if (s.district.equals(d.home) && n.id.equals(d.need)) hard.add(d.area);
        Candidate best=null;
        var b=s.bounds;
        for (int t=0;t<4;t++) {
            var approach=rotate(new Box(5,11,7,14),t,0,0);
            // Enumerate positions from reachable entrances rather than scanning every lot.
            outer: for (var p:steps.keySet()) {
                int x=p.x-approach.left(),z=p.z-approach.north();
                var body=rotate(new Box(0,0,12,10),t,x,z);
                if (!inside(b,body)) continue;
                for (var other:hard) if (body.overlaps(other)) continue outer;
                var path=rotate(new Box(5,11,7,14),t,x,z);
                String road=null;
                for (var r:s.roads) if (inside(r.area,path)) { road=r.id; break; }
                if (road==null) continue;
                for (int i=0;i<hard.size();i++)
                    if ((i<s.occupied.size() || i>=softEnd-1) && hard.get(i).overlaps(path)) continue outer;
                var space=rotate(new Box(-2,-2,18,14),t,x,z);
                var lot=new Box(Math.max(b.left(),space.left()),Math.max(b.north(),space.north()),
                        Math.min(b.right(),space.right()),Math.min(b.south(),space.south()));
                boolean clipped=!lot.equals(space);
                int tight=clipped?1:0;
                for (int i=0;i<hard.size();i++) {
                    var other=hard.get(i);
                    if (!other.overlaps(lot)) continue;
                    lot=trim(lot,body,other);
                    if (i<s.occupied.size() || i>=softEnd) tight++;
                }
                for (var claim:claims) if (beside(lot,claim)) continue outer;
                int distance=Integer.MAX_VALUE;
                for (var e:steps.entrySet()) if (beside(lot,square(e.getKey()))) distance=Math.min(distance,e.getValue());
                if (distance==Integer.MAX_VALUE) continue;
                var option=new Proposal(lot,new BlockPos(x,floor,z),90*t,road,
                        clipped?List.of(n.id+" has its clearance out of bounds"):List.of());
                var candidate=new Candidate(tight,distance,x,z,t,option);
                if (best==null || RANK.compare(candidate,best)<0) best=candidate;
            }
        }
        return best;
    }

    static List<Answer> plan(Survey s,int floor) {
        var steps=access(s);
        var claims=new ArrayList<>(s.pending.values());
        var answers=new ArrayList<Answer>();
        for (var n:s.needs.stream().sorted(Comparator.comparingInt(Need::priority).thenComparing(Need::id)).toList()) {
            if (s.pending.containsKey(n.id+"_plot")) {
                answers.add(new Answer(n,"waiting",Optional.empty()));
                continue;
            }
            var best=find(s,n,claims,steps,floor);
            if (best!=null) claims.add(best.proposal.lot);
            answers.add(new Answer(n,best==null?"no_viable_lot":"options",Optional.ofNullable(best).map(Candidate::proposal)));
        }
        return List.copyOf(answers);
    }
}
