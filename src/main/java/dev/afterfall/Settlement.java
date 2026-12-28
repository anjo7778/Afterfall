package dev.afterfall;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.*;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.AABB;
import static dev.afterfall.SurvivorLife.*;

final class Settlement {
    private Settlement(){}
    static final String CLAIM="afterfall:sleeper";
    static String order(ServerLevel level,Villager v,BlockPos pos,SupplyRuns.Watch w,String action){
        var tag=data(v);
        if(action.equals("role")){
            tag.putInt("role",(role(v).ordinal()+1)%Role.values().length);
            return "Field role / "+role(v);
        }
        if(action.equals("duty")){
            tag.putInt("duty",(duty(v).ordinal()+1)%Duty.values().length);
            tag.remove("until");
        }
        if(action.equals("shift"))tag.putBoolean("night",!tag.getBoolean("night"));
        if(action.equals("bed")){
            if(tag.contains("bed")){
                var old=BlockPos.of(tag.getLong("bed"));
                if(level.hasChunkAt(old) && level.getBlockEntity(old) instanceof net.minecraft.world.level.block.entity.BedBlockEntity bed
                        && owns(bed.getPersistentData(),v)){
                    bed.getPersistentData().remove(CLAIM);bed.setChanged();
                }
                tag.remove("bed");return "Bed released";
            }
            var at=BlockPos.betweenClosedStream(pos.offset(-6,-2,-6),pos.offset(6,2,6))
                    .filter(level::hasChunkAt).filter(p->level.getBlockState(p).getBlock() instanceof BedBlock
                        && level.getBlockState(p).getValue(BedBlock.PART)==BedPart.HEAD
                        && !level.getBlockState(p).getValue(BedBlock.OCCUPIED)
                        && level.getBlockEntity(p) instanceof net.minecraft.world.level.block.entity.BedBlockEntity b
                        && !b.getPersistentData().hasUUID(CLAIM))
                    .map(BlockPos::immutable).min(Comparator.comparingDouble(p->p.distSqr(v.blockPosition())));
            if(at.isEmpty())return "No unused bed within six blocks of storage";
            var bed=level.getBlockEntity(at.get());
            bed.getPersistentData().putUUID(CLAIM,person(v));bed.setChanged();
            tag.putLong("bed",at.get().asLong());
        }
        tag.putLong("home",pos.asLong());tag.putUUID("baseId",w.id);
        tag.putString("dimension",level.dimension().location().toString());
        return action.equals("bed")?"Assigned bed":duty(v)+" / "+(tag.getBoolean("night")?"Night":"Day")+" shift";
    }
    static boolean owns(CompoundTag t,Villager v){return t.hasUUID(CLAIM)&&person(v).equals(t.getUUID(CLAIM));}
    static boolean assigned(CompoundTag t,ServerLevel level,SupplyRuns.Watch w){
        return w!=null && t.hasUUID("baseId") && t.getUUID("baseId").equals(w.id)
                && t.getString("dimension").equals(level.dimension().location().toString());
    }
    private static boolean approach(Villager v,BlockPos p,double distance){
        if(p.closerToCenterThan(v.position(),distance))return true;
        v.getNavigation().moveTo(p.getX()+.5,p.getY(),p.getZ()+.5,.68);
        return false;
    }
    private static int slot(Container box,Item item){
        for(int i=0;i<box.getContainerSize();i++)if(box.getItem(i).is(item))return i;
        return -1;
    }
    static boolean cook(Container box){
        int raw=slot(box,Items.POTATO),coal=slot(box,Items.COAL);
        if(raw<0 || coal<0)return false;
        for(int i=0;i<box.getContainerSize();i++){
            var item=box.getItem(i);
            if(!item.isEmpty() && (!ItemStack.isSameItemSameComponents(item,new ItemStack(Items.BAKED_POTATO))
                    || item.getCount()>=item.getMaxStackSize()))continue;
            box.removeItem(raw,1);box.removeItem(coal,1);
            box.setItem(i,new ItemStack(Items.BAKED_POTATO,item.getCount()+1));
            box.setChanged();return true;
        }
        return false;
    }
    static boolean mend(Container box,Villager v){
        int thread=slot(box,Items.STRING);
        if(thread<0)return false;
        for(var slot:RoxyWardrobe.Slot.values()){
            var stack=slot.get(v);
            if(Garment.wear(stack)==0)continue;
            var fixed=stack.copy();Garment.addWear(fixed,-20);
            box.removeItem(thread,1);slot.put(v,fixed);box.setChanged();return true;
        }
        return false;
    }
    static RandomizableContainerBlockEntity locker(ServerLevel level,BlockPos base,Villager v){
        if(!v.hasCustomName())return null;
        for(var p:BlockPos.betweenClosed(base.offset(-4,-1,-4),base.offset(4,1,4))){
            if(!level.hasChunkAt(p)||!level.getBlockState(p).is(Blocks.BARREL)||p.equals(base))continue;
            var box=SquadLogistics.storage(level,p);
            if(box!=null && box.hasCustomName() && box.getCustomName().getString().equals(SquadSupport.name(v))
                    && !SupplyRuns.get(level).bases.containsKey(p))return box;
        }
        return null;
    }
    static int distribute(Container box,Villager v){
        var pack=v.getInventory();
        if(pack.countItem(Afterfall.BANDAGE.get())<1 &&
                CommandBoard.transfer(box,pack,1,s->s.is(Afterfall.BANDAGE.get()))>0)return 1;
        if(ArmedSurvivors.weapon(v).getItem() instanceof mod.pbj.item.GunItem gun &&
                ArmedSurvivors.available(v,gun)<12)
            return CommandBoard.transfer(box,pack,16,s->ArmedSurvivors.compatible(s,gun));
        return 0;
    }
    static void update(ServerLevel level,Villager v,long now,CompoundTag t){
        if(!t.contains("home"))return;
        var pos=BlockPos.of(t.getLong("home"));
        var w=SupplyRuns.get(level).bases.get(pos);
        if(!assigned(t,level,w) || !pos.closerToCenterThan(v.position(),24))return;
        var box=SquadLogistics.storage(level,pos);
        if(!w.matches(box))return;
        boolean shift=level.isNight()==t.getBoolean("night");
        if(v.isSleeping()){
            if(shift || w.enabled && w.crew.contains(v.getUUID()) && SupplyRuns.stock(box).shortOf(w.goal))v.stopSleeping();
            return;
        }
        if(!shift && t.contains("bed") && !(w.enabled && w.crew.contains(v.getUUID()) && SupplyRuns.stock(box).shortOf(w.goal))){
            var bed=BlockPos.of(t.getLong("bed"));
            if(level.hasChunkAt(bed) && level.getBlockEntity(bed) instanceof net.minecraft.world.level.block.entity.BedBlockEntity b
                    && owns(b.getPersistentData(),v) && !b.getBlockState().getValue(BedBlock.OCCUPIED)){
                if(approach(v,bed,1.95))v.startSleeping(bed);
                return;
            }
        }
        if(t.getLong("until")>now){v.getNavigation().stop();return;}
        if(level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING) && t.getInt("fatigue")>35 && t.getLong("ate")<=now && pos.closerToCenterThan(v.position(),3)){
            int food=slot(box,Items.BREAD);
            if(food<0)food=slot(box,Items.BAKED_POTATO);
            if(food>=0){
                box.removeItem(food,1);box.setChanged();
                t.putLong("ate",now+2400);t.putInt("fatigue",15);task(v,EAT,40);return;
            }
        }
        if(!shift || duty(v)==Duty.Free){
            if(v.tickCount%200==1 && v.onGround()){
                boolean wall=false;
                for(var d:Direction.Plane.HORIZONTAL)
                    if(level.getBlockState(v.blockPosition().relative(d)).isSolid())wall=true;
                task(v,wall?LEAN:REST,100);
            }
            return;
        }
        if(duty(v)==Duty.Patrol || duty(v)==Duty.Guard){
            int i=(int)((now/(duty(v)==Duty.Guard?1200:160)+v.getId())&3);
            var p=pos.relative(Direction.from2DDataValue(i),duty(v)==Duty.Guard?4:8);
            if(BuildingRoute.floor(level,p))approach(v,p,1.3);
            return;
        }
        if(!level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING))return;
        if(duty(v)!=Duty.Laundry && !approach(v,pos,2.7) || v.tickCount%100!=1)return;
        boolean worked=false;
        var near=level.getEntitiesOfClass(Villager.class,new AABB(pos).inflate(4),a->!a.isBaby()
                && !BuildingSweep.busy(a) && SquadTactics.friendly(v,a)
                && (a==v || w.crew.contains(a.getUUID()) || assigned(data(a),level,w)));
        switch(duty(v)){
            case Cook -> {
                if(BlockPos.betweenClosedStream(pos.offset(-2,-1,-2),pos.offset(2,1,2))
                        .anyMatch(p->level.getBlockState(p).is(Blocks.SMOKER)))worked=cook(box);
            }
            case Tailor -> {for(var a:near)if(mend(box,a)){worked=true;break;}}
            case Laundry -> {
                for(var p:BlockPos.betweenClosed(pos.offset(-3,-1,-3),pos.offset(3,1,3))){
                    if(!level.getBlockState(p).is(Blocks.WATER_CAULDRON) || !level.getBlockState(p.below()).is(Blocks.CYAN_WOOL))continue;
                    if(!approach(v,p,1.9))return;
                    for(var a:near)if(CivilianClothes.washNearby(a)){worked=true;break;}
                    break;
                }
            }
            case Supply -> {
                for(var a:near){
                    var locker=locker(level,pos,a);
                    if(locker!=null && distribute(locker,a)>0 || distribute(box,a)>0){worked=true;break;}
                }
            }
            default -> {}
        }
        if(worked){task(v,WORK,42);v.swing(net.minecraft.world.InteractionHand.MAIN_HAND);}
    }
}
