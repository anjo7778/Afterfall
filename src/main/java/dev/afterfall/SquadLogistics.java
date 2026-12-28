package dev.afterfall;

import java.lang.ref.WeakReference;
import java.util.*;
import mod.pbj.item.GunItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.properties.ChestType;
import static dev.afterfall.SquadSupport.*;

/** One manifest per order, shared through splits and reunions. Credits only
 * limit what can be unloaded. The items always live in real inventories. */
final class SquadLogistics {
    private record ManifestLine(ItemStack credit,int personal){}
    private final Map<Integer,List<ManifestLine>> cargo=new HashMap<>();
    private final Map<Integer,Integer> pickups=new HashMap<>();
    private final Map<Integer,Integer> progress=new HashMap<>();
    private final Set<Integer> arrived=new HashSet<>();
    private WeakReference<RandomizableContainerBlockEntity> base;
    private BlockPos dock,entry;
    private final Map<Integer,BlockPos> stations=new HashMap<>();
    private final Map<Integer,Integer> wait=new HashMap<>();
    int delivered;
    boolean recalled;
    final List<UUID> roster=new ArrayList<>();
    List<BlockPos> claims=List.of();
    boolean ended,success;
    int alphaSize;

    private final Map<Integer,Integer> patients=new HashMap<>();
    private final Set<UUID> leftBehind=new HashSet<>();
    private final Map<Integer,Long> rescueUntil=new HashMap<>();
    private long lastCall;
    private boolean emergency;
    void radio(String text){
        if(base==null || base.get()==null || !(base.get().getLevel() instanceof ServerLevel level))return;
        if(text.contains("collected") || text.contains("picked up")){
            if(level.getGameTime()-lastCall<100)return;
            lastCall=level.getGameTime();
        }else if(text.contains("deposited") || text.contains("shared"))return;
        SurvivorLife.announce(level,base.get().getBlockPos(),text);
    }

    boolean review(ServerLevel level){
        if(ended || !hauling())return false;
        var able=new ArrayList<Villager>();
        var hurt=new ArrayList<Villager>();
        int supplied=0,afraid=0;
        for(var id:roster){
            if(!(level.getEntity(id) instanceof Villager v) || !BuildingSweep.serving(v,this) || !v.isAlive())continue;
            if(SurvivorLife.down(v)){hurt.add(v);continue;}
            able.add(v);
            if(SupplyRuns.ready(v))supplied++;
            if(SurvivorLife.panics(v))afraid++;
        }
        if(!emergency && hurt.isEmpty() && !LifeRules.retreat(roster.size(),able.size(),supplied,afraid))return false;
        boolean starting=!emergency;
        emergency=true;
        if(able.isEmpty()){
            for(var v:hurt)BuildingSweep.forget(v);
            ended=true;
            radio("Squad down. Rescue needed.");return true;
        }
        if(starting){
            BuildingSweep.recall(level,this);
            radio(hurt.isEmpty()?"Falling back. Check ammo, strength and morale.":"Survivor down. Evacuating.");
        }
        // A rescuer can be bitten, wounded or lost on the way home.
        // Preserve a healthy pair. Reassign the others without extending the deadline.
        patients.entrySet().removeIf(pair->{
            if(able.stream().anyMatch(a->a.getId()==pair.getKey())
                    && hurt.stream().anyMatch(v->v.getId()==pair.getValue()))return false;
            if(level.getEntity(pair.getValue()) instanceof Villager patient && patient.getVehicle()!=null
                    && patient.getVehicle().getId()==pair.getKey())patient.stopRiding();
            return true;
        });
        for(var patient:hurt){
            if(arrived.contains(patient.getId()) || patients.containsValue(patient.getId()))continue;
            rescueUntil.putIfAbsent(patient.getId(),level.getGameTime()+320);
            var helper=able.stream().filter(a->!a.isVehicle() && !patients.containsKey(a.getId()))
                    .min(Comparator.comparingDouble(a->a.distanceToSqr(patient)
                            -(SurvivorLife.role(a)==SurvivorLife.Role.Medic?24:0)-SurvivorLife.loyalty(a)*.12
                            -SurvivorLife.data(a).getCompound("bonds").getInt(SurvivorLife.person(patient).toString()))).orElse(null);
            if(helper==null)abandon(patient);
            else patients.put(helper.getId(),patient.getId());
        }
        return starting;
    }
    private void abandon(Villager patient){
        if(!leftBehind.add(patient.getUUID()))return;
        var tag=SurvivorLife.data(patient);
        tag.putString("memory","Left behind during evacuation");
        tag.putInt("trust",Math.max(-60,tag.getInt("trust")-20));
        radio(name(patient)+" left behind at "+patient.blockPosition().toShortString());
        BuildingSweep.forget(patient);
    }

