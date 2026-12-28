package dev.afterfall;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.monster.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.entity.living.*;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.common.NeoForge;

public final class SurvivorLife {
    private SurvivorLife(){}
    public enum Role { Rifleman, Medic, Scout, Carrier }
    public enum Duty { Free, Guard, Patrol, Cook, Tailor, Laundry, Supply }
    public static final int SICK=3, DOWN=4, PANIC=8, MOURN=16, TIRED=32, REST=64, EAT=128,
            LEAN=256, INSPECT=512, CARRY=1024, PACK=2048, AMMO=4096, WORK=8192, HOLSTER=16384;
    static final String KEY="afterfall:life";
    static CompoundTag data(Entity e){
        var tag=e.getPersistentData();
        if(!tag.contains(KEY))tag.put(KEY,new CompoundTag());
        return tag.getCompound(KEY);
    }
    public static int seed(Entity e){
        return e.hasData(RoxyWardrobe.SEED)?e.getData(RoxyWardrobe.SEED):e.getUUID().hashCode();
    }
    public static int flags(Entity e){return e.hasData(RoxyWardrobe.FLAGS)?e.getData(RoxyWardrobe.FLAGS):0;}
    public static boolean has(Entity e,int mask){return (flags(e)&mask)!=0;}
    static Role role(Villager v){
        return Role.values()[Math.floorMod(data(v).getInt("role"),Role.values().length)];
    }
    static Duty duty(Villager v){
        return Duty.values()[Math.floorMod(data(v).getInt("duty"),Duty.values().length)];
    }
    static int loyalty(Villager v){
        return Math.clamp(LifeRules.loyalty(seed(v))+data(v).getInt("trust"),0,100);
    }
    static int delay(Villager v){
        var tag=data(v);
        return LifeRules.delay(LifeRules.courage(seed(v)),tag.getInt("stress"),tag.getInt("xp"));
    }
    static void stress(Villager v,int change){
        var tag=data(v);
        tag.putInt("stress",Math.clamp(tag.getInt("stress")+change,0,100));
    }
    static boolean down(Villager v){return v.isAlive() && v.getHealth()<=4 && data(v).getBoolean("down");}
    static boolean panics(Villager v){
        return data(v).getInt("stress")>Math.min(96,53+LifeRules.courage(seed(v))/2);
    }
    // Entity UUIDs change on every vanilla conversion. Claims and friendship
    // ledgers use the survivor's first UUID, while orders use the live one.
    static UUID person(Entity v){
        var t=data(v);
        return t.hasUUID("person")?t.getUUID("person"):v.getUUID();
    }
    static void remember(Villager v,Villager friend,int change){
        if(v==friend)return;
        var t=data(v);
        var id=person(friend);
        if(!t.contains("bonds"))t.put("bonds",new CompoundTag());
        var bonds=t.getCompound("bonds");
        int score=Math.clamp(bonds.getInt(id.toString())+change,-100,100);
        bonds.putInt(id.toString(),score);
        if(score>=t.getInt("bond") || id.equals(t.hasUUID("friend")?t.getUUID("friend"):null)){
            t.putUUID("friend",id);
            t.putString("friendName",SquadSupport.name(friend));t.putInt("bond",score);
        }
    }
    static void saved(Villager v,Villager helper){
        var t=data(v);
        remember(v,helper,25);remember(helper,v,10);
        t.putInt("trust",Math.min(35,t.getInt("trust")+5));
        t.putString("memory","Helped by "+SquadSupport.name(helper));
        stress(v,-15);
    }
    static void announce(ServerLevel level,BlockPos center,String message){
        var line=Component.literal("[Radio] "+message);
        for(var p:level.players())if(center.closerToCenterThan(p.position(),96))p.sendSystemMessage(line);
    }
    static void witness(Villager lost,String reason){
        var level=(ServerLevel)lost.level();
        String msg=SquadSupport.name(lost)+reason;
        announce(level,lost.blockPosition(),msg);
        for(var v:level.getEntitiesOfClass(Villager.class,lost.getBoundingBox().inflate(22),
                a->a!=lost && !a.isBaby() && SquadTactics.friendly(a,lost))){
            var t=data(v);
            boolean friend=t.getCompound("bonds").getInt(person(lost).toString())>=10;
            stress(v,friend?42:17);
            t.putLong("grief",level.getGameTime()+(friend?2400:400));
            t.putString("memory",msg);
            v.getLookControl().setLookAt(lost,30,30);
        }
    }
    static void death(LivingDeathEvent event){
        if(!event.isCanceled() && event.getEntity() instanceof Villager v && !v.level().isClientSide && !v.isBaby())
            witness(v," was killed");
    }
    static void firstAid(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.EntityInteract event){
        var player=event.getEntity();
        if(!(event.getTarget() instanceof Villager v) || !v.isAlive() || v.isBaby()
                || player.isSpectator() || !player.isAlive() || !player.isShiftKeyDown()
                || !event.getItemStack().is(Afterfall.BANDAGE.get()) || v.getHealth()>=v.getMaxHealth()
                || player.distanceToSqr(v)>16 || !player.hasLineOfSight(v))return;
        event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
        event.setCanceled(true);
        if(player.level().isClientSide)return;
        float previous=v.getHealth();
        v.heal(6);
        if(v.getHealth()<=previous)return;
        if(!player.getAbilities().instabuild)event.getItemStack().shrink(1);
        var t=data(v);
        t.putString("memory","Bandaged by "+player.getName().getString());
        t.putInt("trust",Math.min(35,t.getInt("trust")+4));
        stress(v,-10);
        v.playSound(net.minecraft.sounds.SoundEvents.WOOL_PLACE,.8f,1.3f);
    }
    static void wounded(LivingDamageEvent.Post event){
        if(!(event.getEntity() instanceof Villager v) || v.level().isClientSide || v.isBaby()
                || !v.isAlive() || event.getNewDamage()<=0)return;
        stress(v,Math.min(30,Math.round(3*event.getNewDamage())));
        if(v.getHealth()<=4)data(v).putBoolean("down",true);
        if(event.getSource().getDirectEntity() instanceof Zombie && v.getRandom().nextFloat()<.24f)
            bite(v,6000,loyalty(v)<55 || panics(v));
    }
    static void bite(Villager v,int remaining,boolean secret){
        var tag=data(v);
        if(tag.getInt("infection")>0)return;
        tag.putInt("infection",remaining);tag.putBoolean("hidden",secret);
        if(!secret)announce((ServerLevel)v.level(),v.blockPosition(),SquadSupport.name(v)+" reported a bite");
    }
    private static void turn(ServerLevel level,Villager v){
        if(v.isPassenger())v.stopRiding();
        v.ejectPassengers();
        if(v.isSleeping())v.stopSleeping();
        var type=v.getVillagerData();
        var name=v.getCustomName();
        var z=v.convertTo(EntityType.ZOMBIE_VILLAGER,true);
        if(z==null)return;
        z.setVillagerData(type);
        z.setCustomName(name);z.setPersistenceRequired();
        NeoForge.EVENT_BUS.post(new LivingConversionEvent.Post(v,z));
        BuildingSweep.forget(v);
        level.levelEvent(1026,z.blockPosition(),0);
    }

