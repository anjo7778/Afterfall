package dev.afterfall;

import java.util.*;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import static net.minecraft.commands.Commands.*;

/** Short-lived server orders. Leaders leave a route for their squad, not a
 * reference to a world or an entity. Followers rejoin independently after combat. */
public final class BuildingSweep {
    private BuildingSweep(){}
    private static final Map<Villager,Member> ACTIVE=new WeakHashMap<>();
    static void register(RegisterCommandsEvent e){
        e.getDispatcher().register(literal("afterfall").then(literal("squad").requires(c->c.hasPermission(2))
            .then(literal("search").then(argument("entry",BlockPosArgument.blockPos())
                .executes(c->command(c.getSource(),BlockPosArgument.getLoadedBlockPos(c,"entry"),true,null))
                .then(literal("base").then(argument("storage",BlockPosArgument.blockPos())
                    .executes(c->command(c.getSource(),BlockPosArgument.getLoadedBlockPos(c,"entry"),true,
                            BlockPosArgument.getLoadedBlockPos(c,"storage")))))))
            .then(literal("clear").then(argument("destination",BlockPosArgument.blockPos())
                .executes(c->command(c.getSource(),BlockPosArgument.getLoadedBlockPos(c,"destination"),false,null))))
            .then(literal("stop").executes(c->command(c.getSource(),null,false,null)))));
    }

    private static int command(CommandSourceStack source,BlockPos dest,boolean search,BlockPos base){
        var level=source.getLevel();
        var point=source.getPosition();
        var nearby=level.getEntitiesOfClass(Villager.class,new AABB(point,point).inflate(12,6,12),
                v->dest==null?ACTIVE.containsKey(v):SquadTactics.guard(v));
        if(dest==null){
            for(var v:nearby)ACTIVE.get(v).group.cancel();
            source.sendSuccess(()->Component.literal("Nearby squads stood down"),false);
            return nearby.size();
        }
        nearby.sort(Comparator.comparingDouble(v->v.distanceToSqr(point)));
        var plan=search?RoomSearch.map(level,dest):null;
        if(search && plan==null){
            source.sendFailure(Component.literal("Choose a walkable covered floor in a loaded building within the search limits"));
            return 0;
        }
        var supplies=new SquadLogistics();
        if(base!=null && !supplies.bind(level,dest,base)){
            source.sendFailure(Component.literal("Choose a reachable, unlocked single chest or barrel at base"));
            return 0;
        }
        var roster=base==null?null:SupplyRuns.get(level).bases.get(base);
        int n;
        if(roster!=null){
            if(!roster.matches(SquadLogistics.storage(level,base)) || !roster.crew.valid() || roster.trip!=null){
                source.sendFailure(Component.literal("Check the base roster and wait for any active run to finish."));
                return 0;
            }
            var selected=SupplyRuns.available(level,base,roster);
            if(selected.isEmpty()){
                source.sendFailure(Component.literal("The selected guards must be ready at base."));
                return 0;
            }
            supplies.alphaSize=roster.crew.alpha.size();
            n=issue(level,selected,dest,plan,source,supplies,selected.size(),selected.size());
            if(n>0)roster.trip=supplies;
        }else n=assign(level,nearby,dest,plan,source,supplies);
        if(n==0)source.sendFailure(Component.literal("No available armed survivor with a clear route to that floor"));
        else if(search)source.sendSuccess(()->Component.literal("Searching "+plan.rooms()+" connected areas with "+n+" survivors"),false);
        else source.sendSuccess(()->Component.literal("Moving "+n+" survivors to "+dest.toShortString()),false);
        return n;
    }

    public static int start(ServerLevel level,List<Villager> candidates,BlockPos goal){
        return assign(level,candidates,goal,null,null,new SquadLogistics());
    }

    public static int search(ServerLevel level,List<Villager> candidates,BlockPos entry){
        return search(level,candidates,entry,null);
    }

    public static int search(ServerLevel level,List<Villager> candidates,BlockPos entry,BlockPos base){
        var supplies=new SquadLogistics();
        if(base!=null && !supplies.bind(level,entry,base))return 0;
        var plan=RoomSearch.map(level,entry);
        return plan==null?0:assign(level,candidates,entry,plan,null,supplies);
    }

    private static int assign(ServerLevel level,List<Villager> candidates,BlockPos goal,RoomSearch plan,CommandSourceStack source,SquadLogistics supplies){
        return issue(level,candidates,goal,plan,source,supplies,1,12);
    }

