package dev.afterfall;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.*;

final class RoadNavigation extends GroundPathNavigation {
    RoadNavigation(Mob mob,Level level) { super(mob,level); }
    @Override protected PathFinder createPathFinder(int limit) {
        nodeEvaluator=new WalkNodeEvaluator(){
            private final net.minecraft.core.BlockPos.MutableBlockPos floor=new net.minecraft.core.BlockPos.MutableBlockPos();
            @Override public int getNeighbors(Node[] out,Node from) {
                int count=super.getNeighbors(out,from);
                for (int i=0;i<count;i++) {
                    var node=out[i];
                    if (node.type!=PathType.WALKABLE || node.costMalus>0) continue;
                    var pos=floor.set(node.x,node.y-1,node.z);
                    if (!RoadBed.route(currentContext.getBlockState(pos)))
                        node.costMalus=mob.isPassenger()?3F:.85F;
                }
                return count;
            }
        };
        nodeEvaluator.setCanPassDoors(true);
        return new PathFinder(nodeEvaluator,limit);
    }
}
