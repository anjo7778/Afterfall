package dev.afterfall;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.entity.npc.Villager;

/** Loaded terrain only. A stair node represents the high surface of its tread. */
final class BuildingRoute {
    private BuildingRoute(){}
    private static boolean clear(ServerLevel level,BlockPos p){
        var state=level.getBlockState(p);
        if(state.getBlock() instanceof DoorBlock door)
            return door.isOpen(state) || door.type().canOpenByHand();
        return state.getFluidState().isEmpty() && !state.is(Blocks.FIRE) && !state.is(Blocks.SOUL_FIRE)
                && state.getCollisionShape(level,p).isEmpty();
    }

    static boolean floor(ServerLevel level,BlockPos p){
        if(!level.hasChunkAt(p) || level.isOutsideBuildHeight(p) || !level.getWorldBorder().isWithinBounds(p))return false;
        var ground=level.getBlockState(p.below());
        return !ground.is(Blocks.MAGMA_BLOCK) && !ground.is(Blocks.CAMPFIRE) && !ground.is(Blocks.SOUL_CAMPFIRE)
                && (ground.isFaceSturdy(level,p.below(),Direction.UP)
                    || ground.getBlock() instanceof StairBlock && ground.getValue(StairBlock.HALF)==Half.BOTTOM)
                && clear(level,p) && clear(level,p.above());
    }

    private static boolean up(ServerLevel level,BlockPos from,Direction dir){
        var block=level.getBlockState(from.relative(dir));
        return block.getBlock() instanceof StairBlock && block.getValue(StairBlock.HALF)==Half.BOTTOM
                && block.getValue(StairBlock.FACING)==dir && clear(level,from.above(2));
    }

    static BlockPos next(ServerLevel level,BlockPos p,Direction d){
        var n=p.relative(d);
        if(!level.hasChunkAt(n))return null;
        if(floor(level,n))return n;
        if(up(level,p,d) && floor(level,n.above()))return n.above();
        if(floor(level,n.below()) && up(level,n.below(),d.getOpposite()))return n.below();
        return null;
    }

    private record Node(BlockPos at,int steps,int estimate,Node prev){}
    static List<BlockPos> find(ServerLevel level,BlockPos start,BlockPos dest){
        if(start.distManhattan(dest)>80 || !floor(level,dest))return List.of();
        var queue=new PriorityQueue<Node>(Comparator.comparingInt(Node::estimate).thenComparingInt(n->-n.steps));
        var best=new HashMap<BlockPos,Integer>();
        best.put(start,0);
        queue.add(new Node(start,0,0,null));
        while(!queue.isEmpty() && best.size()<2400){
            var node=queue.remove();
            if(node.steps>best.get(node.at))continue;
            if(node.at.equals(dest)){
                var path=new ArrayList<BlockPos>();
                for(;node!=null;node=node.prev)path.add(node.at);
                Collections.reverse(path);
                return path;
            }
            if(node.steps>=96)continue;
            for(var dir:Direction.Plane.HORIZONTAL){
                var at=next(level,node.at,dir);
                // Combat or vanilla navigation can leave a guard on a railing
                // or crate. Only the actual origin may step off a one-block
                // ledge. Do not introduce drops into the room graph.
                if(at==null && node.prev==null){
                    var landing=start.relative(dir).below();
                    if(floor(level,landing) && clear(level,landing.above(2)))at=landing;
                }
                if(at==null || best.getOrDefault(at,Integer.MAX_VALUE)<=node.steps+1)continue;
                best.put(at,node.steps+1);
                int distance=Math.max(Math.abs(dest.getY()-at.getY()),
                        Math.abs(dest.getX()-at.getX())+Math.abs(dest.getZ()-at.getZ()));
                queue.add(new Node(at,node.steps+1,node.steps+1+distance,node));
            }
        }
        return List.of();
    }

    static boolean narrow(ServerLevel level,BlockPos at){
        if(!level.hasChunkAt(at))return true;
        return level.getBlockState(at).getBlock() instanceof DoorBlock
                || level.getBlockState(at.below()).getBlock() instanceof StairBlock;
    }

    static void open(ServerLevel level,Villager v,BlockPos at){
        if(!at.closerToCenterThan(v.position(),2.2))return;
        var state=level.getBlockState(at);
        if(state.getBlock() instanceof DoorBlock door && door.type().canOpenByHand() && !door.isOpen(state))
            door.setOpen(v,level,state,at,true);
    }
}