    // Villager pockets are not equipment slots. Keep a single inventory on
    // the infected and release it exactly once, either on cure or death.
    static void converted(LivingConversionEvent.Post event){
        var from=event.getEntity();var to=event.getOutcome();
        if(!RoxyWardrobe.eligible(from) || !RoxyWardrobe.eligible(to) || from.level().isClientSide)return;
        to.setData(RoxyWardrobe.SEED,seed(from));
        var t=data(from).copy();
        t.remove("infection");t.remove("hidden");t.remove("down");t.remove("rescuer");
        t.remove("task");t.remove("until");
        if(from instanceof Villager v && to instanceof ZombieVillager){
            t.putUUID("person",person(v));
            t.putUUID("formerGuard",v.getUUID());
            var list=new ListTag();
            var inv=v.getInventory();
            for(int i=0;i<inv.getContainerSize();i++){
                var item=inv.getItem(i);
                if(!item.isEmpty())list.add(item.save(v.registryAccess()));
            }
            t.put("pack",list);
            inv.clearContent();
            to.setData(RoxyWardrobe.FLAGS,flags(from)&(PACK|AMMO|HOLSTER));
            witness(v," turned. Break contact!");
        }else if(to instanceof Villager v){
            for(var item:t.getList("pack",Tag.TAG_COMPOUND)){
                var left=v.getInventory().addItem(ItemStack.parseOptional(v.registryAccess(),(CompoundTag)item));
                if(!left.isEmpty())v.spawnAtLocation(left);
            }
            t.remove("pack");
            if(t.hasUUID("formerGuard")){
                var previous=t.getUUID("formerGuard");
                var runs=SupplyRuns.get((ServerLevel)v.level());
                for(var w:runs.bases.values()){
                    if(!w.crew.contains(previous))continue;
                    var team=w.crew.alpha.contains(previous)?w.crew.alpha:w.crew.bravo;
                    team.set(team.indexOf(previous),v.getUUID());
                    w.enabled=false;
                    w.report("Survivor cured. Review the roster and approve again.");
                    runs.setDirty();
                }
                t.remove("formerGuard");
            }
        }
        to.getPersistentData().put(KEY,t);
    }
    static void drops(LivingDropsEvent e){
        if(!(e.getEntity() instanceof ZombieVillager z) || z.level().isClientSide)return;
        var t=data(z);
        for(var entry:t.getList("pack",Tag.TAG_COMPOUND)){
            var stack=ItemStack.parseOptional(z.registryAccess(),(CompoundTag)entry);
            if(!stack.isEmpty())e.getDrops().add(new ItemEntity(z.level(),z.getX(),z.getY(),z.getZ(),stack));
        }
        t.remove("pack");
    }

