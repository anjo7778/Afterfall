package dev.afterfall;

import dev.afterfall.Construction.Order;
import dev.afterfall.SettlementRoster.Settlement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/** Current-tick native shell surveys only. No saved permission, search for alternate sites or chunk tickets. */
final class GovernorSurvey {
    enum Result { WAIT, BLOCKED, CLEAR }
    private GovernorSurvey() {}

    static boolean required(SettlementData data, Settlement site) {
        var office = data.governors.office(site);
        return site.kind()==SettlementRoster.Owner.PLAYER && office!=null && office.mode()!=Governor.Mode.PAUSED;
    }

    static Result approve(ServerLevel level, SettlementData data, Settlement site, Player founder, Order proposed) {
        if (!required(data,site) || data.assigned(site) || !data.mutable(site)) return Result.BLOCKED;
        var result=check(level,data,site,founder,proposed,null,false);
        if (result!=Result.CLEAR) return result;
        return data.enqueue(site,proposed) ? Result.CLEAR : Result.BLOCKED;
    }

    // Inclusive world coordinates, including the outer edge at negative chunk boundaries.
    record Box(int left, int north, int right, int south) {
        Box {
            if (left>right || north>south || left < -30000100 || north < -30000100
                    || right>30000100 || south>30000100) throw new IllegalArgumentException("Invalid survey bounds");
        }
        Box grow(int n) { return new Box(left-n,north-n,right+n,south+n); }
        Box union(Box b) {
            return new Box(Math.min(left,b.left), Math.min(north,b.north),
                    Math.max(right,b.right), Math.max(south,b.south));
        }
        boolean overlaps(Box b) {
            return left <= b.right && b.left <= right && north <= b.south && b.north <= south;
        }
        boolean contains(int x,int z) { return left<=x && x<=right && north<=z && z<=south; }
        static Box plot(Order o) {
            int w=o.plan().width/2, d=o.plan().depth/2;
            return new Box(o.x()-w,o.z()-d,o.x()+w,o.z()+d);
        }
        static Box point(int x,int z) { return new Box(x,z,x,z); }
    }

    // Native settlements have no imported district geometry. Keep a fixed three-wide approach
    // ending outside each shell. Never reroute an accepted order around a new obstruction.
    static void route(List<Box> roads,int x,int z,int endX,int endZ,boolean xFirst) {
        var bend = Box.point(xFirst ? endX : x, xFirst ? z : endZ);
        roads.add(Box.point(x,z).union(bend).grow(1));
        roads.add(bend.union(Box.point(endX,endZ)).grow(1));
    }

    static BlockPos approach(int x,int z,Order o) {
        int dx=x-o.x(), dz=z-o.z();
        boolean eastWest = Math.abs(dx)>=Math.abs(dz);
        return new BlockPos(o.x() + (eastWest ? Integer.signum(dx)*(o.plan().width/2+2) : 0),
                o.y(), o.z() + (eastWest ? 0 : Integer.signum(dz)*(o.plan().depth/2+2)));
    }

    static List<Box> access(Settlement home, BlockPos depot, List<Order> orders) {
        var roads = new ArrayList<Box>();
        int x=depot.getX(), z=depot.getZ();
        route(roads,home.x(),home.z(),x,z,true);
        for (var o : orders) {
            var end=approach(x,z,o);
            route(roads,x,z,end.getX(),end.getZ(),end.getX()==o.x());
        }
        return roads;
    }

    static boolean complete(ServerLevel level, Box b, int y, int height) {
        if (level.isOutsideBuildHeight(y-2) || level.isOutsideBuildHeight(y+height)
                || !level.getWorldBorder().isWithinBounds(new BlockPos(b.left,y,b.north))
                || !level.getWorldBorder().isWithinBounds(new BlockPos(b.right,y,b.south))) return false;
        for (int x=b.left>>4;x<=b.right>>4;x++) for (int z=b.north>>4;z<=b.south>>4;z++) {
            var pos=new BlockPos(x<<4,y,z<<4);
            if (!level.hasChunkAt(pos) || !level.areEntitiesLoaded(ChunkPos.asLong(x,z))
                    || !level.isPositionEntityTicking(pos)) return false;
        }
        return true;
    }

    private static boolean natural(Block b) {
        return b==Blocks.GRASS_BLOCK || b==Blocks.DIRT || b==Blocks.COARSE_DIRT || b==Blocks.PODZOL
                || b==Blocks.STONE || b==Blocks.GRANITE || b==Blocks.ANDESITE || b==Blocks.DIORITE
                || b==Blocks.DEEPSLATE || b==Blocks.GRAVEL || b==Blocks.SAND || b==Blocks.SANDSTONE;
    }

    static Result check(ServerLevel level, SettlementData data, Settlement home, Player founder,
                        Order proposal, BlockPos supply, boolean justPlaced) {
        return survey(level,data,home,founder,proposal,supply,justPlaced,data.lots.constraints(home),-1);
    }

    static Result checkLot(ServerLevel level, SettlementData data, Settlement home, Player founder,
                           GovernorLots.Choice choice) {
        return survey(level,data,home,founder,choice.order(),null,false,List.of(choice),-1);
    }

    static Result resolution(ServerLevel level,SettlementData data,Settlement home,Player founder,int index) {
        return survey(level,data,home,founder,null,null,false,data.lots.constraints(home),index);
    }