    static int dispatch(ServerLevel level,List<Villager> candidates,BlockPos goal,RoomSearch plan,SquadLogistics supplies,int limit){
        return issue(level,candidates,goal,plan,null,supplies,supplies.alphaSize>0?candidates.size():3,Math.min(limit,12));
    }

    // Validate the whole roster before replacing any existing order.
    private static int issue(ServerLevel level,List<Villager> candidates,BlockPos goal,RoomSearch plan,
                             CommandSourceStack source,SquadLogistics supplies,int minimum,int limit){
        var squad=new Group(level.getGameTime()+(plan==null?1200:12000),goal,plan,source);
        squad.supplies=supplies;
        var chosen=new ArrayList<Villager>();
        for(var v:candidates){
            if(chosen.size()>=limit)break;
            if(v.level()!=level || !SquadTactics.guard(v) || !mobile(v) || chosen.contains(v)
                    || minimum>1 && busy(v) || chosen.stream().anyMatch(other->!SquadTactics.friendly(other,v)))continue;
            var path=BuildingRoute.find(level,feet(v),goal);
            if(path.isEmpty())continue;
            if(chosen.isEmpty())squad.path=path;
            chosen.add(v);
        }
        if(chosen.size()<minimum)return 0;
        for(var v:chosen){
            var old=ACTIVE.put(v,new Member(squad,squad.ids.size()));
            if(old!=null)old.group.cancel();
            squad.ids.add(v.getId());
            supplies.roster.add(v.getUUID());
        }
        return squad.ids.size();
    }

    static boolean busy(Villager v){
        var member=ACTIVE.get(v);
        return member!=null && !member.group.done;
    }
    // Join the surviving members under one return order. Keep the original
    // manifest so that items already collected can still be deposited.
    static boolean recall(ServerLevel level,SquadLogistics trip){
        var here=new ArrayList<Villager>();
        for(var id:trip.roster)
            if(level.getEntity(id) instanceof Villager v && serving(v,trip))here.add(v);
        if(here.isEmpty())return false;
        var team=ACTIVE.get(here.getFirst()).group;
        if(team.home)return false;
        for(var guard:here){
            var old=ACTIVE.get(guard).group;
            old.support.reset();
            old.teams=null;
            old.done=old!=team;
        }
        team.ids.clear();
        for(var guard:here){
            ACTIVE.put(guard,new Member(team,team.ids.size()));
            team.ids.add(guard.getId());
            ArmedSurvivors.work(guard,0);
        }
        trip.recalled=true;
        team.complete(level);
        return true;
    }

    static String phase(Villager v){
        var m=ACTIVE.get(v);
        if(m==null || m.group.done)return "";
        var g=m.group;
        if(g.home)return "Returning";
        if(g.teams!=null && g.teams.rally!=null)return "Regrouping";
        if(g.teams!=null && g.teams.caller!=null)return "Supporting";
        return g.search==null?"Moving":"Searching";
    }

    static boolean serving(Villager v,SquadLogistics supplies){
        return busy(v) && ACTIVE.get(v).group.supplies==supplies;
    }

