package dev.afterfall;

import net.minecraft.network.codec.ByteBufCodecs;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import java.util.WeakHashMap;
import mod.pbj.item.FireModeInstance;
import mod.pbj.item.GunItem;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.sounds.SoundSource;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Equipping an adult survivor with a loaded Jelly firearm lets them defend
 * themselves against infected. Never send a player fire packet for an NPC. */
public final class ArmedSurvivors {
    private ArmedSurvivors(){}
    // Only changes of action are sent. A late observer can seek into an ongoing reload.
    public record Pose(boolean aiming,long start,int duration,int shells){
        public static final Pose IDLE=new Pose(false,0,0,0);
        public static final Pose AIM=new Pose(true,0,0,0);
        public static final int OPEN=7, FEED=12, CLOSE=12;
        public boolean loading(){return duration>0;}
        static final net.minecraft.network.codec.StreamCodec<io.netty.buffer.ByteBuf,Pose> CODEC=
                net.minecraft.network.codec.StreamCodec.composite(
                        ByteBufCodecs.BOOL,Pose::aiming,ByteBufCodecs.VAR_LONG,Pose::start,
                        ByteBufCodecs.VAR_INT,Pose::duration,ByteBufCodecs.VAR_INT,Pose::shells,Pose::new);
    }
    private static final DeferredRegister<AttachmentType<?>> TYPES=
            DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES,Afterfall.MOD_ID);
    private static final java.util.function.Supplier<AttachmentType<Pose>> POSE=TYPES.register("survivor_gun_pose",
            ()->AttachmentType.builder(()->Pose.IDLE).sync(Pose.CODEC).build());
    private static final java.util.function.Supplier<AttachmentType<Integer>> WORK=TYPES.register("survivor_work",
            ()->AttachmentType.builder(()->0).sync(ByteBufCodecs.VAR_INT).build());
    public static int work(LivingEntity v){return v.hasData(WORK)?v.getData(WORK):0;}
    static void work(Villager v,int state){
        if(work(v)!=state)v.setData(WORK,state);
    }
    static void register(net.neoforged.bus.api.IEventBus bus){TYPES.register(bus);}
    public static Pose pose(LivingEntity owner){
        return owner instanceof Villager && owner.hasData(POSE)?owner.getData(POSE):Pose.IDLE;
    }
    private static void pose(Villager v,Pose value){
        if(!value.equals(pose(v)))v.setData(POSE,value);
    }
    static final class Action {
        int push,next,lock=-1,ready,inserted,lastSeen=-1;
        float yaw,pitch;
        final SquadTactics squad=new SquadTactics();
        ItemStack held=ItemStack.EMPTY;
        Pose reload=Pose.IDLE;
    }
    private static final WeakHashMap<Villager,Action> MEMORY=new WeakHashMap<>();

    static Vec3 destination(Villager v){
        var action=MEMORY.get(v);
        return action==null?null:action.squad.goal;
    }

    // Villager brains use the main hand to show trades, crops and gifts.
    // Reserve the off hand for a firearm, with the main hand as fallback.
    public static ItemStack weapon(LivingEntity owner){
        if(owner instanceof Villager && owner.getOffhandItem().getItem() instanceof GunItem)return owner.getOffhandItem();
        return owner.getMainHandItem();
    }
    public static void tick(EntityTickEvent.Post event){
        if(!(event.getEntity() instanceof Villager v) || !(v.level() instanceof ServerLevel level))return;
        if(SurvivorLife.down(v) || v.isVehicle() && v.getFirstPassenger() instanceof Villager){
            pose(v,Pose.IDLE);
            if(!SurvivorLife.down(v))BuildingSweep.drive(v,null,false);
            else if(!BuildingSweep.busy(v))BuildingSweep.forget(v);
            return;
        }
        var item=weapon(v);
        if(v.isBaby() || !v.isAlive() || v.isSleeping() || v.isNoAi()
                || !(item.getItem() instanceof GunItem gun) || !supported(gun)){
            BuildingSweep.forget(v);
            var old=MEMORY.remove(v);
            if(old!=null){old.squad.release(v);pose(v,Pose.IDLE);}
            return;
        }
        if(GunItem.getFireModeInstance(item)==null)gun.inventoryTick(item,level,v,0,true);
        var mode=GunItem.getFireModeInstance(item);
        if(mode==null)return;
        var state=MEMORY.computeIfAbsent(v,key->new Action());
        int tick=v.tickCount;
        boolean busy=service(v,state,item,gun,mode,level.getGameTime());
        var target=state.squad.update(level,v,Math.min(SurvivorLife.role(v)==SurvivorLife.Role.Scout?32:24,mode.getMaxShootingDistance()),busy);
        if(busy){
            if(state.lastSeen>=0 && (state.reload.loading() || tick-state.lastSeen<=24)){
                face(v,state);
                if(state.reload.loading())state.lastSeen=tick;
            }
            if(!BuildingSweep.drive(v,target,busy))state.squad.steer(v);
            return;
        }
        if(target==null){
            state.lock=-1;
            pose(v,Pose.IDLE);
            if(state.lastSeen>=0 && tick-state.lastSeen<=14)face(v,state);
            if(!BuildingSweep.drive(v,target,busy))state.squad.steer(v);
            return;
        }
        pose(v,Pose.AIM);
        boolean aligned=track(v,state,target);
        if(!BuildingSweep.drive(v,target,busy))state.squad.steer(v);
        if(state.lock!=target.getId()){state.lock=target.getId();state.ready=tick+(v.distanceToSqr(target)<16?3:8)+SurvivorLife.delay(v);}
        if(SurvivorLife.panics(v) && v.tickCount%30<14)return;
        if(aligned && shove(level,v,target,state))return;
        if(!aligned || tick<state.next || tick<state.ready)return;
        if(shoot(level,v,target,item,gun,mode))
            state.next=tick+Math.max(gun.getName().equals("m870")?22:10,1200/Math.max(1,mode.getRpm()));
    }

    // Villager idle looks can otherwise turn the muzzle toward a bystander
    // during a magazine change. Keep the last bearing until the action clears.
    private static void face(Villager v,Action state){
        v.setYRot(state.yaw);
        v.setXRot(state.pitch);
        v.setYBodyRot(state.yaw);
        v.setYHeadRot(state.yaw);
        v.getLookControl().setLookAt(v.getEyePosition().add(v.getLookAngle().scale(8)));
    }

    // Acquire the torso first. A sustained lock allows a higher follow-up,
    // except when the head is obscured or a teammate steps into that lane.
    static Vec3 aimAt(Villager v,Zombie target){
        var state=MEMORY.get(v);
        if(state!=null && state.lock==target.getId() && v.tickCount>=state.ready+3
                && clear((ServerLevel)v.level(),v,target,v.getEyePosition().add(0,-.17,0),target.getEyePosition()))
            return target.getEyePosition();
        return target.getBoundingBox().getCenter().add(0,.32*target.getScale(),0);
    }

    private static boolean track(Villager v,Action state,Zombie target){
        var aim=aimAt(v,target).subtract(v.getEyePosition().add(0,-.17,0));
        float yaw=(float)Math.toDegrees(Math.atan2(-aim.x,aim.z));
        float pitch=(float)-Math.toDegrees(Math.atan2(aim.y,aim.horizontalDistance()));
        if(state.lastSeen<0 || v.tickCount-state.lastSeen>20){
            state.yaw=v.getYRot();
            state.pitch=v.getXRot();
        }
        state.lastSeen=v.tickCount;
        state.yaw=net.minecraft.util.Mth.approachDegrees(state.yaw,yaw,16);
        state.pitch=net.minecraft.util.Mth.approachDegrees(state.pitch,pitch,10);
        face(v,state);
        return Math.abs(net.minecraft.util.Mth.wrapDegrees(yaw-state.yaw))<4 && Math.abs(pitch-state.pitch)<4;
    }

    static boolean shove(ServerLevel level,Villager v,Zombie target,Action state){
        if(v.tickCount<state.push || v.distanceToSqr(target)>4 || Math.abs(v.getY()-target.getY())>1
                || pose(v).loading() || !clear(level,v,target,v.getEyePosition(),target.getBoundingBox().getCenter()))return false;
        var offset=v.position().subtract(target.position());
        if(offset.horizontalDistanceSqr()<.0001)return false;
        target.knockback(.82,offset.x,offset.z);
        v.swing(net.minecraft.world.InteractionHand.MAIN_HAND,true);
        state.push=v.tickCount+26;
        state.next=Math.max(state.next,v.tickCount+5);
        return true;
    }

    // Explicitly limit this hitscan adapter to tested base-pack weapons.
    static boolean supported(GunItem gun){
        return switch(gun.getName()){
            case "glock17","m4a1","mp5","m870" -> true;
            default -> false;
        };
    }

    static boolean compatible(ItemStack rounds,GunItem gun){
        return !rounds.isEmpty() && gun.getCompatibleAmmo().contains(rounds.getItem())
                && !net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(rounds.getItem()).getPath().equals("ammocreative");
    }

    static int available(Villager v,GunItem gun){
        var storage=v.getInventory();
        int count=0;
        for(int i=0;i<storage.getContainerSize();i++){
            var rounds=storage.getItem(i);
            if(compatible(rounds,gun))count+=rounds.getCount();
        }
        return count;
    }

    // Use a lull between rooms. Never take the last ready teammate out of action
    // by starting another optional top-up while someone is already reloading.
    private static boolean topUp(Villager v,Action state,GunItem gun,int loaded){
        if(!BuildingSweep.ordered(v) || loaded<=0 || loaded>(gun.getName().equals("m870")?1:5)
                || state.lastSeen<0 || v.tickCount-state.lastSeen<12 || v.tickCount<state.next
                || available(v,gun)==0)return false;
        return v.level().getEntitiesOfClass(Villager.class,v.getBoundingBox().inflate(12),
                a->a!=v && SquadTactics.friendly(v,a) && pose(a).loading()).isEmpty();
    }

    // Magazine and tube transfers happen on the seating stroke. Neither the
    // starting pose nor an interruption consumes any uninserted ammunition.
    static boolean service(Villager v,Action state,ItemStack item,GunItem gun,FireModeInstance mode,long now){
        if(state.held!=item){
            state.held=item;
            state.lock=-1;
            state.reload=Pose.IDLE;
            pose(v,Pose.IDLE);
        }
        if(!state.reload.loading()){
            int loaded=GunItem.getAmmo(item,mode);
            if(loaded>0 && !topUp(v,state,gun,loaded))return false;
            state.lock=-1;
            pose(v,Pose.IDLE);
            if(v.tickCount<state.next)return true;
            int count=Math.min(available(v,gun),gun.getMaxAmmoCapacity(item,mode)-loaded);
            if(count<=0){state.next=v.tickCount+10;return true;}
            int shells=gun.getName().equals("m870")?count:0;
            int duration=shells>0?Pose.OPEN+shells*Pose.FEED+Pose.CLOSE:gun.getName().equals("glock17")?32:36;
            state.reload=new Pose(false,now,duration,shells);
            state.inserted=0;
            pose(v,state.reload);
            v.playSound(net.minecraft.sounds.SoundEvents.IRON_TRAPDOOR_OPEN,.38f,1.18f);
        }
        var action=state.reload;
        long elapsed=now-action.start;
        int due=action.shells==0?(elapsed>=Math.round(action.duration*.73f)?1:0)
                :(int)Math.clamp((elapsed-Pose.OPEN)/Pose.FEED,0L,(long)action.shells);
        while(state.inserted<due){
            if(!transfer(v,item,gun,mode,action.shells>0?1:Integer.MAX_VALUE)){
                state.reload=Pose.IDLE;
                pose(v,Pose.IDLE);
                state.next=v.tickCount+6;
                return true;
            }
            state.inserted++;
            v.playSound(net.minecraft.sounds.SoundEvents.IRON_TRAPDOOR_CLOSE,.42f,action.shells>0?1.65f:1.2f);
        }
        if(elapsed>=action.duration){
            state.reload=Pose.IDLE;
            pose(v,Pose.IDLE);
        }
        return true;
    }

    static boolean transfer(Villager v,ItemStack item,GunItem gun,FireModeInstance mode,int limit){
        var storage=v.getInventory();
        int loaded=GunItem.getAmmo(item,mode);
        int room=Math.min(limit,gun.getMaxAmmoCapacity(item,mode)-loaded);
        int moved=0;
        for(int i=0;i<storage.getContainerSize() && moved<room;i++){
            if(compatible(storage.getItem(i),gun)){
                var used=storage.removeItem(i,room-moved);
                BuildingSweep.spent(v,used);
                moved+=used.getCount();
            }
        }
        if(moved<=0)return false;
        GunItem.setAmmo(item,mode,loaded+moved);
        return true;
    }

    static boolean clear(ServerLevel level,Villager v,Zombie target,Vec3 from,Vec3 to){
        if(level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,v)).getType()!=HitResult.Type.MISS)return false;
        return level.getEntitiesOfClass(LivingEntity.class,new net.minecraft.world.phys.AABB(from,to).inflate(.25),
                e->e!=v && e!=target && e.isAlive() && !e.isSpectator() && e.getBoundingBox().inflate(.15).clip(from,to).isPresent()).isEmpty();
    }

    static boolean shoot(ServerLevel level,Villager v,Zombie target,ItemStack item,GunItem gun,FireModeInstance mode){
        var from=v.getEyePosition().add(0,-.17,0);
        var to=aimAt(v,target);
        int ammo=GunItem.getAmmo(item,mode);
        if(ammo<=0 || pose(v).loading() || !clear(level,v,target,from,to))return false;
        if(ammo!=GunItem.INFINITE_AMMO)GunItem.setAmmo(item,mode,ammo-1);
        level.playSound(null,v.blockPosition(),gun.getFireSound(),SoundSource.NEUTRAL,gun.getFireSoundVolume(),1);
        float damage=mode.getDamage()*Math.max(1,mode.getPelletCount());
        var source=level.damageSources().mobProjectile(v,v);
        var impact=target.getBoundingBox().clip(from,to).orElse(to);
        BulletImpact.apply(target,source,damage,impact,gun,n->target.hurt(source,(float)n));
        if(!target.isAlive()){
            var tag=SurvivorLife.data(v);tag.putInt("xp",Math.min(9999,tag.getInt("xp")+1));
            SurvivorLife.stress(v,-4);
        }
        return true;
    }
}
