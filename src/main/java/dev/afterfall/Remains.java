package dev.afterfall;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

/** Temporary world anchor. No inventory, living AI, drops or save data. */
@EventBusSubscriber(modid=Afterfall.MOD_ID)
public final class Remains extends Entity {
    private static final EntityDataAccessor<CompoundTag> LOOK=SynchedEntityData.defineId(Remains.class,EntityDataSerializers.COMPOUND_TAG);
    private static final EntityDataAccessor<Integer> GRIP=SynchedEntityData.defineId(Remains.class,EntityDataSerializers.INT);
    private static final Map<Player,WeakReference<Remains>> links=new WeakHashMap<>();
    private Player helper;
    private Pallbearer carrier;
    private CarrionHound scavenger;
    private boolean deposited;
    private int life, steps;
    private Vec3 target;

    Remains(EntityType<? extends Remains> type,Level level) { super(type,level); }
    @Override protected void defineSynchedData(SynchedEntityData.Builder b) {
        b.define(LOOK,new CompoundTag());
        b.define(GRIP,0);
    }
    @Override protected void readAdditionalSaveData(CompoundTag tag) {}
    @Override protected void addAdditionalSaveData(CompoundTag tag) {}
    @Override public boolean isPickable() { return !isRemoved(); }
    @Override public boolean isAttackable() { return false; }
    @Override public boolean canBeHitByProjectile() { return false; }
    @Override public boolean canUsePortal(boolean passengers) { return false; }
    @Override protected boolean canRide(Entity entity) { return false; }
    @Override protected boolean canAddPassenger(Entity entity) { return false; }
    CompoundTag look() { return entityData.get(LOOK); }
    int grip() { return entityData.get(GRIP); }

    boolean availableTo(Pallbearer p) {
        return !isRemoved() && !deposited && level()==p.level() && helper==null && carrier==null && scavenger==null
                && look().contains("strain") && tickCount>=16;
    }

    boolean carrion() {
        // Do not interfere with player bodies, allies awaiting rescue, or a player's current grip.
        return !isRemoved() && tickCount>=16 && helper==null && scavenger==null
                && (look().contains("strain") || look().getBoolean("survivor"));
    }
    Pallbearer rival() { return carrier; }
    boolean inJaws(CarrionHound h) { return scavenger==h && !isRemoved(); }
    boolean take(CarrionHound h) {
        if (level().isClientSide || !carrion() || carrier!=null || h.level()!=level() || !h.canBite()
                || !h.hasLineOfSight(this) || distanceToSqr(h)>3.61 || !FieldRescue.enabled()) return false;
        deposited=false;
        scavenger=h;
        entityData.set(GRIP,h.getId());
        return true;
    }
    void dropFrom(CarrionHound h) {
        if (scavenger!=h) return;
        scavenger=null;
        entityData.set(GRIP,0);
    }

    boolean collect(Pallbearer p) {
        if (level().isClientSide || !availableTo(p) || !p.canCarry() || !p.hasLineOfSight(this)
                || distanceToSqr(p)>2.25 || !FieldRescue.enabled()) return false;
        carrier=p;
        entityData.set(GRIP,p.getId());
        return true;
    }

    boolean carriedBy(Pallbearer p) { return carrier==p && !isRemoved(); }
    boolean deposited() { return deposited && helper==null && !isRemoved(); }

