package dev.afterfall;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.living.*;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** A downed actor is alive. Only the server can commit a rescue or let the actor die. */
@EventBusSubscriber(modid=Afterfall.MOD_ID)
public final class FieldRescue {
    private FieldRescue() {}
    static final String DEADLINE="afterfall:rescue_until_v1";
    private static final String LOCK="afterfall:rescue_recovery_v1";
    private static final String SURRENDER="afterfall:rescue_give_up";
    private static final String PREFIX="message.afterfall.rescue.";
    private record Action(WeakReference<LivingEntity> patient, boolean drag) {}
    // Transient links never survive unload, logout or a dimension change.
    private static final Map<LivingEntity,Action> actions=new WeakHashMap<>();

    static boolean enabled() {
        return AfterfallConfig.ALPHA1_OUTBREAK.get() && AfterfallConfig.FIELD_RESCUE.get();
    }

    static boolean down(LivingEntity actor) {
        return (actor instanceof Player || actor instanceof Survivor)
                && actor.getPersistentData().contains(DEADLINE);
    }

    static long remaining(LivingEntity actor) {
        return Math.max(0,actor.getPersistentData().getLong(DEADLINE)-actor.level().getGameTime());
    }

    static void pose(LivingEntity actor,boolean prone) {
        if (actor instanceof Player player) {
            if (prone) player.setForcedPose(Pose.SWIMMING);
            else if (player.getForcedPose()==Pose.SWIMMING) player.setForcedPose(null);
        }
        if (prone) actor.setPose(Pose.SWIMMING);
        else if (actor.getPose()==Pose.SWIMMING) actor.setPose(Pose.STANDING);
    }