    static boolean mobile(Villager v){
        return !v.isPassenger() && !v.isTrading() && !v.isLeashed() && !v.isInWater()
                && v.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED)>0;
    }
    private static BlockPos feet(Villager v){
        return BlockPos.containing(v.getX(),v.getY()+.51,v.getZ());
    }

    /** Each team runs its own formation, combat and route cursor. Only the
     * coverage map, room reservations and rendezvous are shared. */
    private static final class Teams {
        final Group alpha,bravo;
        final BlockPos entry;
        BlockPos rally;
        long deadline,quietSince=-1,lastTick=-1;

        Teams(Group alpha,Group bravo,BlockPos entry){
            this.alpha=alpha;
            this.bravo=bravo;
            this.entry=entry;
        }

        Group other(Group g){return g==alpha?bravo:alpha;}

        Group caller;
        BlockPos supportPoint;
        long supportDeadline,cooldown,arrivedAt=-1;

        // Only the observers' own sight lines can trigger a call. Keep the
        // original search goals reserved until both leaders resume.
        void backup(ServerLevel level,long now){
            if(rally!=null || now<cooldown || now%5!=0)return;
            if(caller==null){
                for(var team:List.of(alpha,bravo)){
                    var partner=other(team).member(level,0);
                    if(partner==null)continue;
                    for(int i=0;i<team.ids.size();i++){
                        var v=team.member(level,i);
                        if(v==null || v.distanceToSqr(partner)<36)continue;
                        int count=SquadSupport.pressure(level,v);
                        if(!SquadSupport.overwhelmed(v,count) || !BuildingRoute.floor(level,feet(v)))continue;
                        caller=team;
                        supportPoint=feet(v);
                        supportDeadline=now+440;
                        alpha.support.reset();bravo.support.reset();
                        SquadSupport.report(team,(team==alpha?"Alpha":"Bravo")+" requesting backup at "
                                +supportPoint.toShortString()+" ("+count+" visible infected)");
                        return;
                    }
                }
                return;
            }
            var responders=other(caller);
            for(int i=0;arrivedAt<0 && i<responders.ids.size();i++){
                var v=responders.member(level,i);
                if(v!=null && Math.abs(v.getY()-supportPoint.getY())<1.25
                        && supportPoint.closerToCenterThan(v.position(),5) && SquadSupport.visible(level,v,supportPoint)){
                    arrivedAt=now;
                    SquadSupport.report(caller,(responders==alpha?"Alpha":"Bravo")+" arrived to cover "+(caller==alpha?"Alpha":"Bravo"));
                }
            }
            if(now<supportDeadline && (arrivedAt<0 || now-arrivedAt<25
                    || now-Math.max(alpha.contact,bravo.contact)<20))return;
            boolean missed=arrivedAt<0;
            caller=null;arrivedAt=-1;cooldown=now+220;
            if(missed){
                recall(level,supportPoint,"backup delayed");
                return;
            }
            for(var team:List.of(alpha,bravo)){
                var lead=team.member(level,0);
                if(lead==null){recall(level,supportPoint,"missing leader");return;}
                var path=BuildingRoute.find(level,feet(lead),team.goal);
                if(path.isEmpty()){recall(level,supportPoint,"blocked return");return;}
                team.follow(level,path);
            }
            SquadSupport.report(alpha,"Backup complete. Resuming both searches");
        }

        void recall(ServerLevel level,BlockPos at,String reason){
            if(rally!=null)return;
            caller=null;
            alpha.support.reset();bravo.support.reset();
            rally=alpha.search.meetingPoint(level,at);
            deadline=level.getGameTime()+1200;
            if(Boolean.getBoolean("afterfall.rangeDebug"))
                System.out.println("[teams] rally "+rally.toShortString()+" "+reason);
        }

        void advance(ServerLevel level,Group group){
            var search=group.search;
            var partner=other(group);
            if(search.remaining()==0){
                recall(level,entry,"return to entrance");
                return;
            }
            var route=search.next(level,group.goal,search.zone(partner.goal),false);
            if(route.isEmpty()){
                recall(level,partner.goal,"last area");
                return;
            }
            group.follow(level,route);
        }

        // Require a real rendezvous, on the same floor and with no wall
        // between a returning survivor and the meeting point.
        boolean arrived(ServerLevel level,Villager v){
            var destination=Vec3.atBottomCenterOf(rally);
            return Math.abs(v.getY()-destination.y)<.6 && v.position().distanceToSqr(destination)<Math.max(12.25,2.0*(alpha.ids.size()+bravo.ids.size()))
                    && level.clip(new net.minecraft.world.level.ClipContext(v.getEyePosition(),destination.add(0,1.4,0),
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,v))
                    .getType()==net.minecraft.world.phys.HitResult.Type.MISS;
        }

        void update(ServerLevel level){
            long now=level.getGameTime();
            if(now==lastTick)return;
            lastTick=now;
            boolean together=true;
            var alive=new ArrayList<Villager>();
            for(var team:List.of(alpha,bravo)){
                for(int i=0;i<team.ids.size();i++){
                    var guard=team.member(level,i);
                    if(guard==null || !mobile(guard)){
                        recall(level,team.goal,"missing guard");
                        continue;
                    }
                    alive.add(guard);
                    if(rally==null || !arrived(level,guard) || ArmedSurvivors.pose(guard).loading())together=false;
                }
                if(caller==null && now-Math.max(team.lastMove,team.contact)>210)recall(level,team.goal,"delayed team");
            }
            backup(level,now);
            if(rally==null)return;
            if(now>=deadline || alive.isEmpty()){alpha.finish(false);return;}
            if(!together || now-Math.max(alpha.contact,bravo.contact)<16){quietSince=-1;return;}
            if(quietSince<0)quietSince=now;
            if(now-quietSince<16)return;
            var lead=alive.getFirst();
            if(Boolean.getBoolean("afterfall.rangeDebug"))
                System.out.println("[teams] reunited "+alive.size()+" at "+rally.toShortString()+" left="+alpha.search.remaining());
            bravo.done=true;
            alpha.teams=null;
            alpha.ids.clear();
            for(var v:alive){
                ACTIVE.put(v,new Member(alpha,alpha.ids.size()));
                alpha.ids.add(v.getId());
            }
            if(alpha.search.remaining()==0 && !alpha.search.occupied(level,lead)){
                alpha.complete(level);
                return;
            }
            var path=BuildingRoute.find(level,feet(lead),rally);
            if(path.isEmpty())alpha.finish(false);
            else alpha.follow(level,path);
        }
    }

    static final class Group {
        final SquadSupport support=new SquadSupport();
        Teams teams;
        boolean triedSplit;
        long expires;
        boolean home;
        SquadLogistics supplies;
        BlockPos goal;
        final RoomSearch search;
        final CommandSourceStack source;
        long lastMove;
        int checks;
        final List<Integer> ids=new ArrayList<>();
        List<BlockPos> path;
        boolean done;
        int cursor,settled;
        long contact;
        Group(long expires,BlockPos goal,RoomSearch search,CommandSourceStack source){
            this.expires=expires;this.goal=goal;this.search=search;this.source=source;
        }

        boolean needsCaliber(ServerLevel level,net.minecraft.world.item.ItemStack stack){
            return carriesGunFor(level,stack) || teams!=null && teams.other(this).carriesGunFor(level,stack);
        }

        private boolean carriesGunFor(ServerLevel level,net.minecraft.world.item.ItemStack stack){
            for(int i=0;i<ids.size();i++){
                var v=member(level,i);
                if(v!=null && ArmedSurvivors.weapon(v).getItem() instanceof mod.pbj.item.GunItem gun
                        && ArmedSurvivors.compatible(stack,gun))return true;
            }
            return false;
        }

        void cancel(){
            if(supplies!=null)supplies.ended=true;
            done=true;
            support.reset();
            if(teams!=null){
                teams.other(this).done=true;
                teams.other(this).support.reset();
            }
        }

        void follow(ServerLevel level,List<BlockPos> route){
            path=route;
            goal=route.getLast();
            settled=cursor=0;
            lastMove=level.getGameTime();
        }

        boolean split(ServerLevel level){
            if(triedSplit)return false;
            triedSplit=true;
            if(ids.size()<6 || supplies.alphaSize==ids.size() || search.rooms()<2)return false;
            for(int i=0;i<ids.size();i++){
                var candidate=member(level,i);
                if(candidate==null || !mobile(candidate))return false;
            }
            // Prefer a different storey for the first team. A single
            // storey still benefits from independent room reservations.
            var a=search.next(level,goal,0,true);
            if(a.isEmpty())return false;
            var b=search.next(level,goal,search.zone(a.getLast()),false);
            if(b.isEmpty())return false;
            int cut=supplies.alphaSize>0?supplies.alphaSize:(ids.size()+1)/2;
            if(cut<3 || ids.size()-cut<3)return false;
            var second=member(level,cut);
            var approach=BuildingRoute.find(level,feet(second),goal);
            if(approach.isEmpty())return false;
            var pathB=new ArrayList<>(approach);
            pathB.addAll(b.subList(1,b.size()));
            var bravo=new Group(expires,goal,search,source);
            bravo.triedSplit=true;
            bravo.supplies=supplies;
            teams=bravo.teams=new Teams(this,bravo,goal);
            for(int i=cut;i<ids.size();i++){
                var v=member(level,i);
                ACTIVE.put(v,new Member(bravo,bravo.ids.size()));
                bravo.ids.add(v.getId());
            }
            ids.subList(cut,ids.size()).clear();
            follow(level,a);
            bravo.follow(level,pathB);
            if(Boolean.getBoolean("afterfall.rangeDebug"))
                System.out.println("[teams] split "+ids+" -> "+goal.toShortString()+" / "+bravo.ids+" -> "+bravo.goal.toShortString());
            return true;
        }

        void complete(ServerLevel level){
            if(!supplies.hauling()){finish(true);return;}
            support.reset();
            home=true;
            expires=level.getGameTime()+1800;
            SquadSupport.report(this,supplies.recalled?"Recalled. Returning to base.":"Building clear. Returning to base.");
        }

        void finish(boolean success){
            if(done)return;
            cancel();
            if(search==null)return;
            if(home && !success)SquadSupport.report(this,"Return incomplete. Undelivered items stay with the survivors.");
            String status=(supplies.recalled?"Recalled":success?"Search complete":"Search incomplete")+" - "+search.visited()+"/"+search.rooms()
                    +" areas visited, "+search.remaining()+" unchecked positions";
            if(source!=null)source.sendSuccess(()->Component.literal(status),false);
            if(Boolean.getBoolean("afterfall.rangeDebug"))System.out.println("[search] "+status);
        }

        void inspect(ServerLevel level,Villager lead){
            search.inspect(level,lead,goal);
            if(Boolean.getBoolean("afterfall.rangeDebug"))
                System.out.println("[search] "+lead.tickCount+" "+goal.toShortString()+" visited="+search.visited()+"/"+search.rooms()+" left="+search.remaining());
            if(teams!=null){teams.advance(level,this);return;}
            if(split(level))return;
            if(search.remaining()==0){
                if(!search.occupied(level,lead)){complete(level);return;}
                if(++checks>4){finish(false);return;}
            }
            var route=search.next(level,goal);
            if(route.isEmpty()){finish(false);return;}
            follow(level,route);
        }

        Villager member(ServerLevel level,int index){
            if(!(level.getEntity(ids.get(index)) instanceof Villager v) || !SquadTactics.guard(v))return null;
            var m=ACTIVE.get(v);
            return m!=null && m.group==this?v:null;
        }

        Villager promote(ServerLevel level){
            for(int i=1;i<ids.size();i++){
                var next=member(level,i);
                if(next==null || !mobile(next))continue;
                var replacement=BuildingRoute.find(level,feet(next),goal);
                if(replacement.isEmpty())continue;
                ids.remove(i);
                ids.removeFirst();
                ids.addFirst(next.getId());
                path=replacement;
                cursor=settled=0;
                for(int j=0;j<ids.size();j++){
                    var v=member(level,j);
                    if(v!=null){
                        var actor=ACTIVE.get(v);
                        actor.rank=j;
                        actor.assigned=null;
                    }
                }
                return next;
            }
            finish(false);
            return null;
        }

        boolean separated(ServerLevel level,Villager lead){
            for(int i=1;i<ids.size();i++){
                var v=member(level,i);
                if(v==null)continue;
                if(v.distanceToSqr(lead)>Math.max(100,(ids.size()+4)*(ids.size()+4)))return true;
                if(level.getGameTime()-contact>8 && ArmedSurvivors.pose(v).loading())return true;
            }
            return false;
        }
    }

    // Collapse before a doorway or stair and reserve a separate spot per rank.
    static BlockPos slot(ServerLevel level,List<BlockPos> path,int cursor,int rank){
        int back=2*((rank+1)/2);
        int i=Math.max(0,cursor-back);
        var center=path.get(i);
        var next=path.get(Math.min(path.size()-1,i+1));
        Direction ahead=Direction.getNearest(next.getX()-center.getX(),0,next.getZ()-center.getZ());
        boolean wide=!center.equals(next);
        for(int j=Math.max(0,i-1);wide && j<=Math.min(path.size()-1,cursor+1);j++){
            var p=path.get(j);
            if(p.getY()!=center.getY() || BuildingRoute.narrow(level,p))wide=false;
        }
        if(wide){
            var out=rank%2==1?ahead.getClockWise():ahead.getCounterClockWise();
            for(int d=1;d<=2;d++){
                for(int side:new int[]{-1,1}){
                    var cell=center.relative(out,d*side);
                    if(!BuildingRoute.floor(level,cell) || BuildingRoute.narrow(level,cell))wide=false;
                }
            }
            if(wide){
                // Do not fan out on the inside of a bend, where both
                // ranks would otherwise try to cross the leader's route.
                for(int j=i+1;j<Math.min(cursor+1,path.size());j++){
                    if(!path.get(j).equals(center.relative(ahead,j-i))){wide=false;break;}
                }
                if(wide)return center.relative(out,2);
            }
        }
        return path.get(Math.max(0,cursor-Math.min(2*rank,rank+2)));
    }

    private static BlockPos flank(ServerLevel level,Group g,int rank,BlockPos fallback){
        int i=Math.max(0,g.cursor-1);
        var at=g.path.get(i);
        if(i<1)return fallback;
        if(BuildingRoute.narrow(level,at)){
            if(i<2 || BuildingRoute.narrow(level,g.path.get(i-1)))return fallback;
            at=g.path.get(--i);
        }
        var prev=g.path.get(i-1);
        var facing=Direction.getNearest(at.getX()-prev.getX(),0,at.getZ()-prev.getZ());
        var side=rank%2==1?facing.getClockWise():facing.getCounterClockWise();
        if(rank>2)at=prev;
        var first=at.relative(side);
        if(!BuildingRoute.floor(level,first) || BuildingRoute.narrow(level,first))return fallback;
        var second=first.relative(side);
        return BuildingRoute.floor(level,second) && !BuildingRoute.narrow(level,second)?second:first;
    }

    private static final class Member {
        final Group group;
        int rank;
        List<BlockPos> detour=List.of();
        BlockPos assigned;
        int index,retry,still,yieldUntil;
        double speed;
        int movingAt=-100;
        int gateWait;
        // Reserve a narrow tile for the closest guard. Limit the hold so
        // a stationary shooter cannot indefinitely block everyone behind.
        boolean defer(ServerLevel level,Villager v,BlockPos p){
            if(!BuildingRoute.narrow(level,p) || feet(v).equals(p)){
                gateWait=0;return false;
            }
            if(++gateWait>12){if(gateWait>=23)gateWait=0;return false;}
            var gate=Vec3.atBottomCenterOf(p);
            double d=v.position().distanceToSqr(gate);
            for(var a:level.getEntitiesOfClass(Villager.class,new AABB(p).inflate(.85),
                    a->a!=v && serving(a,group.supplies))){
                double other=a.position().distanceToSqr(gate);
                if(other<.52 || other<d-.1 || Math.abs(other-d)<=.1 && a.getId()<v.getId())return true;
            }
            return false;
        }
        BlockPos pullout;

        // Two guards arriving shoulder to shoulder can both clip the jamb.
        // The second one backs off for a moment while the first crosses.
        BlockPos queue(ServerLevel level,Villager v,BlockPos next){
            if(v.tickCount<yieldUntil && pullout!=null)return pullout;
            if(next==null || still<3 || !(level.getBlockState(next).getBlock()
                    instanceof net.minecraft.world.level.block.DoorBlock))return next;
            var cell=feet(v);
            if(cell.distManhattan(next)!=1)return next;
            for(var other:level.getEntitiesOfClass(Villager.class,new AABB(next).inflate(1.2),
                    a->a.getId()<v.getId() && serving(a,group.supplies) && a.distanceToSqr(v)<2.25)){
                var away=Direction.getNearest(cell.getX()-next.getX(),0,cell.getZ()-next.getZ());
                for(var dir:List.of(away,away.getClockWise(),away.getCounterClockWise())){
                    var space=cell.relative(dir);
                    if(!BuildingRoute.floor(level,space) || BuildingRoute.narrow(level,space)
                            || !level.getEntitiesOfClass(Villager.class,new AABB(space).deflate(.08),a->a!=v).isEmpty())continue;
                    retry=0;
                    yieldUntil=v.tickCount+11;
                    return pullout=space;
                }
            }
            return next;
        }
        // Ease off before a teammate in the same lane. Look only forwards,
        // keeping a clear leader at crossings and an escape speed at doors.
        double pace(ServerLevel level,Villager v,Vec3 step,boolean choke){
            double target=rank==0?.69:.78;
            if(step.horizontalDistanceSqr()<.001 || still>=5)return target;
            Vec3 forward=new Vec3(step.x,0,step.z).normalize();
            for(int i=0;i<group.ids.size();i++){
                var other=group.member(level,i);
                if(other==null || other==v || other.distanceToSqr(v)>4)continue;
                var delta=other.position().subtract(v.position());
                double front=delta.dot(forward);
                if(front<=0 || Math.abs(delta.y)>.55 || delta.horizontalDistanceSqr()-front*front>.40)continue;
                var peer=ACTIVE.get(other);
                if(peer==null || peer.rank>=rank && other.getDeltaMovement().dot(forward)<.035)continue;
                double spacing=choke?1.58:1.23;
                if(front<spacing)target=Math.min(target,.32+.40*Math.max(0,front-.44)/(spacing-.44));
            }
            // Avoid surging as the guard ahead clears a lane. Slow promptly
            // for a short gap and ease back up to marching speed.
            if(v.tickCount-movingAt>4)speed=.48;
            movingAt=v.tickCount;
            speed+=Math.clamp(target-speed,-.25,.085);
            return speed;
        }
        Vec3 previous=Vec3.ZERO;
        Member(Group g,int rank){group=g;this.rank=rank;}
        BlockPos waypoint(ServerLevel level,Villager v,BlockPos dest){
            int tick=v.tickCount;
            if(near(v,dest))return null;
            if(!dest.equals(assigned) || tick>=retry){
                assigned=dest;
                detour=BuildingRoute.find(level,feet(v),dest);
                index=detour.size()>1?1:0;
                retry=tick+16;
            }
            while(index<detour.size()-1 && near(v,detour.get(index)))index++;
            return detour.isEmpty()?null:detour.get(index);
        }
    }

    private static boolean near(Villager v,BlockPos p){
        return v.position().distanceToSqr(Vec3.atBottomCenterOf(p))<.17;
    }
    static int team(Villager v){
        var m=ACTIVE.get(v);
        if(m==null || m.group.done)return 0;
        var pair=m.group.teams;
        return pair==null?1:pair.rally!=null?4:pair.alpha==m.group?2:3;
    }
    static void spent(Villager v,net.minecraft.world.item.ItemStack stack){
        var m=ACTIVE.get(v);
        if(m!=null && m.group.search!=null)m.group.supplies.spent(v,stack);
    }
    static boolean ordered(Villager v){return ACTIVE.containsKey(v);}
    static void forget(Villager v){
        var m=ACTIVE.remove(v);
        if(m!=null && m.group.support.working(v))m.group.support.reset();
        ArmedSurvivors.work(v,0);
    }

    static boolean drive(Villager v,Zombie target,boolean busy){
        var m=ACTIVE.get(v);
        if(m==null){
            if(target==null && !busy)SupplyRuns.standby(v);
            return false;
        }
        var g=m.group;
        var level=(ServerLevel)v.level();
        if(!g.done && g.teams!=null){
            g.teams.update(level);
            m=ACTIVE.get(v);
            g=m.group;
        }
        boolean returning=g.teams!=null && g.teams.rally!=null;
        var lead=returning || g.home?v:g.member(level,0);
        if(lead==null && !g.done)lead=g.promote(level);
        long now=level.getGameTime();
        if(now>=g.expires)g.finish(false);
        if(g.done || lead==null || !mobile(v)){
            forget(v);
            return false;
        }
        if(target!=null)g.contact=now;
        boolean supporting=g.teams!=null && g.teams.caller!=null;
        if(!g.home && !returning && !supporting && g.search!=null){
            if(target!=null)g.support.reset();
            else g.support.update(level,g,now);
        }
        boolean task=g.support.active() && !returning && !supporting && target==null;
        if(!g.home)ArmedSurvivors.work(v,task?g.support.action(v):0);
        else if(target!=null || ArmedSurvivors.pose(v).loading())g.supplies.interrupt(v);
        if(task || supporting)g.lastMove=now;
        if(!g.home && !returning && m.rank==0 && g.search!=null){
            if(g.lastMove==0)g.lastMove=now;
            if(now-Math.max(g.lastMove,g.contact)>300){g.finish(false);return false;}
        }
        if(busy && (target!=null || ArmedSurvivors.pose(v).loading())){
            return false;
        }
        if(target!=null && v.distanceToSqr(target)<14 && v.onGround()
                && !BuildingRoute.narrow(level,feet(v)))return false;
        v.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        v.getNavigation().stop();
        BlockPos dest;
        if(g.home){
            dest=g.supplies.returning(level,g,v,target!=null || now-g.contact<12);
        }else if(returning){
            dest=g.teams.arrived(level,v)?null:g.teams.rally;
        }else if(supporting){
            var point=g.teams.supportPoint;
            boolean nearCall=Math.abs(v.getY()-point.getY())<1 && point.closerToCenterThan(v.position(),3.9)
                    && SquadSupport.visible(level,v,point);
            dest=nearCall?null:point;
        }else if(task){
            dest=g.support.destination(v);
        }else if(m.rank==0){
            // The origin may be the rounded top of a lantern or a crate.
            // It is a route anchor, not a waypoint to re-enter or stand on.
            if(g.cursor==0 && g.path.size()>1 && feet(v).equals(g.path.getFirst()))g.cursor++;
            while(g.cursor<g.path.size()-1 && near(v,g.path.get(g.cursor))){
                g.cursor++;
                g.lastMove=now;
            }
            dest=g.path.get(g.cursor);
            if(near(v,g.goal)){
                if(g.search==null){
                    if(target==null && ++g.settled>=50)g.done=true;
                    if(target!=null)g.settled=0;
                }else if(target!=null || now-g.contact<9 || ArmedSurvivors.pose(v).loading())g.settled=0;
                else if(++g.settled>=8)g.inspect(level,v);
                else{
                    float turn=30*net.minecraft.util.Mth.sin(g.settled*net.minecraft.util.Mth.PI/4);
                    v.setYHeadRot(v.getYRot()+turn);
                }
                dest=null;
            }else{
                g.settled=0;
                if(g.separated(level,v))dest=null;
            }
        }else{
            dest=slot(level,g.path,g.cursor,m.rank);
            if(level.getGameTime()-g.contact<18)dest=flank(level,g,m.rank,dest);
            if(g.cursor<2*m.rank && v.distanceToSqr(lead)<5)dest=null;
        }
        boolean engaged=target!=null && ArmedSurvivors.clear(level,v,target,v.getEyePosition().add(0,-.17,0),
                ArmedSurvivors.aimAt(v,target));
        boolean choke=false;
        for(int i=Math.max(0,g.cursor-3);i<=Math.min(g.path.size()-1,g.cursor+1);i++){
            if(BuildingRoute.narrow(level,g.path.get(i))){choke=true;break;}
        }
        if(engaged && (v.distanceToSqr(target)<4 || !choke && v.distanceToSqr(target)<(m.rank==0?38:10)))dest=null;
        if(Boolean.getBoolean("afterfall.rangeDebug") && v.tickCount%20==0)
            System.out.println("[order] "+v.tickCount+" #"+m.rank+" "+g.cursor+" "+feet(v).toShortString()+" -> "+(dest==null?"wait":dest.toShortString()));
        if(dest==null || near(v,dest)){
            v.setSpeed(0);v.setXxa(0);v.setZza(0);
            m.still=0;
            return true;
        }
        var waypoint=m.waypoint(level,v,dest);
        if(v.position().distanceToSqr(m.previous)<.003)m.still++;else m.still=0;
        m.previous=v.position();
        waypoint=m.queue(level,v,waypoint);
        if(m.still>=18){
            m.still=0;
            m.retry=0;
            if(!g.home && !returning && !supporting && !task && m.rank==0){
                var revised=BuildingRoute.find(level,feet(v),g.goal);
                if(!revised.isEmpty()){g.path=revised;g.cursor=0;}
            }
        }
        if(waypoint==null){v.getMoveControl().strafe(0,0);return true;}
        if(m.defer(level,v,waypoint)){
            v.setSpeed(0);v.setZza(0);v.setXxa(0);return true;
        }
        BuildingRoute.open(level,v,waypoint);
        BuildingRoute.open(level,v,v.blockPosition());
        Vec3 at=Vec3.atBottomCenterOf(waypoint);
        Vec3 step=at.subtract(v.position());
        float yaw=(float)Math.toDegrees(Math.atan2(-step.x,step.z));
        if(target==null && !busy){
            float diff=Math.abs(net.minecraft.util.Mth.wrapDegrees(yaw-v.getYRot()));
            float heading=net.minecraft.util.Mth.approachDegrees(v.getYRot(),yaw,Math.min(22,4+diff*.32f));
            v.setYRot(heading);
            v.setYHeadRot(heading);
            v.setYBodyRot(heading);
            v.setXRot(net.minecraft.util.Mth.approachDegrees(v.getXRot(),0,8));
        }
        if(BuildingRoute.narrow(level,waypoint) || !engaged || Math.abs(step.y)>.32 || (choke && Math.abs(step.x)+Math.abs(step.z)>.6)){
            double pace=m.pace(level,v,step,choke);
            if(v.getFirstPassenger() instanceof Villager && g.home){
                // A mounted mob can take over its vehicle's move controller.
                // Follow the same validated waypoints using collision-resolved
                // ground steps. Leave gravity and vertical collisions intact.
                var horizontal=new Vec3(step.x,0,step.z);
                double distance=horizontal.length();
                double speed=Math.min(.13,v.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED)*pace*.76);
                v.setXxa(0);v.setZza(0);
                v.setDeltaMovement(0,v.getDeltaMovement().y,0);
                if(distance>.001 && (v.onGround() || Math.abs(step.y)<.03))
                    v.move(net.minecraft.world.entity.MoverType.SELF,horizontal.scale(Math.min(speed,distance)/distance));
                return true;
            }
            if(v.isVehicle())pace*=.76;
            if(SurvivorLife.has(v,SurvivorLife.TIRED|SurvivorLife.SICK))pace*=.87;
            v.getMoveControl().setWantedPosition(at.x,v.getY(),at.z,pace);
        }else{
            double a=Math.toRadians(v.getYRot()-yaw);
            v.getMoveControl().strafe((float)Math.cos(a),(float)Math.sin(a));
        }
        return true;
    }
}