    static void task(Villager v,int flag,int duration){
        var t=data(v);
        t.putInt("task",flag);t.putLong("until",v.level().getGameTime()+duration);
    }
    static void tick(EntityTickEvent.Post event){
        if(!(event.getEntity() instanceof Villager v) || v.isBaby() || !v.isAlive()
                || !(v.level() instanceof ServerLevel level))return;
        var t=data(v);
        if(!v.hasData(RoxyWardrobe.SEED))v.setData(RoxyWardrobe.SEED,v.getUUID().hashCode());
        int left=t.getInt("infection");
        if(left>0){
            if(left==1){turn(level,v);return;}
            t.putInt("infection",--left);
            if(left==3600)announce(level,v.blockPosition(),SquadSupport.name(v)+" has a fever");
        }
        if(v.getHealth()>4 && t.getBoolean("down")){
            t.remove("down");
            if(v.getVehicle() instanceof Villager)v.stopRiding();
        }
        if(v.isPassenger() && v.getVehicle() instanceof Villager carrier
                && (!BuildingSweep.busy(v) || !BuildingSweep.busy(carrier)))v.stopRiding();
        if(down(v)){
            if(v.getVehicle() instanceof Villager carrier){
                v.setYRot(carrier.getYRot());
                v.setYBodyRot(carrier.yBodyRot);
                v.setYHeadRot(carrier.getYRot());
            }else{v.getNavigation().stop();v.setSpeed(0);}
        }
        if(v.tickCount%5!=1 && left!=3600 && left!=1200)return;
        long now=level.getGameTime();
        if(v.tickCount%20==1 && !v.isNoAi()){
            int threats=SquadSupport.pressure(level,v);
            stress(v,threats>0?Math.min(7,threats+1):v.isSleeping()?-5:-2);
            int fatigue=t.getInt("fatigue");
            fatigue+=v.isSleeping()?-8:BuildingSweep.busy(v)?1:threats>0?2:-2;
            t.putInt("fatigue",Math.clamp(fatigue,0,100));
            if(threats>0)t.remove("until");
            else if(!BuildingSweep.busy(v) && !down(v) && !v.isTrading() && !v.isPassenger())
                Settlement.update(level,v,now,t);
        }
        int flags=LifeRules.stage(left,t.getBoolean("hidden"));
        if(down(v))flags|=DOWN;
        if(v.isVehicle())flags|=CARRY;
        if(panics(v))flags|=PANIC;
        if(t.getLong("grief")>now)flags|=MOURN;
        if(t.getInt("fatigue")>70)flags|=TIRED;
        if(t.getLong("until")>now && !BuildingSweep.busy(v))flags|=t.getInt("task");
        if(ArmedSurvivors.weapon(v).getItem() instanceof mod.pbj.item.GunItem g){
            flags|=HOLSTER;
            if(ArmedSurvivors.available(v,g)>0)flags|=AMMO;
            if(!BuildingSweep.busy(v) && !v.isSleeping() && !ArmedSurvivors.pose(v).aiming()
                    && (v.tickCount+v.getId()*59)%420<38)flags|=INSPECT;
        }
        if(role(v)==Role.Carrier || BuildingSweep.busy(v) || !v.getInventory().isEmpty())flags|=PACK;
        if(flags(v)!=flags)v.setData(RoxyWardrobe.FLAGS,flags);
    }

    static void summary(Villager v,CompoundTag row){
        var tag=data(v);
        row.putString("role",role(v).name());
        row.putString("duty",duty(v).name());
        row.putInt("age",LifeRules.years(seed(v)));
        row.putInt("courage",LifeRules.courage(seed(v)));
        row.putInt("loyalty",loyalty(v));
        row.putInt("xp",tag.getInt("xp"));
        row.putInt("stress",tag.getInt("stress"));
        row.putInt("fatigue",tag.getInt("fatigue"));
        row.putString("friend",tag.getString("friendName"));
        row.putString("memory",tag.getString("memory"));
        row.putString("condition",down(v)?"Down":switch(flags(v)&SICK){
            case 1 -> "Bite"; case 2 -> "Fever"; case 3 -> "Critical";default -> v.isSleeping()?"Asleep":
            panics(v)?"Panic":has(v,MOURN)?"Grieving":"Stable";
        });
    }
}
