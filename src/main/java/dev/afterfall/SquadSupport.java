package dev.afterfall;

import java.util.*;
import mod.pbj.item.GunItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Short, interruptible tasks for one search party. Keep IDs, never live
 * entity references, across ticks. Transfers happen on the server at completion. */
final class SquadSupport {
    static final int AID=1, LOOT=2, PASS=3;
    private int receiver=-1;
    private int worker=-1,patient=-1,drop=-1,progress;
    private BlockPos chest,approach;
    private java.lang.ref.WeakReference<ChestBlockEntity> openLid;
    private long checked=-1,nextScan,expiry,careCooldown;
    private final Set<BlockPos> searched=new HashSet<>();

    static void report(BuildingSweep.Group team,String msg){
        if(team.supplies!=null)team.supplies.radio(msg);
        if(team.source!=null)team.source.sendSuccess(()->Component.literal(msg),false);
        if(Boolean.getBoolean("afterfall.rangeDebug"))System.out.println("[support] "+msg);
    }

    static String name(Villager v){
        return v.hasCustomName()?v.getName().getString():"Guard "+v.getId();
    }

    static int pressure(ServerLevel level,Villager v){
        return level.getEntitiesOfClass(Zombie.class,v.getBoundingBox().inflate(9,4,9),
                z->z.isAlive() && !v.isAlliedTo(z) && v.distanceToSqr(z)<=81 && v.hasLineOfSight(z)).size();
    }

    static boolean overwhelmed(Villager v,int threats){
        return threats>=4 || threats>=2 && (v.getHealth()<=v.getMaxHealth()*.55f || ArmedSurvivors.pose(v).loading());
    }

    private static int supply(Villager v){
        var inventory=v.getInventory();
        for(int i=0;i<inventory.getContainerSize();i++)
            if(inventory.getItem(i).is(Afterfall.BANDAGE.get()))return i;
        return -1;
    }

    static boolean treat(Villager medic,Villager hurt){
        int slot=supply(medic);
        if(slot<0 || medic==hurt || !medic.isAlive() || !hurt.isAlive() || !SquadTactics.friendly(medic,hurt)
                || medic.distanceToSqr(hurt)>5 || !medic.hasLineOfSight(hurt)
                || hurt.getHealth()>=hurt.getMaxHealth())return false;
        float before=hurt.getHealth();
        hurt.heal(SurvivorLife.role(medic)==SurvivorLife.Role.Medic?6:4);
        if(hurt.getHealth()<=before)return false;
        SurvivorLife.saved(hurt,medic);
        BuildingSweep.spent(medic,medic.getInventory().removeItem(slot,1));
        var level=(ServerLevel)hurt.level();
        level.sendParticles(ParticleTypes.HEART,hurt.getX(),hurt.getY()+1.85,hurt.getZ(),4,.24,.16,.24,.01);
        level.playSound(null,hurt.blockPosition(),SoundEvents.WOOL_PLACE,SoundSource.NEUTRAL,.8f,1.3f);
        return true;
    }

    static boolean useful(Villager v,ItemStack stack){
        if(stack.isEmpty() || !v.getInventory().canAddItem(stack))return false;
        return stack.is(Afterfall.BANDAGE.get()) || stack.has(DataComponents.FOOD)
                || stack.is(Items.TORCH) || stack.is(Items.IRON_INGOT)
                || ArmedSurvivors.weapon(v).getItem() instanceof GunItem gun && ArmedSurvivors.compatible(stack,gun);
    }

    static boolean loose(ItemEntity e){
        if(!e.isAlive() || e.hasPickUpDelay())return false;
        var tag=e.saveWithoutId(new CompoundTag());
        return !tag.contains("Owner") && !tag.contains("Thrower");
    }

    static RandomizableContainerBlockEntity cache(ServerLevel level,BlockPos p){
        if(!level.hasChunkAt(p) || !(level.getBlockEntity(p) instanceof RandomizableContainerBlockEntity box)
                || !(box instanceof ChestBlockEntity || box instanceof BarrelBlockEntity)
                || box.getLootTable()==null || box.hasCustomName()
                || box.saveWithoutMetadata(level.registryAccess()).contains("Lock"))return null;
        return box;
    }

    static boolean visible(ServerLevel level,Villager v,BlockPos pos){
        var hit=level.clip(new ClipContext(v.getEyePosition(),pos.getCenter(),ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,v));
        return hit.getType()==HitResult.Type.MISS || hit.getBlockPos().equals(pos);
    }

    static int store(Villager v,ItemStack stack){
        if(!useful(v,stack))return 0;
        return insert(v,stack);
    }

    // A scout can carry ammunition for another squad weapon. The roster
    // includes both teams, but a handoff still requires physical contact.
    static boolean wanted(ServerLevel level,BuildingSweep.Group team,Villager v,ItemStack stack){
        if(useful(v,stack))return true;
        return !stack.isEmpty() && v.getInventory().canAddItem(stack) && team.needsCaliber(level,stack);
    }

