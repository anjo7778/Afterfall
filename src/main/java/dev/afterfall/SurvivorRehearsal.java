package dev.afterfall;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.*;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingConversionEvent;
import static dev.afterfall.RoxyWardrobe.Slot.COAT;
import static dev.afterfall.SurvivorLife.*;

/** Disposable integrated-server exercise, excluded from the release jar. */
public final class SurvivorRehearsal {
    private Villager iris;
    private ZombieVillager infected;
    private ItemStack coat,gun;
    private int identity;
    private static final BlockPos BASE=new BlockPos(0,-60,-10);
    private static void check(boolean result,String label){
        System.out.println("[life] "+(result?"PASS ":"FAIL ")+label);
    }
    private static void face(net.minecraft.world.entity.Mob actor){
        actor.setNoAi(true);actor.moveTo(7.5,-60,-6.5,180,0);
        actor.setYHeadRot(180);actor.setYBodyRot(180);
    }
    private boolean retained(net.minecraft.world.entity.Mob actor){
        return actor!=null && seed(actor)==identity && SurvivorLook.of(actor)==SurvivorLook.IRIS
                && !coat.isEmpty() && ItemStack.matches(coat,COAT.get(actor))
                && !gun.isEmpty() && ItemStack.matches(gun,actor.getOffhandItem());
    }
    public void step(ServerLevel level,List<Villager> cast,int frame){
        if(!Boolean.getBoolean("afterfall.life"))return;
        if(frame==84){
            // Shade the subject so sunlight cannot damage worn garments.
            level.setBlockAndUpdate(new BlockPos(7,-54,-7),Blocks.STONE.defaultBlockState());
            iris=EntityType.VILLAGER.create(level);
            iris.setCustomName(Component.literal("Iris"));
            face(iris);
            level.addFreshEntity(iris);
            RoxyWardrobe.civilian(iris);
            gun=cast.get(3).getOffhandItem().copy();
            iris.setItemInHand(InteractionHand.OFF_HAND,gun.copy());
            iris.getInventory().setItem(0,new ItemStack(Items.TORCH,3));
            identity=seed(iris);
            var draft=SupplyRuns.get(level).create(level,BASE);
            draft.crew.move(iris.getUUID(),"alpha");
            remember(cast.getFirst(),iris,10);
            bite(iris,6000,true);
        }else if(frame==113){
            check((flags(iris)&SICK)==0 && data(iris).getInt("infection")<6000,"concealed bite");
            data(iris).putInt("infection",3000);
            coat=COAT.get(iris).copy();
            Garment.stain(coat);Garment.addWear(coat,24);
            COAT.put(iris,coat.copy());
        }else if(frame==140){
            check((flags(iris)&SICK)==2,"fever");
            data(iris).putInt("infection",10);
        }else if(frame==166){
            infected=level.getEntitiesOfClass(ZombieVillager.class,new AABB(new BlockPos(7,-60,-7)).inflate(5),
                    z->z.hasCustomName() && "Iris".equals(z.getName().getString())).stream().findFirst().orElse(null);
            if(infected!=null){face(infected);infected.clearFire();}
            check(retained(infected) && data(infected).contains("pack"),"turn and equipment");
        }else if(frame==184){
            if(infected!=null){
                // Compare against the state at cure time. Garments and weapons
                // are live item stacks and can change while the actor is infected.
                coat=COAT.get(infected).copy();
                gun=infected.getOffhandItem().copy();
                var human=infected.convertTo(EntityType.VILLAGER,true);
                if(human!=null){
                    NeoForge.EVENT_BUS.post(new LivingConversionEvent.Post(infected,human));
                    iris=human;face(iris);
                }
            }
            System.out.println("[life] restored appearance="+retained(iris)+" torches="+iris.getInventory().countItem(Items.TORCH)
                    +" packed="+data(iris).contains("pack")+" sick="+data(iris).contains("infection"));
            check(iris.isAlive() && retained(iris) && iris.getInventory().countItem(Items.TORCH)==3
                    && !data(iris).contains("pack") && !data(iris).contains("infection"),"cure and single inventory");
        }else if(frame==203){
            var runs=SupplyRuns.get(level);
            var draft=runs.bases.get(BASE);
            check(draft!=null && draft.crew.contains(iris.getUUID()) && !draft.enabled
                    && data(cast.getFirst()).getCompound("bonds").getInt(person(iris).toString())==10,
                    "roster and friendship after cure");
            if(draft!=null && iris.isAlive())housekeeping(level,draft);
            runs.bases.remove(BASE);
            iris.discard();
            level.setBlockAndUpdate(new BlockPos(7,-54,-7),Blocks.AIR.defaultBlockState());
            if(infected!=null && infected.isAlive())infected.discard();
            for(int i=0;i<cast.size();i++){
                var v=cast.get(i);
                data(v).putInt("role",switch(i%3){case 1->Role.Scout.ordinal();case 2->Role.Medic.ordinal();
                        default->i==3?Role.Carrier.ordinal():Role.Rifleman.ordinal();});
                v.setNoAi(false);
                v.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(.0001);
            }
            var supplies=new SimpleContainer(4);
            supplies.setItem(0,new ItemStack(Items.POTATO));
            supplies.setItem(1,new ItemStack(Items.COAL));
            supplies.setItem(2,new ItemStack(Items.STRING));
            check(Settlement.cook(supplies) && supplies.countItem(Items.BAKED_POTATO)==1
                    && !Settlement.cook(supplies) && supplies.countItem(Items.COAL)==0
                    && supplies.countItem(Items.POTATO)==0,"cooking");
            var patient=cast.getFirst();
            var frayed=COAT.get(patient).copy();Garment.addWear(frayed,20);COAT.put(patient,frayed);
            check(Settlement.mend(supplies,patient) && supplies.countItem(Items.STRING)==0
                    && Garment.wear(COAT.get(patient))==0,"tailoring");
            drill(level,cast.subList(0,3));
        }else if(frame==260){
            endDrill(cast.subList(0,3));
        }else if(frame==318){
            SupplyRuns.get(level).bases.remove(BASE);
            for(var v:cast)v.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(.5);
        }
    }
    private void housekeeping(ServerLevel level,SupplyRuns.Watch draft){
        var laundry=BASE.south(2).east();
        var floor=level.getBlockState(laundry.below());
        var air=level.getBlockState(laundry);
        level.setBlockAndUpdate(laundry.below(),Blocks.CYAN_WOOL.defaultBlockState());
        level.setBlockAndUpdate(laundry,Blocks.WATER_CAULDRON.defaultBlockState().setValue(LayeredCauldronBlock.LEVEL,3));
        iris.moveTo(.5,-60,-7.5,180,0);
        var dirty=COAT.get(iris).copy();
        Garment.setDirt(dirty,75);COAT.put(iris,dirty);
        int wear=Garment.wear(dirty);
        check(CivilianClothes.washNearby(iris) && !Garment.bloody(COAT.get(iris))
                && Garment.dirt(COAT.get(iris))==0 && Garment.wear(COAT.get(iris))==wear
                && level.getBlockState(laundry).getValue(LayeredCauldronBlock.LEVEL)==2,
                "laundry uses water and preserves damage");
        level.setBlockAndUpdate(laundry,air);
        level.setBlockAndUpdate(laundry.below(),floor);
        var spot=BASE.west(2).south();
        var previous=level.getBlockState(spot);
        level.setBlockAndUpdate(spot,Blocks.BARREL.defaultBlockState());
        var locker=SquadLogistics.storage(level,spot);
        if(locker!=null){
            var tag=locker.saveWithoutMetadata(level.registryAccess());
            tag.putString("CustomName","{\"text\":\"Iris\"}");
            locker.loadWithComponents(tag,level.registryAccess());
            locker.setItem(0,new ItemStack(Afterfall.BANDAGE.get(),2));
        }
        check(locker!=null && Settlement.locker(level,BASE,iris)==locker
                && Settlement.distribute(locker,iris)==1 && locker.getItem(0).getCount()==1
                && iris.getInventory().countItem(Afterfall.BANDAGE.get())==1,"named supply locker");
        if(locker!=null)locker.clearContent();
        level.setBlockAndUpdate(spot,previous);
        Settlement.order(level,iris,BASE,draft,"duty");
        Settlement.order(level,iris,BASE,draft,"shift");
        check(duty(iris)==Duty.Guard && data(iris).getBoolean("night")
                && Settlement.assigned(data(iris),level,draft),"guard shift assigned");
    }
    private List<net.minecraft.world.phys.Vec3> spots;
    private void drill(ServerLevel level,List<Villager> crew){
        var trip=new SquadLogistics();
        var entry=new BlockPos(0,-60,-4);
        trip.alphaSize=3;
        var patient=crew.getFirst();
        spots=crew.stream().map(v->v.position()).toList();
        boolean started=trip.bind(level,entry,BASE) && BuildingSweep.dispatch(level,crew,entry,null,trip,3)==3;
        patient.setHealth(4);data(patient).putBoolean("down",true);
        if(started && trip.review(level))for(var v:crew)trip.rescue(level,v,BASE);
        check(patient.isPassenger(),"rescue pickup");
        if(patient.getVehicle() instanceof Villager helper)
            helper.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(.36);
    }
    private void endDrill(List<Villager> crew){
        var patient=crew.getFirst();
        System.out.println("[life] home="+crew.get(2).blockPosition().toShortString()+" mounted="+patient.isPassenger());
        check(!patient.isPassenger() && data(patient).getString("memory").startsWith("Helped by "),"rescue delivery");
        patient.stopRiding();patient.setHealth(20);data(patient).remove("down");
        for(int i=0;i<crew.size();i++){
            var v=crew.get(i);var p=spots.get(i);
            BuildingSweep.forget(v);v.getNavigation().stop();
            v.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(.0001);
            v.moveTo(p.x,p.y,p.z,180,0);
        }
    }
}
