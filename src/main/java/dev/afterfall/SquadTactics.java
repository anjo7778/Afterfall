package dev.afterfall;

import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import static dev.afterfall.ArmedSurvivors.*;

/** One short, walkable move at a time. The villager still travels through normal
 * move control, terrain collision and knockback. No entity references survive a tick. */
final class SquadTactics {
    private int scan,plan,contact=-100,enemy=-1,help=-1;
    private boolean loading,duck,paused;
    private Vec3 last;
    Vec3 goal;
    private Vec3 steering;
    private Step route;

    static double priority(Villager self,Zombie z,Villager friend){
        double personal=self.distanceTo(z);
        if(personal<3)return personal-10;
        if(friend==null)return personal;
        double danger=z.distanceTo(friend);
        return Math.min(personal, danger*.72+personal*.12-(z.getTarget()==friend?4:0));
    }

    static boolean screen(ServerLevel level,Villager v,Vec3 at,Vec3 danger){
        var from=at.add(0,.76,0);
        return level.clip(new ClipContext(from,danger.add(0,.76,0),ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,v)).getType()==HitResult.Type.BLOCK;
    }

    // Do not count a distant wall as protection. Check both the standing space
    // and support under every half-step so we don't strafe into a drop.
    static boolean walkable(ServerLevel level,Villager v,Vec3 to){
        return segment(level,v,v.position(),to);
    }

    private static boolean segment(ServerLevel level,Villager v,Vec3 start,Vec3 to){
        int steps=Math.max(1,(int)Math.ceil(2*start.distanceTo(to)));
        for(int i=1;i<=steps;i++){
            Vec3 p=start.lerp(to,(double)i/steps);
            var feet=BlockPos.containing(p);
            if(!level.hasChunkAt(feet) || !level.getBlockState(feet.below()).isFaceSturdy(level,feet.below(),net.minecraft.core.Direction.UP)
                    || !level.getFluidState(feet).isEmpty() || !level.getBlockState(feet).isAir()
                    || !level.noCollision(v,v.getBoundingBox().move(p.subtract(v.position())).deflate(.01)))return false;
        }
        return true;
    }

    private static boolean sheltered(ServerLevel level,Villager v,Vec3 at,Vec3 threat){
        var distance=at.distanceTo(threat);
        return distance>1 && screen(level,v,at,at.lerp(threat,Math.min(1,1.75/distance)));
    }

    static boolean friendly(Villager v,Villager other){
        return v.getTeam()==null || other.getTeam()==null || v.isAlliedTo(other);
    }

    static boolean guard(Villager other){
        return other.isAlive() && !other.isBaby() && !other.isSleeping() && !other.isNoAi()
                && weapon(other).getItem() instanceof mod.pbj.item.GunItem gun && supported(gun);
    }

    private static boolean clearAt(ServerLevel level,Villager self,Zombie target,Vec3 at){
        return clear(level,self,target,at.add(0,self.getEyeHeight()-.17,0),target.getBoundingBox().getCenter().add(0,.32,0));
    }

    // Small same-floor flood fill. Score the endpoint, then walk the longest
    // clear segment of the route. Every segment is checked again while moving.
    private record Step(Vec3 at,Step previous,int depth){}
    private static java.util.Collection<Step> nearby(ServerLevel level,Villager v){
        var cells=new java.util.HashMap<BlockPos,Step>();
        var queue=new java.util.ArrayDeque<BlockPos>();
        var start=v.blockPosition();
        cells.put(start,new Step(v.position(),null,0));
        queue.add(start);
        while(!queue.isEmpty()){
            var here=queue.removeFirst();
            Step previous=cells.get(here);
            if(previous.depth>=7)continue;
            for(var direction:net.minecraft.core.Direction.Plane.HORIZONTAL){
                var p=here.relative(direction);
                if(cells.containsKey(p) || p.distSqr(start)>20)continue;
                var at=Vec3.atBottomCenterOf(p);
                if(!segment(level,v,previous.at,at))continue;
                cells.put(p,new Step(at,previous,previous.depth+1));
                queue.addLast(p);
            }
        }
        return cells.values();
    }

    private Vec3 waypoint(ServerLevel level,Villager v){
        if(goal==null)return null;
        for(Step step=route;step!=null && step.previous!=null;step=step.previous){
            if(!walkable(level,v,step.at))continue;
            if(v.position().distanceToSqr(step.at)>.095)return step.at;
        }
        goal=null;
        return null;
    }