    BlockPos rescue(ServerLevel level,Villager helper,BlockPos pos){
        Integer id=patients.get(helper.getId());
        if(id==null)return null;
        if(!(level.getEntity(id) instanceof Villager patient) || !patient.isAlive()){
            patients.remove(helper.getId());return null;
        }
        if(patient.getVehicle()==helper){
            if(pos.closerToCenterThan(helper.position(),3.2) && Math.abs(helper.getY()-pos.getY())<1){
                patient.stopRiding();
                patients.remove(helper.getId());
                delivered+=unload(patient,base.get());
                arrived.add(id);
                if(!treat(helper,patient))SurvivorLife.saved(patient,helper);
                radio(name(helper)+" brought "+name(patient)+" home");
            }
            return null;
        }
        if(!SurvivorLife.down(patient)){patients.remove(helper.getId());return null;}
        if(level.getGameTime()>rescueUntil.getOrDefault(id,0L)){
            patients.remove(helper.getId());abandon(patient);return null;
        }
        if(helper.distanceToSqr(patient)<=3.24 && helper.hasLineOfSight(patient)
                && patient.startRiding(helper,true)){
            radio(name(helper)+" carrying "+name(patient));return null;
        }
        return patient.blockPosition();
    }

    boolean active(ServerLevel level){
        for(var id:roster)
            if(level.getEntity(id) instanceof Villager v && BuildingSweep.serving(v,this))return true;
        return false;
    }

    int pickups(Villager v){return pickups.getOrDefault(v.getId(),0);}

    private static int count(Villager v,ItemStack item){
        var bag=v.getInventory();
        int total=0;
        for(int i=0;i<bag.getContainerSize();i++){
            var stack=bag.getItem(i);
            if(ItemStack.isSameItemSameComponents(item,stack))total+=stack.getCount();
        }
        return total;
    }

    private void credit(Villager v,ItemStack stack){
        var bag=cargo.computeIfAbsent(v.getId(),key->new ArrayList<>());
        for(var line:bag)if(ItemStack.isSameItemSameComponents(line.credit,stack)){
            line.credit.setCount(Math.max(0,Math.min(line.credit.getCount()+stack.getCount(),count(v,stack)-line.personal)));
            return;
        }
        bag.add(new ManifestLine(stack.copy(),Math.max(0,count(v,stack)-stack.getCount())));
    }

    void collected(Villager v,ItemStack stack){
        credit(v,stack);
        pickups.merge(v.getId(),stack.getCount(),Integer::sum);
    }

    int spent(Villager v,ItemStack stack){
        var bag=cargo.get(v.getId());
        if(bag!=null)for(var line:bag)if(ItemStack.isSameItemSameComponents(line.credit,stack)){
            int n=Math.min(stack.getCount(),line.credit.getCount());
            line.credit.shrink(n);
            if(line.credit.isEmpty())bag.remove(line);
            return n;
        }
        return 0;
    }

    record Offer(int slot,int amount){}