    @SubscribeEvent(priority=EventPriority.HIGH)
    public static void fatal(LivingDeathEvent event) {
        LivingEntity actor=event.getEntity();
        if (!(actor instanceof Survivor || actor instanceof Player)
                || !(actor.level() instanceof ServerLevel level)) return;
        interrupt(actor);
        if (down(actor)) {
            clear(actor);
            return;
        }
        if (!enabled() || actor.isRemoved() || actor.isSpectator() || actor.isBaby()
                || actor instanceof Player p && (p.isCreative() || p.getAbilities().invulnerable)
                || event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)
                || actor.getPersistentData().getLong(LOCK)>level.getGameTime()
                || Infection.enabled() && Infection.remaining(actor)==1 && Infection.reserve(actor)==0) return;
        // Vanilla has already had its chance to use a totem.
        event.setCanceled(true);
        actor.setHealth(1);
        actor.stopUsingItem();
        if (actor.isSleeping()) actor.stopSleeping();
        actor.stopRiding();
        actor.ejectPassengers();
        if (actor instanceof Survivor npc) {
            npc.getNavigation().stop();
            npc.setTarget(null);
            npc.tactics.stop();
            npc.setZza(0);
            npc.setXxa(0);
        }
        actor.getPersistentData().putLong(DEADLINE,level.getGameTime()+20L*AfterfallConfig.RESCUE_SECONDS.get());
        pose(actor,true);
        RescueSync.changed(actor);
    }

    private static void clear(LivingEntity actor) {
        actor.getPersistentData().remove(DEADLINE);
        actor.getPersistentData().remove(SURRENDER);
        pose(actor,false);
        RescueSync.changed(actor);
    }

    private static boolean allowed(LivingEntity helper, LivingEntity patient) {
        if (helper instanceof Player p) {
            if (patient instanceof Survivor npc) return !npc.squad.assigned() || npc.squad.belongs(p);
            return patient instanceof Player && (patient.getTeam()==null || p.isAlliedTo(patient));
        }
        return helper instanceof Survivor medic && medic.role()==Survivor.MEDIC
                && medic.squad.assigned() && !Infection.offDuty(medic)
                && (patient instanceof Survivor npc && medic.squad.same(npc.squad)
                || patient instanceof Player leader && medic.squad.belongs(leader));
    }

    static boolean reachable(LivingEntity helper, LivingEntity patient) {
        return patient!=null && helper!=patient && helper.isAlive() && patient.isAlive() && down(patient)
                && !down(helper) && !helper.isSpectator() && !patient.isSpectator()
                && !helper.isPassenger() && !patient.isPassenger() && !helper.isVehicle()
                && helper.level()==patient.level() && helper.distanceToSqr(patient)<=9
                && remaining(patient)>0 && enabled() && allowed(helper,patient) && helper.hasLineOfSight(patient);
    }

    static boolean occupied(LivingEntity helper) { return actions.containsKey(helper); }

    // Only the active rescuer's entity id crosses the wire. Joint positions stay local.
    private static final Map<LivingEntity,Integer> grips=new WeakHashMap<>();
    static int grip(LivingEntity actor) { return grips.getOrDefault(actor,0); }
    static void grip(LivingEntity patient,int id) {
        if (patient==null || grip(patient)==id) return;
        if (id==0) grips.remove(patient); else grips.put(patient,id);
        RescueSync.changed(patient);
    }

    static boolean busy(LivingEntity patient) {
        return actions.values().stream().anyMatch(a -> a.patient.get()==patient);
    }

    static boolean assisting(LivingEntity helper, LivingEntity patient) {
        var a=actions.get(helper);
        return a!=null && a.patient.get()==patient;
    }

    static boolean begin(LivingEntity helper, LivingEntity patient, boolean drag) {
        if (helper.level().isClientSide || !reachable(helper,patient) || busy(patient) || actions.containsKey(helper) || Remains.holding(helper)) return false;
        actions.put(helper,new Action(new WeakReference<>(patient),drag));
        if (drag) grip(patient,helper.getId());
        return true;
    }

    static void stop(LivingEntity helper) {
        var action=actions.remove(helper);
        if (action!=null) grip(action.patient.get(),0);
        if (action!=null && !action.drag && helper instanceof Player && helper.isUsingItem()
                && helper.getUseItem().is(Afterfall.BANDAGE.get())) helper.stopUsingItem();
    }

    private static void interrupt(LivingEntity actor) {
        stop(actor);
        if (actions.isEmpty()) return;
        var helpers=actions.entrySet().stream().filter(e -> e.getValue().patient.get()==actor)
                .map(Map.Entry::getKey).toList();
        helpers.forEach(FieldRescue::stop);
    }

    private static void status(Player p,String key,Object... args) {
        p.displayClientMessage(Component.translatable(PREFIX+key,args),true);
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void interact(PlayerInteractEvent.EntityInteract event) {
        Player p=event.getEntity();
        if (down(p)) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
            return;
        }
        if (!(event.getTarget() instanceof LivingEntity patient) || !down(patient)) return;
        // Consume this interaction before normal medic care, supply transfer or self bandaging.
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.sidedSuccess(p.level().isClientSide));
        if (event.getHand()!=InteractionHand.MAIN_HAND || p.isSpectator()) return;
        boolean bandage=p.getMainHandItem().is(Afterfall.BANDAGE.get());
        boolean dragging=p.isShiftKeyDown() && p.getMainHandItem().isEmpty() && p.getOffhandItem().isEmpty();
        if (p.level().isClientSide) return;
        if (!bandage && !dragging) { status(p,"hint"); return; }
        if (p.isUsingItem() || bandage && p.getCooldowns().isOnCooldown(Afterfall.BANDAGE.get())
                || !begin(p,patient,dragging)) { status(p,"unavailable"); return; }
        if (dragging) status(p,"dragging");
        else {
            p.startUsingItem(event.getHand());
            if (!p.isUsingItem()) stop(p);
            else status(p,"treating",patient.getDisplayName());
        }
    }

    static boolean treating(Player p) {
        var a=actions.get(p);
        return a!=null && !a.drag;
    }

    static boolean complete(LivingEntity helper) {
        var a=actions.get(helper);
        if (a==null || a.drag) return false;
        actions.remove(helper);
        grip(a.patient.get(),0);
        var patient=a.patient.get();
        if (!reachable(helper,patient) || !room(patient)) {
            if (helper instanceof Player p) status(p,"blocked");
            return false;
        }
        clear(patient);
        patient.getPersistentData().putLong(LOCK,patient.level().getGameTime()+600);
        if (patient instanceof Player p) {
            Wounds.treat(p,0);
            status(p,"revived");
        }
        patient.setHealth(Math.min(patient.getMaxHealth(),6));
        patient.invulnerableTime=20;
        if (helper instanceof Player p) status(p,"success",patient.getDisplayName());
        return true;
    }

    private static boolean room(LivingEntity patient) {
        var box=patient.getDimensions(Pose.STANDING).makeBoundingBox(patient.position()).deflate(.001);
        return !patient.level().getBlockCollisions(patient,box).iterator().hasNext();
    }

    // Mob movement uses the block collision solver. Players receive a standard velocity update.
    static boolean pull(LivingEntity helper, LivingEntity patient) {
        if (!assisting(helper,patient) || !reachable(helper,patient) || patient instanceof Player p && p.isShiftKeyDown()) return false;
        grip(patient,helper.getId());
        Vec3 gap=helper.position().subtract(patient.position()).multiply(1,0,1);
        if (gap.lengthSqr()>1.21) {
            var motion=gap.normalize().scale(Math.min(.18,(gap.length()-1.1)*.5));
            if (patient instanceof Survivor npc) {
                var before=npc.position();
                npc.move(net.minecraft.world.entity.MoverType.SELF,motion);
                if (npc.distanceToSqr(before)<.000001 && motion.lengthSqr()>.001) return false;
                float yaw=(float)Math.toDegrees(Math.atan2(gap.x,-gap.z));
                npc.setYRot(yaw);
                npc.setYHeadRot(yaw);
                npc.setYBodyRot(yaw);
            } else {
                patient.setDeltaMovement(motion.x,patient.getDeltaMovement().y,motion.z);
                patient.hurtMarked=true;
            }
        }
        return true;
    }

    private static void assist(Player p,Action a) {
        var patient=a.patient.get();
        if (!a.drag) {
            if (!p.isUsingItem() || p.getUsedItemHand()!=InteractionHand.MAIN_HAND
                    || !p.getUseItem().is(Afterfall.BANDAGE.get()) || !reachable(p,patient)) stop(p);
            else if (p.tickCount%4==0) status(p,"progress",Math.clamp(p.getTicksUsingItem()*100/40,0,100));
        } else if (!p.isShiftKeyDown() || !p.getMainHandItem().isEmpty() || !p.getOffhandItem().isEmpty()
                || !pull(p,patient)) {
            stop(p);
            status(p,"released");
        } else {
            p.setSprinting(false);
            if (p.tickCount%10==0) status(p,"dragging");
        }
    }

    @SubscribeEvent public static void tick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof LivingEntity actor) || !(actor.level() instanceof ServerLevel)) return;
        if (actor instanceof Player p && !actions.isEmpty()) {
            var action=actions.get(p);
            if (action!=null) assist(p,action);
        }
        if (!down(actor) || !actor.isAlive()) return;
        if (!enabled() || actor.isSpectator() || actor instanceof Player p && p.isCreative()) {
            interrupt(actor);
            clear(actor);
            return;
        }
        pose(actor,true);
        actor.setSprinting(false);
        long left=remaining(actor);
        if (actor instanceof Player p) {
            var tag=actor.getPersistentData();
            int held=p.isShiftKeyDown()?tag.getInt(SURRENDER)+1:0;
            tag.putInt(SURRENDER,held);
            if (held>=60) left=0;
            if (p.tickCount%10==0) status(p,held>0?"giving_up":"down",held>0?(60-held+19)/20:(left+19)/20);
        }
        if (left==0) {
            actor.invulnerableTime=0;
            actor.hurt(actor.damageSources().genericKill(),Float.MAX_VALUE);
        } else if (actor.tickCount%20==0) RescueSync.changed(actor);
    }

    @SubscribeEvent public static void damage(LivingDamageEvent.Post e) {
        if (!e.getEntity().level().isClientSide && e.getNewDamage()>0 && !actions.isEmpty()) interrupt(e.getEntity());
    }

    @SubscribeEvent public static void leave(EntityLeaveLevelEvent e) {
        if (!e.getLevel().isClientSide && e.getEntity() instanceof LivingEntity actor) {
            interrupt(actor);
            if (down(actor)) actor.getPersistentData().remove(SURRENDER);
        }
    }

    @SubscribeEvent public static void stopUse(LivingEntityUseItemEvent.Stop e) {
        if (!e.getEntity().level().isClientSide && e.getEntity() instanceof Player p && treating(p)) actions.remove(p);
    }

    @SubscribeEvent public static void heal(LivingHealEvent e) { if (down(e.getEntity())) e.setCanceled(true); }
    @SubscribeEvent public static void mount(EntityMountEvent e) {
        if (e.isMounting() && e.getEntityMounting() instanceof LivingEntity actor && down(actor)) e.setCanceled(true);
    }
    @SubscribeEvent public static void attack(AttackEntityEvent e) { if (down(e.getEntity())) e.setCanceled(true); }
    @SubscribeEvent public static void use(LivingEntityUseItemEvent.Start e) { if (down(e.getEntity())) e.setCanceled(true); }
    @SubscribeEvent public static void item(PlayerInteractEvent.RightClickItem e) {
        if (down(e.getEntity())) { e.setCanceled(true); e.setCancellationResult(InteractionResult.FAIL); }
    }
    @SubscribeEvent public static void block(PlayerInteractEvent.RightClickBlock e) {
        if (down(e.getEntity())) { e.setCanceled(true); e.setCancellationResult(InteractionResult.FAIL); }
    }
    @SubscribeEvent public static void mine(PlayerInteractEvent.LeftClickBlock e) { if (down(e.getEntity())) e.setCanceled(true); }
    @SubscribeEvent public static void precise(PlayerInteractEvent.EntityInteractSpecific e) {
        if (down(e.getEntity())) { e.setCanceled(true); e.setCancellationResult(InteractionResult.FAIL); }
    }
}