    void putDown(Pallbearer p,boolean atNest) {
        if (carrier!=p) return;
        carrier=null;
        entityData.set(GRIP,0);
        if (atNest) {
            deposited=true;
            life=AfterfallConfig.CORPSE_SECONDS.get()*20;
        }
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void death(LivingDeathEvent event) {
        var actor=event.getEntity();
        if (event.getSource().getEntity() instanceof Gutmaw g && g.consuming(actor)) return;
        if (event.isCanceled() || !(actor.level() instanceof ServerLevel level) || !FieldRescue.enabled()
                || AfterfallConfig.CORPSE_SECONDS.get()==0 || actor.isRemoved() || actor.isSpectator()
                || actor.isInvisible() || actor.isBaby()
                || !(actor instanceof Infected || actor instanceof CarrionHound || actor instanceof Pallbearer || actor instanceof Knellback || actor instanceof Survivor || actor instanceof Player)) return;
        var nearby=level.getEntitiesOfClass(Remains.class,actor.getBoundingBox().inflate(32));
        // Player.die can forward to LivingEntity.die and publish the same death twice.
        if (nearby.stream().anyMatch(r->r.look().getInt("id")==actor.getId()
                && r.look().getLong("born")==level.getGameTime()
                && r.look().getUUID("source").equals(actor.getUUID()))) return;
        if (nearby.size()>=12) {
            var oldest=nearby.stream().filter(r->r.helper==null && r.carrier==null && r.scavenger==null)
                    .max(java.util.Comparator.comparingInt(r->r.tickCount)).orElse(null);
            if (oldest==null) return;
            oldest.discard();
        }
        var body=new Remains(Population.REMAINS.get(),level);
        var tag=new CompoundTag();
        tag.putUUID("source",actor.getUUID());
        tag.putInt("id",actor.getId());
        tag.putLong("born",level.getGameTime());
        tag.putFloat("yaw",actor.yBodyRot);
        if (actor instanceof Survivor) tag.putBoolean("survivor",true);
        if (actor instanceof CarrionHound h) {
            h.release();
            tag.putInt(CarrionHound.KEY,h.wounds());
            tag.putInt("coat",h.coat());
        } else if (actor instanceof Pallbearer p) {
            p.release(false);
            tag.putInt(Pallbearer.WOUNDS_KEY,p.wounds());
        } else if (actor instanceof Knellback k) {
            KnellbackAnatomy.write(tag,k.wounds());
        } else if (actor instanceof Infected z) {
            tag.putString("strain",z.strain().key());
            tag.putInt("injuries",z.injuries());
            tag.putInt("shell",z.shell());
            tag.putInt("plate",z.plate());
        } else if (actor instanceof Player p) tag.putString("player",p.getGameProfile().getName());
        else if (actor.hasCustomName()) {
            String name=actor.getCustomName().getString();
            tag.putString("name",name.substring(0,Math.min(48,name.length())));
        }
        tag.putIntArray("rig",PlateSync.snapshot(actor,false).slots());
        for (var slot:EquipmentSlot.values()) if (slot.getType()==EquipmentSlot.Type.HUMANOID_ARMOR
                && actor.getItemBySlot(slot).getItem() instanceof ArmorItem armor)
            tag.putString(slot.getName(),BuiltInRegistries.ITEM.getKey(armor).toString());
        body.entityData.set(LOOK,tag);
        body.moveTo(actor.position());
        body.life=20*AfterfallConfig.CORPSE_SECONDS.get();
        level.addFreshEntity(body);
    }

    static boolean holding(LivingEntity actor) {
        var ref=links.get(actor);
        return ref!=null && ref.get()!=null && !ref.get().isRemoved();
    }

    private boolean valid(Player p) {
        return p.isAlive() && !p.isRemoved() && !p.isSpectator() && !p.isPassenger() && !p.isVehicle()
                && !FieldRescue.down(p) && !p.isUsingItem() && p.isShiftKeyDown()
                && p.getMainHandItem().isEmpty() && p.getOffhandItem().isEmpty()
                && p.level()==level() && distanceToSqr(p)<=9 && p.hasLineOfSight(this);
    }

    @Override public InteractionResult interact(Player p,InteractionHand hand) {
        if (hand!=InteractionHand.MAIN_HAND || !p.getMainHandItem().isEmpty() || !p.getOffhandItem().isEmpty())
            return InteractionResult.PASS;
        if (!level().isClientSide && helper!=p) {
            if (helper==null && FieldRescue.enabled() && !isRemoved() && valid(p)
                    && !holding(p) && !FieldRescue.occupied(p)) {
                // A valid player grip always wins, including during the walk back.
                if (carrier!=null) carrier.release(false);
                if (scavenger!=null) scavenger.release();
                helper=p;
                links.put(p,new WeakReference<>(this));
                entityData.set(GRIP,p.getId());
                p.displayClientMessage(Component.translatable("message.afterfall.rescue.body"),true);
            } else p.displayClientMessage(Component.translatable("message.afterfall.rescue.body_hint"),true);
        }
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    private void release() {
        if (carrier!=null) putDown(carrier,false);
        if (scavenger!=null) dropFrom(scavenger);
        if (helper==null) return;
        links.remove(helper);
        helper=null;
        entityData.set(GRIP,0);
        life=Math.max(life,40);
    }

    private static void drop(Player p) {
        var ref=links.get(p);
        if (ref!=null && ref.get()!=null) ref.get().release();
    }
    @SubscribeEvent public static void damage(LivingDamageEvent.Post e) {
        if (e.getEntity() instanceof Player p && !p.level().isClientSide && e.getNewDamage()>0) drop(p);
    }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent e) {
        if (e.getLevel().isClientSide) return;
        if (e.getEntity() instanceof Remains r) r.release();
        if (e.getEntity() instanceof CarrionHound h) h.release();
        if (e.getEntity() instanceof Pallbearer p) p.release(false);
        if (e.getEntity() instanceof Player p) drop(p);
    }

    @Override public void lerpTo(double x,double y,double z,float yaw,float pitch,int ticks) {
        target=new Vec3(x,y,z);
        steps=Math.max(1,Math.min(3,ticks));
    }
    @Override public void tick() {
        super.tick();
        if (level().isClientSide) {
            if (steps>0) setPos(position().lerp(target,1.0/steps--));
            return;
        }
        if (!FieldRescue.enabled() || AfterfallConfig.CORPSE_SECONDS.get()==0 || helper==null && carrier==null && scavenger==null && --life<=0) {
            release();
            discard();
            return;
        }
        if (helper!=null && !valid(helper)) release();
        if (carrier!=null && (!carrier.canCarry() || !carrier.owns(this) || carrier.level()!=level()
                || distanceToSqr(carrier)>7.84 || !carrier.hasLineOfSight(this))) release();
        if (scavenger!=null && (!scavenger.canBite() || !scavenger.owns(this) || scavenger.level()!=level()
                || distanceToSqr(scavenger)>9 || !scavenger.hasLineOfSight(this))) release();
        Vec3 pull=Vec3.ZERO;
        if (helper!=null) {
            helper.setSprinting(false);
            Vec3 gap=helper.position().subtract(position()).multiply(1,0,1);
            double slack=look().contains(KnellbackAnatomy.KEY)?1.64:1.2;
            if (gap.lengthSqr()>slack*slack) pull=gap.normalize().scale(Math.min(.18,(gap.length()-slack)*.5));
        }
        if (carrier!=null) {
            var gap=carrier.position().subtract(position()).multiply(1,0,1);
            double len=gap.length();
            if (len>1.42) pull=gap.scale(Math.min(.22,(len-1.42)*.64)/len);
        }
        if (scavenger!=null) {
            var gap=scavenger.position().subtract(position()).multiply(1,0,1);
            double len=gap.length();
            // Leave space for the long snout and the ragdoll's extended neck.
            if (len>2.26) pull=gap.scale(Math.min(.24,(len-2.26)*.74)/len);
        }
        var before=position();
        double vy=Math.max(-2,(getDeltaMovement().y-.08)*.98);
        move(MoverType.SELF,pull.add(0,vy,0));
        setDeltaMovement(0,onGround()?0:vy,0);
        if (pull.lengthSqr()>.001 && position().subtract(before).horizontalDistanceSqr()<1e-6) release();
    }
}