    static Offer offer(Villager from,Villager to){
        if(from==to || !from.isAlive() || !to.isAlive() || from.level()!=to.level()
                || !SquadTactics.friendly(from,to) || ArmedSurvivors.pose(from).loading()
                || ArmedSurvivors.pose(to).loading() || from.distanceToSqr(to)>12 || !from.hasLineOfSight(to))return null;
        var pack=from.getInventory();
        var gun=ArmedSurvivors.weapon(to);
        var own=ArmedSurvivors.weapon(from);
        if(!(gun.getItem() instanceof GunItem target) || !(own.getItem() instanceof GunItem donor))return null;
        var mode=GunItem.getFireModeInstance(gun);
        var held=GunItem.getFireModeInstance(own);
        if(mode!=null && held!=null){
            int capacity=target.getMaxAmmoCapacity(gun,mode);
            int spare=ArmedSurvivors.available(to,target);
            if(spare<=capacity/4 && GunItem.getAmmo(gun,mode)<capacity){
                for(int i=0;i<pack.getContainerSize();i++){
                    var rounds=pack.getItem(i);
                    if(!ArmedSurvivors.compatible(rounds,target) || !to.getInventory().canAddItem(rounds))continue;
                    int n=Math.min(rounds.getCount(),capacity-spare);
                    if(ArmedSurvivors.compatible(rounds,donor))
                        n=Math.min(n,ArmedSurvivors.available(from,donor)-donor.getMaxAmmoCapacity(own,held));
                    if(n>0)return new Offer(i,n);
                }
            }
        }
        var med=Afterfall.BANDAGE.get();
        if(to.getInventory().countItem(med)==0 && pack.countItem(med)>1)
            for(int i=0;i<pack.getContainerSize();i++)
                if(pack.getItem(i).is(med) && to.getInventory().canAddItem(pack.getItem(i)))return new Offer(i,1);
        return null;
    }

    boolean give(BuildingSweep.Group team,Villager from,Villager to){
        var offer=offer(from,to);
        if(offer==null || from.distanceToSqr(to)>5)return false;
        var stack=from.getInventory().getItem(offer.slot);
        int n=store(to,stack.copyWithCount(offer.amount));
        if(n==0)return false;
        var moved=from.getInventory().removeItem(offer.slot,n);
        int found=spent(from,moved);
        if(found>0)credit(to,moved.copyWithCount(found));
        from.level().playSound(null,to.blockPosition(),SoundEvents.ITEM_PICKUP,SoundSource.NEUTRAL,.6f,.86f);
        report(team,name(from)+" shared "+n+" "+BuiltInRegistries.ITEM.getKey(moved.getItem())+" with "+name(to));
        return true;
    }

    static RandomizableContainerBlockEntity storage(ServerLevel level,BlockPos pos){
        if(!level.hasChunkAt(pos) || !(level.getBlockEntity(pos) instanceof RandomizableContainerBlockEntity box)
                || box.getLootTable()!=null || box.saveWithoutMetadata(level.registryAccess()).contains("Lock"))return null;
        if(box instanceof BarrelBlockEntity)return box;
        return box instanceof ChestBlockEntity && box.getBlockState().getValue(ChestBlock.TYPE)==ChestType.SINGLE
                && !ChestBlock.isChestBlockedAt(level,pos)?box:null;
    }

    boolean bind(ServerLevel level,BlockPos entry,BlockPos pos){
        var box=storage(level,pos);
        if(box==null)return false;
        for(var d:Direction.Plane.HORIZONTAL){
            var p=pos.relative(d);
            if(BuildingRoute.find(level,entry,p).isEmpty())continue;
            this.entry=entry.immutable();
            dock=p;
            base=new WeakReference<>(box);
            return true;
        }
        return false;
    }
    boolean hauling(){return base!=null;}

    // Fill compatible partial stacks before empty slots. A full container
    // never causes leftovers to be deleted, dropped or sent to another chest.
    int unload(Villager v,RandomizableContainerBlockEntity box){
        var pack=v.getInventory();
        int total=0;
        for(int i=0;i<pack.getContainerSize();i++){
            var stack=pack.getItem(i);
            if(stack.isEmpty())continue;
            for(var line:cargo.getOrDefault(v.getId(),List.of())){
                if(!ItemStack.isSameItemSameComponents(stack,line.credit))continue;
                // Villager food use can happen outside the squad AI.
                line.credit.setCount(Math.min(line.credit.getCount(),Math.max(0,count(v,stack)-line.personal)));
                for(int pass=0;pass<2;pass++)for(int j=0;j<box.getContainerSize() && !line.credit.isEmpty() && !stack.isEmpty();j++){
                    var existing=box.getItem(j);
                    if(existing.isEmpty()!=(pass==1) || !box.canPlaceItem(j,stack)
                            || pass==0 && !ItemStack.isSameItemSameComponents(existing,stack))continue;
                    int room=Math.min(box.getMaxStackSize(),stack.getMaxStackSize())-existing.getCount();
                    int n=Math.min(room,Math.min(line.credit.getCount(),stack.getCount()));
                    if(n<=0)continue;
                    var moved=pack.removeItem(i,n);
                    box.setItem(j,moved.copyWithCount(existing.getCount()+moved.getCount()));
                    total+=moved.getCount();
                    line.credit.shrink(moved.getCount());
                }
                break;
            }
        }
        if(total>0)box.setChanged();
        return total;
    }

