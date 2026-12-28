package dev.afterfall;

import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class BuildingGameTest {
    private static BlockPos at(GameTestHelper h,int x,int y,int z){
        return h.absolutePos(new BlockPos(x,y,z));
    }
    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch")
    public static void routeClimbsAndReturns(GameTestHelper h){
        var level=h.getLevel();
        for(int z=1;z<4;z++)h.setBlock(4,0,z,Blocks.STONE);
        for(int z=4;z<6;z++){
            level.setBlock(at(h,4,z-3,z),Blocks.STONE_BRICK_STAIRS.defaultBlockState()
                    .setValue(StairBlock.FACING,Direction.SOUTH),2);
        }
        h.setBlock(4,2,6,Blocks.STONE);
        h.setBlock(4,2,7,Blocks.STONE);
        var from=at(h,4,1,1);
        var to=at(h,4,3,7);
        h.assertTrue(!BuildingRoute.find(level,from,to).isEmpty(),"no ascending route");
        h.assertTrue(!BuildingRoute.find(level,to,from).isEmpty(),"no descending route");
        h.setBlock(4,3,4,Blocks.STONE);
        h.assertTrue(BuildingRoute.find(level,from,to).isEmpty(),"route ignored blocked headroom");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch")
    public static void guardOnlyOpensWoodenDoors(GameTestHelper h){
        var level=h.getLevel();
        h.setBlock(4,0,4,Blocks.STONE);
        var door=at(h,4,1,4);
        var v=h.spawn(net.minecraft.world.entity.EntityType.VILLAGER,4,1,3);
        for(var block:new DoorBlock[]{(DoorBlock)Blocks.OAK_DOOR,(DoorBlock)Blocks.IRON_DOOR}){
            level.setBlock(door,block.defaultBlockState(),2);
            level.setBlock(door.above(),block.defaultBlockState().setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER),2);
            boolean wood=block==Blocks.OAK_DOOR;
            h.assertTrue(BuildingRoute.floor(level,door)==wood,"incorrect door reachability");
            BuildingRoute.open(level,v,door);
            h.assertTrue(block.isOpen(level.getBlockState(door))==wood,"incorrect door interaction");
        }
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch")
    public static void squadNarrowsAndSpreads(GameTestHelper h){
        var level=h.getLevel();
        var path=new ArrayList<BlockPos>();
        for(int z=1;z<=7;z++){
            path.add(at(h,4,1,z));
            for(int x=1;x<=7;x++)h.setBlock(x,0,z,Blocks.STONE);
        }
        var left=BuildingSweep.slot(level,path,5,1);
        var right=BuildingSweep.slot(level,path,5,2);
        h.assertTrue(left.getX()!=right.getX() && left.getZ()==right.getZ(),"missing flanks");
        h.setBlock(3,1,4,Blocks.STONE);
        h.assertTrue(BuildingSweep.slot(level,path,5,1).equals(path.get(3))
                && BuildingSweep.slot(level,path,5,2).equals(path.get(1)),"blocked wing should queue in file");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch")
    public static void shoveRespectsObstaclesAndRecovery(GameTestHelper h){
        var v=h.spawn(net.minecraft.world.entity.EntityType.VILLAGER,3,1,4);
        var z=h.spawn(net.minecraft.world.entity.EntityType.ZOMBIE,5,1,4);
        var action=new ArmedSurvivors.Action();
        h.setBlock(4,2,4,Blocks.STONE);
        h.setBlock(4,1,4,Blocks.STONE);
        h.assertTrue(!ArmedSurvivors.shove(h.getLevel(),v,z,action),"shove through wall");
        h.setBlock(4,2,4,Blocks.AIR);
        h.setBlock(4,1,4,Blocks.AIR);
        h.assertTrue(ArmedSurvivors.shove(h.getLevel(),v,z,action) && z.getDeltaMovement().x>0,"no knockback");
        h.assertTrue(!ArmedSurvivors.shove(h.getLevel(),v,z,action),"shove ignored recovery");
        h.succeed();
    }

    private static void suite(GameTestHelper h){
        for(int z=1;z<=7;z++)for(int x=1;x<=7;x++){
            h.setBlock(x,0,z,Blocks.STONE);
            h.setBlock(x,4,z,Blocks.STONE);
            if(x==1 || x==7 || z==1 || z==7 || x==4)
                for(int y=1;y<4;y++)h.setBlock(x,y,z,Blocks.STONE);
        }
        var door=Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING,Direction.EAST);
        h.getLevel().setBlock(at(h,4,1,4),door,2);
        h.getLevel().setBlock(at(h,4,2,4),door.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER),2);
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch")
    public static void searchRequiresRoomEntryAndRechecksInfected(GameTestHelper h){
        suite(h);
        var v=h.spawn(net.minecraft.world.entity.EntityType.VILLAGER,2,1,4);
        var level=h.getLevel();
        var a=at(h,2,1,4);
        var b=at(h,6,1,4);
        var search=RoomSearch.map(level,a);
        h.assertTrue(search!=null && search.rooms()==2,"expected two areas");
        BuildingRoute.open(level,v,at(h,4,1,4));
        search.inspect(level,v,a);
        var route=search.next(level,a);
        h.assertTrue(search.visited()==1 && search.remaining()==10 && route.contains(at(h,4,1,4)),"must enter even with open door");
        v.setPos(net.minecraft.world.phys.Vec3.atBottomCenterOf(b));
        search.inspect(level,v,b);
        h.assertTrue(search.visited()==2 && search.remaining()==0 && !search.occupied(level,v),"empty suite");
        h.spawn(net.minecraft.world.entity.EntityType.ZOMBIE,2,1,4);
        h.assertTrue(search.occupied(level,v) && search.remaining()==10,"must revisit occupied area");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch")
    public static void searchDoesNotClaimBlockedRoom(GameTestHelper h){
        suite(h);
        var level=h.getLevel();
        var a=at(h,2,1,4);
        var v=h.spawn(net.minecraft.world.entity.EntityType.VILLAGER,2,1,4);
        var plan=RoomSearch.map(level,a);
        h.setBlock(4,1,4,Blocks.STONE);
        h.setBlock(4,2,4,Blocks.STONE);
        plan.inspect(level,v,a);
        h.assertTrue(plan.remaining()>0 && plan.next(level,a).isEmpty(),"sealed doorway");
        h.assertTrue(RoomSearch.map(level,a).rooms()==1,"isolated room included");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch")
    public static void searchRevisitsBlindCorner(GameTestHelper h){
        suite(h);
        h.setBlock(2,1,4,Blocks.STONE);
        h.setBlock(2,2,4,Blocks.STONE);
        var a=at(h,2,1,2);
        var v=h.spawn(net.minecraft.world.entity.EntityType.VILLAGER,2,1,2);
        var plan=RoomSearch.map(h.getLevel(),a);
        plan.inspect(h.getLevel(),v,a);
        h.assertTrue(plan.remaining()>10,"view through column");
        h.assertTrue(plan.next(h.getLevel(),a).getLast().getX()<a.getX()+2,"skipped blind corner");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch")
    public static void recoverFromRailingWithoutPlanningDrops(GameTestHelper h){
        var level=h.getLevel();
        h.setBlock(4,1,4,Blocks.IRON_BARS);
        for(int x=5;x<=7;x++)h.setBlock(x,0,4,Blocks.STONE);
        var rail=at(h,4,2,4);
        var to=at(h,7,1,4);
        h.assertTrue(!BuildingRoute.find(level,rail,to).isEmpty(),"stranded on railing");
        h.assertTrue(BuildingRoute.next(level,rail,Direction.EAST)==null,"drop in the regular graph");
        h.setBlock(5,3,4,Blocks.STONE);
        h.assertTrue(BuildingRoute.find(level,rail,to).isEmpty(),"blocked landing headroom");
        h.assertTrue(BuildingRoute.find(level,rail.above(),to).isEmpty(),"unsafe two-block drop");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch")
    public static void teamsReserveDifferentRooms(GameTestHelper h){
        suite(h);
        var level=h.getLevel();
        var start=at(h,4,1,4);
        var plan=RoomSearch.map(level,start);
        var first=plan.next(level,start,0,true);
        int reserved=plan.zone(first.getLast());
        var second=plan.next(level,start,reserved,false);
        h.assertTrue(reserved>0 && plan.zone(second.getLast())!=reserved,"both teams claimed one room");
        var v=h.spawn(net.minecraft.world.entity.EntityType.VILLAGER,2,1,4);
        v.setPos(net.minecraft.world.phys.Vec3.atBottomCenterOf(second.getLast()));
        plan.inspect(level,v,second.getLast());
        h.assertTrue(plan.next(level,start,reserved,false).isEmpty() && plan.remaining()>0,"must rally rather than steal reserved room");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch")
    public static void splitAndRecallAfterLoss(GameTestHelper h){
        suite(h);
        var group=new ArrayList<net.minecraft.world.entity.npc.Villager>();
        var gun=net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("pointblank","mp5"));
        for(int i=0;i<6;i++){
            var v=h.spawn(net.minecraft.world.entity.EntityType.VILLAGER,4,1,4);
            v.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND,new net.minecraft.world.item.ItemStack(gun));
            group.add(v);
        }
        int n=BuildingSweep.search(h.getLevel(),group,at(h,4,1,4));
        h.assertTrue(n==6,"six eligible survivors required");
        for(int i=0;i<8;i++)BuildingSweep.drive(group.getFirst(),null,false);
        for(int i=0;i<6;i++)h.assertTrue(BuildingSweep.team(group.get(i))==(i<3?2:3),"wrong team assignment");
        group.getLast().discard();
        BuildingSweep.drive(group.getFirst(),null,false);
        h.assertTrue(BuildingSweep.team(group.get(0))==4 && BuildingSweep.team(group.get(3))==4,"both teams must regroup");
        group.forEach(BuildingSweep::forget);
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch",batch="squad_support")
    public static void distressNeedsVisiblePressure(GameTestHelper h){
        suite(h);
        var v=h.spawn(net.minecraft.world.entity.EntityType.VILLAGER,2,1,4);
        for(int i=0;i<4;i++)h.spawn(net.minecraft.world.entity.EntityType.ZOMBIE,6,1,4);
        h.assertTrue(SquadSupport.pressure(h.getLevel(),v)==0,"saw through closed door");
        h.assertTrue(!SquadSupport.overwhelmed(v,2) && SquadSupport.overwhelmed(v,4),"healthy threshold");
        v.setHealth(8);
        h.assertTrue(SquadSupport.overwhelmed(v,2) && !SquadSupport.overwhelmed(v,0),"injured threshold");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch",batch="squad_support")
    public static void treatmentRequiresSupplyAndReach(GameTestHelper h){
        suite(h);
        var v=h.spawn(net.minecraft.world.entity.EntityType.VILLAGER,3,1,4);
        var hurt=h.spawn(net.minecraft.world.entity.EntityType.VILLAGER,5,1,4);
        var bandage=Afterfall.BANDAGE.get();
        var pack=v.getInventory();
        hurt.setHealth(14);
        pack.setItem(1,new net.minecraft.world.item.ItemStack(bandage));
        h.assertTrue(!SquadSupport.treat(v,hurt) && pack.countItem(bandage)==1,"bandaged through door");
        hurt.setPos(v.position().add(0,0,1));
        h.assertTrue(SquadSupport.treat(v,hurt) && hurt.getHealth()==18 && pack.countItem(bandage)==0,"aid transfer");
        h.assertTrue(!SquadSupport.treat(v,hurt) && hurt.getHealth()==18,"free healing");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch",batch="squad_support")
    public static void contactInterruptsBandaging(GameTestHelper h){
        suite(h);
        var med=h.spawn(net.minecraft.world.entity.EntityType.VILLAGER,2,1,3);
        var hurt=h.spawn(net.minecraft.world.entity.EntityType.VILLAGER,2,1,4);
        var group=java.util.List.of(med,hurt);
        var gun=net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("pointblank","mp5"));
        for(var v:group)v.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND,new net.minecraft.world.item.ItemStack(gun));
        var bandage=Afterfall.BANDAGE.get();
        med.getInventory().setItem(1,new net.minecraft.world.item.ItemStack(bandage));
        hurt.setHealth(12);
        BuildingSweep.search(h.getLevel(),group,at(h,2,1,6));
        BuildingSweep.drive(med,null,false);
        h.assertTrue(ArmedSurvivors.work(med)==SquadSupport.AID,"aid did not begin");
        var enemy=h.spawn(net.minecraft.world.entity.EntityType.ZOMBIE,2,1,5);
        BuildingSweep.drive(med,enemy,false);
        h.assertTrue(ArmedSurvivors.work(med)==0 && med.getInventory().countItem(bandage)==1
                && hurt.getHealth()==12,"interrupted aid consumed supplies");
        group.forEach(BuildingSweep::forget);
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch",batch="squad_support")
    public static void scavengingConservesPartialStacks(GameTestHelper h){
        var v=h.spawn(net.minecraft.world.entity.EntityType.VILLAGER,3,1,4);
        var pack=v.getInventory();
        var torch=net.minecraft.world.item.Items.TORCH;
        for(int i=0;i<pack.getContainerSize();i++)pack.setItem(i,new net.minecraft.world.item.ItemStack(torch,i==0?62:64));
        var loot=new net.minecraft.world.item.ItemStack(torch,8);
        int moved=SquadSupport.store(v,loot);
        loot.shrink(moved);
        h.assertTrue(moved==2 && loot.getCount()==6 && SquadSupport.store(v,loot)==0,"overflow lost or duplicated");
        var drop=new net.minecraft.world.entity.item.ItemEntity(h.getLevel(),v.getX(),v.getY(),v.getZ(),loot);
        drop.setNoPickUpDelay();
        h.assertTrue(SquadSupport.loose(drop),"unowned item unavailable");
        drop.setThrower(v);
        h.assertTrue(!SquadSupport.loose(drop),"claimed thrower item");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch",batch="squad_support")
    public static void scavengingRespectsStorage(GameTestHelper h){
        h.setBlock(3,1,3,Blocks.CHEST);
        var pos=at(h,3,1,3);
        var world=h.getLevel();
        h.assertTrue(SquadSupport.cache(world,pos)==null,"ordinary storage");
        var box=(net.minecraft.world.level.block.entity.ChestBlockEntity)world.getBlockEntity(pos);
        box.setLootTable(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.LOOT_TABLE,
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("afterfall","chests/field_supplies")));
        h.assertTrue(SquadSupport.cache(world,pos)==box,"unopened field supplies");
        box.unpackLootTable(null);
        h.assertTrue(SquadSupport.cache(world,pos)==null && box.countItem(Afterfall.BANDAGE.get())==1,"reopened loot");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch",batch="squad_support")
    public static void dryWeaponDoesNotBlockQuietSearch(GameTestHelper h){
        suite(h);
        h.setBlock(4,1,4,Blocks.STONE);
        h.setBlock(4,2,4,Blocks.STONE);
        var lead=h.spawn(net.minecraft.world.entity.EntityType.VILLAGER,2,1,4);
        var gun=net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("pointblank","mp5"));
        lead.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND,new net.minecraft.world.item.ItemStack(gun));
        int n=BuildingSweep.search(h.getLevel(),java.util.List.of(lead),at(h,2,1,4));
        h.assertTrue(n==1,"guard unavailable");
        // The weapon service reports busy while waiting for ammunition,
        // even though there is no magazine action in progress.
        for(int i=0;i<8;i++)BuildingSweep.drive(lead,null,true);
        h.assertTrue(BuildingSweep.team(lead)==0,"empty weapon blocked room check");
        BuildingSweep.forget(lead);
        h.succeed();
    }
}