    private static int insert(Villager v,ItemStack stack){
        int count=stack.getCount();
        var remainder=v.getInventory().addItem(stack.copy());
        return count-remainder.getCount();
    }

    private static void pickupFx(ServerLevel level,Villager v,BlockPos pos,net.minecraft.world.item.Item item){
        var start=pos.getCenter().add(0,.53,0);
        var direction=v.getEyePosition().subtract(start).scale(.09);
        level.sendParticles(new net.minecraft.core.particles.ItemParticleOption(ParticleTypes.ITEM,new ItemStack(item)),
                start.x,start.y,start.z,0,direction.x,.16,direction.z,1);
    }

    private void take(ServerLevel level,Villager v,BuildingSweep.Group team){
        if(chest!=null){
            var box=cache(level,chest);
            if(box==null || !visible(level,v,chest) || !chest.closerToCenterThan(v.position(),2.05))return;
            searched.add(chest);
            box.unpackLootTable(null);
            for(int i=0;i<box.getContainerSize();i++){
                var stack=box.getItem(i);
                var item=stack.getItem();
                int count=wanted(level,team,v,stack)?insert(v,stack):0;
                if(count==0)continue;
                team.supplies.collected(v,box.removeItem(i,count));
                pickupFx(level,v,chest,item);
                report(team,name(v)+" collected "+count+" "+BuiltInRegistries.ITEM.getKey(item)
                        +" (carrying "+v.getInventory().countItem(item)+")");
            }
            box.setChanged();
            level.playSound(null,chest,SoundEvents.CHEST_CLOSE,SoundSource.BLOCKS,.6f,1);
        }else if(level.getEntity(drop) instanceof ItemEntity e && loose(e) && v.distanceToSqr(e)<5 && v.hasLineOfSight(e)){
            var stack=e.getItem();
            var item=stack.getItem();
            int count=wanted(level,team,v,stack)?insert(v,stack):0;
            if(count==0)return;
            team.supplies.collected(v,stack.copyWithCount(count));
            if(count==stack.getCount())e.discard();
            else e.setItem(stack.copyWithCount(stack.getCount()-count));
            level.playSound(null,v.blockPosition(),SoundEvents.ITEM_PICKUP,SoundSource.NEUTRAL,.65f,1.2f);
            report(team,name(v)+" picked up "+count+" "+BuiltInRegistries.ITEM.getKey(item)
                    +" (carrying "+v.getInventory().countItem(item)+")");
        }
    }

    private void choose(ServerLevel level,BuildingSweep.Group team,List<Villager> members,long now){
        nextScan=now+10;
        expiry=now+100;
        if(now>=careCooldown){
            members.sort(Comparator.comparingInt(a->SurvivorLife.role(a)==SurvivorLife.Role.Medic?0:1));
            Villager mostHurt=null;
            for(var hurt:members){
                if(hurt.getMaxHealth()-hurt.getHealth()<2 || hurt.hurtTime>0)continue;
                for(var helper:members){
                    if(helper==hurt || helper.distanceToSqr(hurt)>81 || supply(helper)<0
                            || ArmedSurvivors.pose(helper).loading() || !helper.hasLineOfSight(hurt))continue;
                    if(mostHurt==null || hurt.getHealth()<mostHurt.getHealth()){
                        mostHurt=hurt;worker=helper.getId();patient=hurt.getId();
                    }
                }
            }
            if(worker>=0)return;
        }
        for(var from:members)for(var to:members){
            if(SquadLogistics.offer(from,to)==null)continue;
            worker=from.getId();receiver=to.getId();return;
        }
        members.sort(Comparator.comparingInt(a->team.supplies.pickups(a)-(SurvivorLife.role(a)==SurvivorLife.Role.Carrier?8:0)));
        for(var v:members){
            if(!hasRoom(v))continue;
            if(ArmedSurvivors.pose(v).loading())continue;
            // On the spawn tick the ground flag can lag behind the actual floor.
            if(!v.onGround() && (v.getY()-v.getBlockY()>.02 || !BuildingRoute.floor(level,v.blockPosition())))continue;
            for(var e:level.getEntitiesOfClass(ItemEntity.class,v.getBoundingBox().inflate(4,1,4))){
                if(!wanted(level,team,v,e.getItem()) || !loose(e) || !v.hasLineOfSight(e)
                        || !BuildingRoute.floor(level,e.blockPosition()))continue;
                drop=e.getId();worker=v.getId();return;
            }
            for(var cell:BlockPos.betweenClosed(v.blockPosition().offset(-4,0,-4),v.blockPosition().offset(4,1,4))){
                if(searched.contains(cell) || !cell.closerToCenterThan(v.position(),4.5)
                        || cache(level,cell)==null || !visible(level,v,cell))continue;
                var steps=BlockPos.betweenClosedStream(cell.offset(-1,-1,-1),cell.offset(1,0,1))
                        .map(BlockPos::immutable).filter(team.search::contains)
                        .filter(p->BuildingRoute.floor(level,p) && !BuildingRoute.narrow(level,p))
                        .min(Comparator.comparingDouble(p->p.distSqr(v.blockPosition())));
                if(steps.isEmpty())continue;
                approach=steps.get();chest=cell.immutable();worker=v.getId();return;
            }
        }
    }