    private static Result survey(ServerLevel level, SettlementData data, Settlement home, Player founder,
                                 Order proposal, BlockPos supply, boolean justPlaced, List<GovernorLots.Choice> limits,int resolving) {
        if (!level.getServer().isSameThread() || level.dimension()!=Level.OVERWORLD || founder.level()!=level
                || home.kind()!=SettlementRoster.Owner.PLAYER || !home.owner().equals(founder.getUUID())
                || !founder.isAlive() || !founder.mayBuild() || data.settlement(home.id())!=home
                || data.disputed(home)) return Result.BLOCKED;
        long tick=level.getGameTime();
        var office=data.governors.office(home);
        var stock=data.depot(home);
        var orders=new ArrayList<>(home.queue());
        if (proposal!=null) {
            if (orders.size()>=Construction.LIMIT || orders.stream().anyMatch(proposal::conflicts))
                return Result.BLOCKED;
            orders.add(proposal);
        }
        if (orders.isEmpty()) return Result.WAIT;
        int y=orders.getFirst().y(), height=3;
        var depot=stock!=null ? CivilianDelivery.position(stock) : supply!=null ? supply : new BlockPos(home.x(),y,home.z());
        if (depot.getY()!=y || Math.hypot((double)depot.getX()-home.x(),(double)depot.getZ()-home.z())>32)
            return Result.BLOCKED;
        var bounds=Box.point(home.x(),home.z());
        for (var order : orders) {
            if (!Governor.shell(order.plan()) || order.y()!=y
                    || Math.hypot((double)order.x()-home.x(),(double)order.z()-home.z())>32) return Result.BLOCKED;
            bounds=bounds.union(Box.plot(order).grow(1));
            height=Math.max(height,order.plan().height);
        }
        var roads=access(home,depot,orders);
        for (var choice : limits) {
            bounds=bounds.union(choice.lot());
            roads.add(choice.road());
            for (var o:orders) if (!choice.order().equals(o) && choice.lot().overlaps(Box.plot(o)))
                return Result.BLOCKED;
        }
        for (var road : roads) bounds=bounds.union(road);
        if (bounds.right-bounds.left>96 || bounds.south-bounds.north>96) return Result.WAIT;
        // Include a three-block margin for entity queries at the boundary.
        var coverage=bounds.grow(3);
        if (!complete(level,coverage,y,height)) return Result.WAIT;
        for (var order : orders) {
            var plot=Box.plot(order);
            if (roads.stream().anyMatch(plot::overlaps)) return Result.BLOCKED;
            for (var other : data.settlements()) {
                if (other.id().equals(home.id())) continue;
                var foreign=data.depot(other);
                if (foreign!=null) {
                    var store=Box.point(foreign.x(),foreign.z());
                    if (plot.grow(1).overlaps(store) || roads.stream().anyMatch(store::overlaps)) return Result.BLOCKED;
                }
                for (var reserved : other.queue()) {
                    var area=Box.plot(reserved);
                    if (area.overlaps(plot.grow(1)) || roads.stream().anyMatch(area::overlaps)
                            || limits.stream().anyMatch(c->c.lot().overlaps(area))) return Result.BLOCKED;
                }
            }
        }
        var area=new AABB(bounds.left,y-1,bounds.north,bounds.right+1,y+height+1,bounds.south+1);
        if (!level.getEntities((net.minecraft.world.entity.Entity)null,area.inflate(1),
                e -> e.isAlive() && (e instanceof Enemy || e.isOnFire())).isEmpty()) return Result.BLOCKED;
        Map<BlockPos,Block> paid=new HashMap<>();
        var head=orders.getFirst();
        int prefix=Construction.completed(home)+(justPlaced ? 1 : 0);
        for (int i=0;i<prefix;i++) {
            var cell=head.plan().cells.get(i);
            var pos=ConstructionCommands.position(head,cell);
            if (i==resolving || (level.isEmptyBlock(pos) && PaidCellResolution.left(level,home,i,stock))) continue;
            paid.put(pos,ConstructionCommands.block(cell));
        }
        // This survey can authorize only these fixed lots and connectors. Unrelated columns
        // inside the bounding rectangle are never offered as free land to a planner.
        for (int x=bounds.left;x<=bounds.right;x++) for (int z=bounds.north;z<=bounds.south;z++) {
            boolean plot=false, relevant=false;
            for (var order : orders) {
                var box=Box.plot(order);
                plot |= box.contains(x,z);
                relevant |= box.grow(1).contains(x,z);
            }
            for (var c : limits) {
                plot |= c.lot().contains(x,z);
                relevant |= c.lot().contains(x,z);
            }
            for (var road : roads) relevant |= road.contains(x,z);
            if (!relevant) continue;
            for (int dy=-2;dy<=height;dy++) {
                var pos=new BlockPos(x,y+dy,z);
                if (!level.mayInteract(founder,pos)) return Result.BLOCKED;
                var state=level.getBlockState(pos);
                if (!state.getFluidState().isEmpty() || state.hasBlockEntity() || state.isSignalSource()
                        || state.is(Blocks.REDSTONE_WIRE)) return Result.BLOCKED;
                if (dy==-2) {
                    if (!state.isAir() && !natural(state.getBlock())) return Result.BLOCKED;
                } else if (dy==-1) {
                    if (!natural(state.getBlock()) && (plot || !(state.is(Blocks.COBBLESTONE)
                            || state.is(Blocks.STONE_BRICKS) || state.is(Blocks.DIRT_PATH)))) return Result.BLOCKED;
                    if (!state.is(Blocks.DIRT_PATH) && !state.isFaceSturdy(level,pos,Direction.UP)) return Result.BLOCKED;
                } else if (paid.containsKey(pos) ? !state.is(paid.get(pos)) : !state.isAir()) return Result.BLOCKED;
            }
        }
        return tick==level.getGameTime() && data.settlement(home.id())==home && data.depot(home)==stock
                && data.governors.office(home)==office && complete(level,coverage,y,height) ? Result.CLEAR : Result.WAIT;
    }
}
