package dev.afterfall;

import java.util.*;
import mod.pbj.item.GunItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.gametest.*;

@GameTestHolder(Afterfall.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SupplyRunGameTest {
    private static Item jelly(String name){
        return BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("pointblank",name));
    }

    private static Villager guard(GameTestHelper h,int x){
        var guard=h.spawn(EntityType.VILLAGER,x,1,4);
        var stack=new ItemStack(jelly("mp5"));
        ((GunItem)stack.getItem()).inventoryTick(stack,h.getLevel(),guard,0,true);
        GunItem.setAmmo(stack,GunItem.getFireModeInstance(stack),15);
        guard.setItemInHand(InteractionHand.OFF_HAND,stack);
        return guard;
    }

    private static BlockPos layout(GameTestHelper h){
        for(int x=1;x<=7;x++){
            h.setBlock(x,0,4,Blocks.STONE);
            if(x>=4)h.setBlock(x,4,4,Blocks.STONE);
        }
        h.setBlock(1,1,4,Blocks.BARREL);
        return h.absolutePos(new BlockPos(1,1,4));
    }

    @GameTest(template="dispatch",batch="squad_support")
    public static void persistStockPolicyAndRejectReplacement(GameTestHelper h){
        var base=layout(h);
        var level=h.getLevel();
        var box=SquadLogistics.storage(level,base);
        box.setItem(0,new ItemStack(Items.BREAD,6));
        box.setItem(1,new ItemStack(Afterfall.BANDAGE.get(),2));
        box.setItem(2,new ItemStack(jelly("ammo9mm"),18));
        box.setItem(3,new ItemStack(jelly("ammocreative")));
        var data=SupplyRuns.get(level);
        var original=data.create(level,base);
        var first=UUID.randomUUID();
        var captain=UUID.randomUUID();
        original.crew.move(first,"alpha");
        original.crew.move(captain,"alpha");
        h.assertTrue(!data.enable(level,base,2,0,0),"approved pair");
        original.crew.move(UUID.randomUUID(),"alpha");
        original.crew.move(captain,"lead");
        h.assertTrue(!data.enable(level,base,0,0,0),"zero target");
        h.assertTrue(data.enable(level,base,6,2,18),"enable watch");
        var copy=SupplyRuns.load(data.save(new CompoundTag(),level.registryAccess()),level.registryAccess());
        var watch=copy.bases.get(base);
        h.assertTrue(watch.enabled && watch.crew.alpha.getFirst().equals(captain) && watch.crew.alpha.size()==3 && watch.goal.equals(SupplyRuns.stock(box)),"inventory or persistence");
        copy.update(level);
        h.assertTrue(watch.status.startsWith("Stock sufficient") && watch.trip==null,"sent while full");
        box.removeItem(2,1);
        h.assertTrue(SupplyRuns.stock(box).shortOf(watch.goal),"missing round ignored");
        h.setBlock(1,1,4,Blocks.AIR);
        h.setBlock(1,1,4,Blocks.BARREL);
        watch.next=0;
        copy.update(level);
        h.assertTrue(watch.status.contains("replaced"),"silently rebound storage");
        data.bases.remove(base);
        h.succeed();
    }

    @GameTest(template="dispatch",batch="squad_loot")
    public static void realShortageTriggersOnlyOneMission(GameTestHelper h){
        var base=layout(h);
        var level=h.getLevel();
        var box=SquadLogistics.storage(level,base);
        var pos=h.absolutePos(new BlockPos(7,1,4));
        h.setBlock(7,1,4,Blocks.BARREL);
        var site=(BarrelBlockEntity)level.getBlockEntity(pos);
        var crew=new ArrayList<Villager>();
        for(int i=0;i<2;i++)crew.add(guard(h,2+i));
        box.setItem(0,new ItemStack(Items.BREAD,2));
        var third=guard(h,3);
        crew.add(third);
        var spare=guard(h,2);
        h.assertTrue(SupplyRuns.stage(level,base,crew,List.of(),2,0,0),"enable shortage policy");
        var data=SupplyRuns.get(level);
        var w=data.bases.get(base);
        data.update(level);
        h.assertTrue(w.trip==null,"healthy stock sent guards");
        box.removeItem(0,1);
        third.setHealth(5);
        w.next=0;data.update(level);
        h.assertTrue(w.trip==null && w.status.contains("approved"),"two guards left alone");
        third.setHealth(20);
        w.next=0;data.update(level);
        h.assertTrue(w.trip==null,"normal storage treated as loot");
        site.setLootTable(ResourceKey.create(Registries.LOOT_TABLE,
                ResourceLocation.fromNamespaceAndPath("afterfall","chests/field_supplies")));
        w.next=0;data.update(level);
        var trip=w.trip;
        h.assertTrue(SquadSupport.cache(level,pos)!=null,"site not a cache");
        h.assertTrue(SupplyRuns.available(level,base,w).size()==3 || trip!=null,"not ready "+w.status);
        h.assertTrue(trip!=null && trip.roster.size()==3 && !BuildingSweep.busy(spare) && trip.claims.contains(pos)
                && site.getLootTable()!=null,"did not dispatch or rolled loot remotely");
        w.next=0;data.update(level);
        h.assertTrue(w.trip==trip && crew.stream().allMatch(v->BuildingSweep.serving(v,trip)),"overlapping orders");
        var carrier=crew.getFirst();
        var cargo=new ItemStack(Items.TORCH,2);
        carrier.getInventory().setItem(1,cargo.copy());
        trip.collected(carrier,cargo);
        var recall=new CommandBoard.Action(base,"recall","",0,0,0);
        CommandBoard.apply(level,w,box,recall);
        h.assertTrue(!w.enabled && w.trip==trip && trip.recalled
                && crew.stream().allMatch(v->BuildingSweep.phase(v).equals("Returning")),"recall left a member behind");
        h.assertTrue(trip.unload(carrier,box)==2 && trip.unload(carrier,box)==0,"recall lost or duplicated loot");
        crew.forEach(BuildingSweep::forget);
        trip.ended=true;
        w.next=0;data.update(level);
        w.retry.clear();
        box.setItem(0,new ItemStack(Items.BREAD,4));
        CommandBoard.apply(level,w,box,new CommandBoard.Action(base,"once","",0,0,0));
        h.assertTrue(w.trip!=null && w.trip!=trip && !w.enabled && w.trip.roster.size()==3,"one-off mission did not bypass minimum");
        crew.forEach(BuildingSweep::forget);
        data.bases.remove(base);
        h.succeed();
    }

    @GameTest(template="dispatch",batch="squad_loot")
    public static void boardEquipmentIsConserved(GameTestHelper h){
        var base=layout(h);
        var level=h.getLevel();
        var data=SupplyRuns.get(level);
        var w=data.create(level,base);
        var v=guard(h,3);
        var id=v.getUUID().toString();
        var box=SquadLogistics.storage(level,base);
        var panel=base.east();
        h.assertTrue(base.equals(CommandBoard.linked(level,panel)),"board did not link");
        h.setBlock(2,1,5,Blocks.BARREL);
        h.assertTrue(CommandBoard.linked(level,panel)==null,"ambiguous storage");
        box.setItem(0,new ItemStack(jelly("ammo9mm"),19));
        box.setItem(1,new ItemStack(Afterfall.BANDAGE.get(),2));
        var issue=new CommandBoard.Action(base,"rounds",id,0,0,0);
        CommandBoard.apply(level,w,box,issue);
        h.assertTrue(box.getItem(0).getCount()==3 && v.getInventory().countItem(jelly("ammo9mm"))==16,"ammo issue");
        CommandBoard.apply(level,w,box,new CommandBoard.Action(base,"storeRounds",id,0,0,0));
        h.assertTrue(box.getItem(0).getCount()==19 && v.getInventory().isEmpty(),"return ammo");
        CommandBoard.apply(level,w,box,new CommandBoard.Action(base,"bandage",id,0,0,0));
        h.assertTrue(box.getItem(1).getCount()==1 && v.getInventory().countItem(Afterfall.BANDAGE.get())==1,"issue bandage");
        var gun=new ItemStack(jelly("m4a1"));
        ((GunItem)gun.getItem()).inventoryTick(gun,level,v,0,true);
        GunItem.setAmmo(gun,GunItem.getFireModeInstance(gun),9);
        box.setItem(2,gun);
        var swap=new CommandBoard.Action(base,"weapon",id,2,Item.getId(gun.getItem()),0);
        CommandBoard.apply(level,w,box,swap);
        CommandBoard.apply(level,w,box,swap);
        h.assertTrue(ArmedSurvivors.weapon(v).is(jelly("m4a1")) && CommandBoard.loaded(ArmedSurvivors.weapon(v))==9
                && box.getItem(2).is(jelly("mp5")) && CommandBoard.loaded(box.getItem(2))==15,"stale click or lost weapon data");
        CommandBoard.apply(level,w,box,issue);
        h.assertTrue(box.getItem(0).getCount()==19,"gave incompatible ammo");
        var view=CommandBoard.snapshot(level,base,w,box);
        h.assertTrue(view.getList("armory",10).size()==1 && view.getInt("meds")==1 && view.getInt("ammo")==19,"view out of sync");
        var full=new net.minecraft.world.SimpleContainer(new ItemStack(Items.BREAD,63));
        var source=new net.minecraft.world.SimpleContainer(new ItemStack(Items.BREAD,5));
        h.assertTrue(CommandBoard.transfer(source,full,5,item->true)==1 && source.getItem(0).getCount()==4
                && CommandBoard.transfer(source,full,5,item->true)==0,"overfilled inventory");
        data.bases.remove(base);
        h.succeed();
    }

    @GameTest(template="dispatch",batch="squad_support")
    public static void preserveTeamsAndReserve(GameTestHelper h){
        var list=new RunRoster();
        var ids=new ArrayList<UUID>();
        for(int i=0;i<12;i++){
            ids.add(UUID.randomUUID());
            list.move(ids.get(i),i<7?"alpha":"bravo");
        }
        h.assertTrue(list.valid() && !list.move(UUID.randomUUID(),"bravo"),"invalid squad cap");
        list.move(ids.get(9),"lead");
        list.move(ids.get(10),"reserve");
        list.move(ids.get(11),"alpha");
        h.assertTrue(list.bravo.getFirst().equals(ids.get(9)) && list.alpha.size()==8 && list.valid()
                && !list.contains(ids.get(10)),"leader or reserve changed");
        list.move(ids.get(9),"reserve");
        h.assertTrue(!list.valid(),"sent a two-person Bravo");
        h.succeed();
    }

    @GameTest(template="dispatch",batch="squad_support")
    public static void capAndAtomicMinimum(GameTestHelper h){
        layout(h);
        var entry=h.absolutePos(new BlockPos(4,1,4));
        var level=h.getLevel();
        var plan=RoomSearch.map(level,entry);
        var guards=new ArrayList<Villager>();
        for(int i=0;i<13;i++)guards.add(guard(h,2));
        var pair=List.of(guards.get(0),guards.get(1),guards.get(1));
        h.assertTrue(BuildingSweep.dispatch(level,pair,entry,plan,new SquadLogistics(),6)==0
                && !BuildingSweep.busy(guards.get(0)),"issued partial order to a pair");
        h.assertTrue(BuildingSweep.dispatch(level,guards,entry,plan,new SquadLogistics(),12)==12
                && !BuildingSweep.busy(guards.get(12)),"wrong roster size");
        guards.forEach(BuildingSweep::forget);
        h.succeed();
    }

    @GameTest(template="dispatch",batch="squad_support")
    public static void clickCommandsRequireApproval(GameTestHelper h) throws Exception {
        var level=h.getLevel();
        var base=layout(h);
        String prefix="afterfall squad roster "+base.getX()+" "+base.getY()+" "+base.getZ();
        var source=level.getServer().createCommandSourceStack().withLevel(level).withSuppressedOutput();
        var dispatcher=level.getServer().getCommands().getDispatcher();
        h.assertTrue(dispatcher.execute(prefix,source)==1,"open roster");
        var data=SupplyRuns.get(level);
        var watch=data.bases.get(base);
        var team=List.of(guard(h,2),guard(h,3),guard(h,4));
        for(var v:team)h.assertTrue(dispatcher.execute(prefix+" alpha "+v.getUUID(),source)==1,"assign guard");
        var lead=team.getLast().getUUID();
        h.assertTrue(!watch.enabled && dispatcher.execute(prefix+" lead "+lead,source)==1
                && watch.crew.alpha.getFirst().equals(lead),"premature approval or wrong leader");
        h.assertTrue(dispatcher.execute(prefix+" approve",source)==1 && watch.enabled,"approve");
        h.assertTrue(dispatcher.execute(prefix+" reserve "+lead,source)==1 && !watch.enabled
                && dispatcher.execute(prefix+" approve",source)==0,"invalid draft enabled");
        data.bases.remove(base);
        h.succeed();
    }
}