    private static boolean hasRoom(Villager v){
        var bag=v.getInventory();
        for(int i=0;i<bag.getContainerSize();i++){
            var stack=bag.getItem(i);
            if(stack.isEmpty() || stack.getCount()<stack.getMaxStackSize())return true;
        }
        return false;
    }

    void reset(){
        var lid=openLid==null?null:openLid.get();
        openLid=null;
        if(lid!=null && !lid.isRemoved() && lid.getLevel() instanceof ServerLevel level && level.hasChunkAt(lid.getBlockPos())
                && ChestBlockEntity.getOpenCount(level,lid.getBlockPos())==0)
            level.blockEvent(lid.getBlockPos(),lid.getBlockState().getBlock(),1,0);
        receiver=worker=patient=drop=-1;
        progress=0;
        chest=approach=null;
    }

    boolean active(){return worker>=0;}
    boolean working(Villager v){return worker==v.getId();}


    void update(ServerLevel level,BuildingSweep.Group team,long now){
        if(checked==now)return;
        checked=now;
        if(now-team.contact<15){reset();return;}
        if(!active() && now<nextScan)return;
        var members=new ArrayList<Villager>();
        for(int i=0;i<team.ids.size();i++){
            var guard=team.member(level,i);
            if(guard==null)continue;
            if(pressure(level,guard)>0){reset();nextScan=now+8;return;}
            members.add(guard);
        }
        if(!active())choose(level,team,members,now);
        if(!active())return;
        if(now>expiry && chest!=null)searched.add(chest);
        if(now>expiry || !(level.getEntity(worker) instanceof Villager v) || !members.contains(v)
                || ArmedSurvivors.pose(v).loading() || v.hurtTime>0){
            reset();nextScan=now+30;return;
        }
        boolean close;
        Vec3 focus;
        if(receiver>=0){
            if(!(level.getEntity(receiver) instanceof Villager to) || !members.contains(to)
                    || to.hurtTime>0 || SquadLogistics.offer(v,to)==null){reset();return;}
            focus=to.getBoundingBox().getCenter();
            approach=to.blockPosition();
            close=v.distanceToSqr(to)<=5;
            if(close)face(to,v.getBoundingBox().getCenter());
        }else if(patient>=0){
            if(!(level.getEntity(patient) instanceof Villager hurt) || !members.contains(hurt)
                    || hurt.hurtTime>0 || hurt.getHealth()>=hurt.getMaxHealth() || supply(v)<0){reset();return;}
            focus=hurt.getBoundingBox().getCenter();
            approach=hurt.blockPosition();
            close=v.distanceToSqr(hurt)<=5 && v.hasLineOfSight(hurt);
        }else if(chest!=null){
            if(cache(level,chest)==null){reset();return;}
            focus=chest.getCenter();
            close=chest.closerToCenterThan(v.position(),2.05) && visible(level,v,chest);
        }else{
            if(!(level.getEntity(drop) instanceof ItemEntity e) || !loose(e) || !wanted(level,team,v,e.getItem())){reset();return;}
            focus=e.position();approach=e.blockPosition();
            close=v.distanceToSqr(e)<5 && v.hasLineOfSight(e);
        }
        if(!close){progress=0;return;}
        face(v,focus);
        if(++progress==1 && chest!=null){
            if(cache(level,chest) instanceof ChestBlockEntity lid){
                openLid=new java.lang.ref.WeakReference<>(lid);
                level.blockEvent(chest,lid.getBlockState().getBlock(),1,1);
            }
            level.playSound(null,chest,SoundEvents.CHEST_OPEN,SoundSource.BLOCKS,.6f,1);
        }
        if(progress<(receiver>=0?18:patient>=0?40:chest!=null?18:9))return;
        if(receiver>=0)team.supplies.give(team,v,(Villager)level.getEntity(receiver));
        else if(patient>=0){
            var hurt=(Villager)level.getEntity(patient);
            float before=hurt.getHealth();
            if(treat(v,hurt)){
                report(team,name(v)+" bandaged "+name(hurt)+" "+before+" -> "+hurt.getHealth()+" HP");
                careCooldown=now+80;
            }
        }else take(level,v,team);
        reset();nextScan=now+6;
    }

    static void face(Villager v,Vec3 focus){
        v.getLookControl().setLookAt(focus.x,focus.y,focus.z,30,30);
        var delta=focus.subtract(v.getEyePosition());
        float yaw=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
        float heading=net.minecraft.util.Mth.approachDegrees(v.getYRot(),yaw,26);
        v.setYRot(heading);v.setYBodyRot(heading);v.setYHeadRot(heading);
    }

    BlockPos destination(Villager v){return working(v) && progress==0?approach:null;}
    int action(Villager v){
        if(receiver>=0 && progress>0 && (working(v) || v.getId()==receiver))return PASS;
        return working(v) && progress>0?(patient>=0?AID:LOOT):0;
    }
}