    private void choose(ServerLevel level,Villager v,Zombie z,List<Villager> allies,Villager friend){
        Vec3 origin=v.position(),toward=last.subtract(origin).multiply(1,0,1).normalize();
        double distance=last.distanceTo(origin);
        boolean pinned=z==null || !clearAt(level,v,z,origin);
        boolean danger=distance<5.5;
        boolean exposed=!sheltered(level,v,origin,last);
        route=null;
        double high=-1000;
        for(var candidate:nearby(level,v)){
            Vec3 point=candidate.at;
            var delta=point.subtract(origin);
            double length=delta.length(),advance=delta.dot(toward),range=point.distanceTo(last);
            if(range<Math.min(distance,3.5) || ((loading || danger) && advance>.6))continue;
            double score=-length*.58-candidate.depth*.28;
            for(var mate:allies){
                double gap=point.distanceToSqr(mate.position());
                if(gap<3.6)score-=18;
                var reserved=destination(mate);
                if(reserved!=null && reserved.distanceToSqr(point)<2.6)score-=18;
            }
            boolean covered=sheltered(level,v,point,last);
            if(covered)score+=loading?24:6;
            if(danger)score+=(range-distance)*3.8;
            if(loading){
                if(exposed && !covered)score+=Math.min(2.7,range-distance)*1.85;
            }else{
                if(z!=null?clearAt(level,v,z,point):!screen(level,v,point.add(0,.65,0),last.add(0,.45,0)))score+=14;
                if(friend!=null){
                    // Stay off the reloader's shoulder and move up to screen it.
                    double ahead=point.subtract(friend.position()).dot(toward);
                    score-=1.9*Math.abs(1.8-ahead)+.78*Math.abs(3.2-point.distanceTo(friend.position()));
                }else if(!danger && !pinned && exposed && distance>12){
                    score+=Math.min(2.5,advance)*1.32;
                }
            }
            if(score>high){high=score;route=length>.55?candidate:null;}
        }
        goal=route==null?null:route.at;
    }

    private Zombie acquire(ServerLevel level,Villager v,double reach,Villager friend){
        var seen=level.getEntitiesOfClass(Zombie.class,v.getBoundingBox().inflate(reach,8,reach),
                z->z.isAlive() && !v.isAlliedTo(z) && v.distanceToSqr(z)<=reach*reach && v.hasLineOfSight(z));
        seen.sort(Comparator.comparingDouble(z->priority(v,z,friend)-(z.getId()==enemy?.85:0)+(z.invulnerableTime>10?2.6:0)));
        for(var z:seen)if(clearAt(level,v,z,v.position()))return z;
        return seen.isEmpty()?null:seen.getFirst();
    }

    Zombie update(ServerLevel level,Villager v,double reach,boolean reload){
        int tick=v.tickCount;
        Zombie target=enemy>=0 && level.getEntity(enemy) instanceof Zombie z && z.isAlive()
                && !v.isAlliedTo(z) && v.distanceToSqr(z)<=reach*reach?z:null;
        boolean transition=reload!=loading;
        if(transition || tick>=scan || (enemy>=0 && target==null)){
            loading=reload;
            scan=tick+5;
            var allies=level.getEntitiesOfClass(Villager.class,v.getBoundingBox().inflate(12,4,12),
                    a->a!=v && guard(a) && friendly(v,a));
            var friend=allies.stream().filter(a->pose(a).loading())
                    .min(Comparator.comparingDouble(v::distanceToSqr)).orElse(null);
            int buddy=friend==null?-1:friend.getId();
            target=acquire(level,v,reach,friend);
            enemy=target==null?-1:target.getId();
            if(target!=null){last=target.position();contact=tick;}
            else if(last!=null && pose(v).loading())contact=tick;
            if((loading || !BuildingSweep.ordered(v) || target!=null && v.distanceToSqr(target)<20) && last!=null && tick-contact<45 && v.onGround() && v.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED)>0 && (transition || buddy!=help || tick>=plan)){
                choose(level,v,target,allies,friend);
                plan=tick+20;
            }
            help=buddy;
        }
        if(last==null || tick-contact>=45){release(v);return null;}
        if(v.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED)<=0
                || v.isPassenger() || v.isLeashed() || v.isInWater() || v.isTrading()){stopMoving(v);return target;}
        paused=false;
        v.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        v.getNavigation().stop();
        if(goal!=null && v.position().distanceToSqr(goal)<.15)goal=null;
        steering=waypoint(level,v);
        boolean takeKnee=loading && goal==null && sheltered(level,v,v.position(),last);
        if(duck!=takeKnee){duck=takeKnee;v.setShiftKeyDown(duck);}
        return target;
    }

    void steer(Villager v){
        if(last==null || paused)return;
        float forward=0,side=0;
        if(steering!=null){
            Vec3 step=steering.subtract(v.position()).normalize();
            double angle=Math.toRadians(v.getYRot());
            forward=(float)(step.z*Math.cos(angle)-step.x*Math.sin(angle));
            side=(float)(step.x*Math.cos(angle)+step.z*Math.sin(angle));
        }
        v.getMoveControl().strafe(forward,side);
    }

    private void stopMoving(Villager v){
        paused=true;
        if(duck)v.setShiftKeyDown(false);
        duck=false;
        goal=steering=null;
        route=null;
    }

    void release(Villager v){
        stopMoving(v);
        last=null;
        enemy=help=-1;
        plan=0;
    }
}