    void interrupt(Villager v){
        progress.remove(v.getId());
        ArmedSurvivors.work(v,0);
    }

    // Fan out around the bin. Stopping in a single file can trap the
    // last carriers behind teammates who have already unloaded.
    private BlockPos approach(ServerLevel level,BlockPos pos,int rank){
        int[][] ring={{0,1},{1,1},{-1,1},{1,0},{-1,0},{0,-1},{2,1},{-2,1},{1,2},{-1,2},{1,-1},{-1,-1}};
        for(int i=0;i<ring.length;i++){
            var offset=ring[(rank+i)%ring.length];
            var cell=pos.offset(offset[0],0,offset[1]);
            if(BuildingRoute.floor(level,cell) && !BuildingRoute.find(level,dock,cell).isEmpty())return cell;
        }
        return dock;
    }

    BlockPos returning(ServerLevel level,BuildingSweep.Group team,Villager v,boolean combat){
        var box=base.get();
        if(box==null || box.isRemoved() || storage(level,box.getBlockPos())!=box){
            report(team,"Base storage unavailable. Remaining loot stays with its carriers.");
            team.finish(false);
            return null;
        }
        int id=v.getId();
        var pos=box.getBlockPos();
        var rescuePoint=rescue(level,v,pos);
        if(rescuePoint!=null)return rescuePoint;
        var station=team.ids.size()>4 && pos.closerToCenterThan(v.position(),9)
                ?stations.computeIfAbsent(id,k->approach(level,pos,team.ids.indexOf(id))):dock;
        boolean close=pos.closerToCenterThan(v.position(),team.ids.size()>4?3.2:2.8) && Math.abs(v.getY()-pos.getY())<1
                && visible(level,v,pos);
        if(!close || combat || ArmedSurvivors.pose(v).loading()){
            interrupt(v);
            arrived.remove(id);
            if(close)return null;
            // The search and base legs each fit the route budget, even
            // when a direct path from the back of the building would not.
            if(v.blockPosition().distManhattan(dock)>80)return entry;
            return station;
        }
        if(team.ids.size()>4 && !station.closerToCenterThan(v.position(),1.12)
                && wait.merge(id,1,Integer::sum)<36)return station;
        if(!arrived.contains(id)){
            face(v,pos.getCenter());
            ArmedSurvivors.work(v,LOOT);
            if(progress.merge(id,1,Integer::sum)<18)return null;
            int n=unload(v,box);
            delivered+=n;
            arrived.add(id);
            interrupt(v);
            level.playSound(null,pos,SoundEvents.ITEM_PICKUP,SoundSource.BLOCKS,.6f,.92f);
            report(team,name(v)+" deposited "+n+" items at base"
                    +(cargo.getOrDefault(id,List.of()).stream().anyMatch(s->!s.credit.isEmpty())?" (unloaded only what fit)":""));
        }
        for(int i=0;i<team.ids.size();i++)
            if(team.member(level,i)!=null && !arrived.contains(team.ids.get(i)))return null;
        report(team,arrived.size()+" survivors returned to base. "+delivered+" items delivered.");
        for(int i=0;i<team.ids.size();i++){
            var a=team.member(level,i);
            if(a==null)continue;
            for(int j=0;j<team.ids.size();j++){
                var other=team.member(level,j);
                if(other!=null)SurvivorLife.remember(a,other,5);
            }
        }
        success=leftBehind.isEmpty();
        team.finish(success);
        return null;
    }
}
