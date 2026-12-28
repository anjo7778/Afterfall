package dev.afterfall;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** A snapshot of the connected indoor floor, independent of occupants and of the recorder. */
final class RoomSearch {
    private static final int LIMIT=4096;
    private final Map<BlockPos,List<BlockPos>> links=new HashMap<>();
    private final Map<BlockPos,Integer> zones=new HashMap<>();
    private final Set<BlockPos> unseen=new LinkedHashSet<>();
    private final Set<Integer> entered=new HashSet<>();
    private final BlockPos seed;
    private int rooms;
    private RoomSearch(BlockPos seed){this.seed=seed;}

    private static boolean indoors(ServerLevel level,BlockPos p){
        for(int dy=2;dy<=16;dy++){
            var roof=p.above(dy);
            if(!level.getBlockState(roof).getCollisionShape(level,roof).isEmpty())return true;
        }
        return false;
    }

    static RoomSearch map(ServerLevel level,BlockPos seed){
        if(!BuildingRoute.floor(level,seed) || !indoors(level,seed))return null;
        var plan=new RoomSearch(seed);
        var queue=new ArrayDeque<BlockPos>();
        queue.add(seed);
        plan.links.put(seed,new ArrayList<>());
        while(!queue.isEmpty()){
            var p=queue.remove();
            if(!BuildingRoute.narrow(level,p))plan.unseen.add(p);
            for(var dir:Direction.Plane.HORIZONTAL){
                var n=BuildingRoute.next(level,p,dir);
                if(n==null)continue;
                if(!plan.links.containsKey(n)){
                    if(!indoors(level,n))continue;
                    if(plan.links.size()>=LIMIT || n.distManhattan(seed)>76)return null;
                    plan.links.put(n,new ArrayList<>());
                    queue.add(n);
                }
                plan.links.get(p).add(n);
            }
        }
        // Doors and stair treads connect zones but don't let a glimpse from
        // the corridor count as a visit to the next room.
        for(var cell:plan.unseen){
            if(plan.zones.containsKey(cell))continue;
            plan.zones.put(cell,++plan.rooms);
            queue.add(cell);
            while(!queue.isEmpty()){
                var p=queue.remove();
                for(var n:plan.links.get(p))
                    if(n.getY()==p.getY() && plan.unseen.contains(n)
                            && plan.zones.putIfAbsent(n,plan.rooms)==null)queue.add(n);
            }
        }
        return plan.rooms==0?null:plan;
    }

    int zone(BlockPos p){return zones.getOrDefault(p,0);}
    // The last unseen cell may be against a wall or behind a crate. Choose
    // an open meeting point in its room, then inspect the remaining cells.
    BlockPos meetingPoint(ServerLevel level,BlockPos at){
        int room=zone(at);
        if(room==0)return at;
        var best=at;
        double score=-1;
        for(var point:BlockPos.betweenClosed(at.offset(-5,0,-5),at.offset(5,0,5))){
            if(zone(point)!=room || !BuildingRoute.floor(level,point))continue;
            double value=-point.distSqr(at)*.08;
            for(var cell:BlockPos.betweenClosed(point.offset(-2,0,-2),point.offset(2,0,2)))
                if(zone(cell)==room)value+=cell.distSqr(point)<=2?3:1;
            if(value>score){best=point.immutable();score=value;}
        }
        return best;
    }

    int rooms(){return rooms;}
    int visited(){return entered.size();}
    int remaining(){return unseen.size();}
    boolean contains(BlockPos pos){return links.containsKey(pos);}

    void inspect(ServerLevel level,Villager leader,BlockPos at){
        var room=zones.get(at);
        if(room==null)return;
        entered.add(room);
        Vec3 eye=leader.getEyePosition();
        unseen.removeIf(p->room.equals(zones.get(p)) && p.distSqr(at)<=121
                && (p.equals(at) || level.clip(new ClipContext(eye,Vec3.atBottomCenterOf(p).add(0,.95,0),
                        ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,leader)).getType()==HitResult.Type.MISS));
    }

    // Recheck a room if a zombie wandered into it after the first pass.
    // This is a completion check only. It never gives a guard a target.
    boolean occupied(ServerLevel level,Villager leader){
        var repeat=new HashSet<Integer>();
        for(var z:level.getEntitiesOfClass(Zombie.class,new AABB(seed).inflate(77),
                z->z.isAlive() && !leader.isAlliedTo(z))){
            var pos=z.blockPosition();
            if(!contains(pos) && contains(pos.above()))pos=pos.above();
            if(!contains(pos))continue;
            if(zones.containsKey(pos))repeat.add(zones.get(pos));
            else for(var n:links.get(pos))if(zones.containsKey(n))repeat.add(zones.get(n));
            if(repeat.isEmpty())repeat.addAll(zones.values());
        }
        if(repeat.isEmpty())return false;
        for(var e:zones.entrySet())if(repeat.contains(e.getValue()))unseen.add(e.getKey());
        return true;
    }

    // Breadth-first routes stay indoors. Prefer open viewpoints a few steps
    // inside the room, finishing nearby blind spots before changing floors.
    List<BlockPos> next(ServerLevel level,BlockPos at){
        return next(level,at,0,false);
    }

    List<BlockPos> next(ServerLevel level,BlockPos at,int reserved,boolean preferOtherFloor){
        if(!contains(at))return List.of();
        var queue=new ArrayDeque<BlockPos>();
        var prev=new HashMap<BlockPos,BlockPos>();
        var depth=new HashMap<BlockPos,Integer>();
        depth.put(at,0);
        queue.add(at);
        int best=Integer.MAX_VALUE;
        BlockPos goal=null;
        while(!queue.isEmpty()){
            var p=queue.remove();
            int d=depth.get(p);
            if(d-8>best)break;
            if(unseen.contains(p) && zone(p)!=reserved){
                boolean same=p.getY()==at.getY();
                int score=d+(preferOtherFloor?(same?LIMIT:0):(same?0:16));
                if(!zones.get(p).equals(zones.get(at)))score+=10;
                for(var n:links.get(p))if(unseen.contains(n))score-=2;
                if(score<best){best=score;goal=p;}
            }
            for(var n:links.get(p)){
                if(depth.containsKey(n) || !BuildingRoute.floor(level,n))continue;
                prev.put(n,p);
                depth.put(n,d+1);
                queue.add(n);
            }
        }
        var result=new ArrayList<BlockPos>();
        for(var p=goal;p!=null;p=prev.get(p))result.add(p);
        Collections.reverse(result);
        return result;
    }
}
