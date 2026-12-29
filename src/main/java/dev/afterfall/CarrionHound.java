package dev.afterfall;

import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import static dev.afterfall.InfectedAnatomy.Part.*;

/** Opportunistic pack scavenger. Only the server claims food, drains hunger and delivers bites. */
final class CarrionHound extends Monster {
    static final String KEY="afterfall:CarrionWounds";
    private static final String HOME="afterfall:HoundDen";
    private static final EntityDataAccessor<Integer> WOUNDS=SynchedEntityData.defineId(CarrionHound.class,EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> HUNGER=SynchedEntityData.defineId(CarrionHound.class,EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> COAT=SynchedEntityData.defineId(CarrionHound.class,EntityDataSerializers.INT);
    private static final EntityDataAccessor<Byte> STATE=SynchedEntityData.defineId(CarrionHound.class,EntityDataSerializers.BYTE);
    static final byte REST=0, TRACK=1, SNARL=2, CHASE=3, HAUL=4, FEED=5, FLEE=6, BITE=7;
    static final int SCAVENGE=30,HUNT=65,DESPERATE=90;
    private int digestion,dormant,waitTicks,biteCooldown,work,chew,flight,blindTicks;
    private Entity food;
    private Vec3 escape;
    private BlockPos den;
    int lastClientWounds=-1;

    CarrionHound(EntityType<? extends CarrionHound> type,Level level) {
        super(type,level);
        // The server can omit default-valued data from a spawn packet. Clients must start at coat 0.
        if (!level.isClientSide) coat(random.nextInt(3));
    }
    @Override protected void registerGoals() { goalSelector.addGoal(0,new FloatGoal(this)); }
    @Override protected void defineSynchedData(SynchedEntityData.Builder b) {
        super.defineSynchedData(b);
        b.define(WOUNDS,0);
        b.define(HUNGER,45);
        b.define(COAT,0);
        b.define(STATE,REST);
    }
    @Override protected SoundEvent getHurtSound(DamageSource src) { return SoundEvents.WOLF_HURT; }
    @Override protected SoundEvent getDeathSound() { return SoundEvents.WOLF_DEATH; }
    int wounds() { return entityData.get(WOUNDS); }
    int hunger() { return entityData.get(HUNGER); }
    int coat() { return entityData.get(COAT); }
    byte state() { return entityData.get(STATE); }
    void coat(int c) { entityData.set(COAT,Mth.clamp(c,0,2)); }
    void hunger(int n) { entityData.set(HUNGER,Mth.clamp(n,0,100)); }
    void wounds(int w) { entityData.set(WOUNDS,InfectedAnatomy.clean(w)); }
    private void state(byte s) { entityData.set(STATE,s); }
    BlockPos den() { return den; }

    static boolean habitat(ServerLevel level,BlockPos pos) {
        if (!AfterfallConfig.ALPHA1_OUTBREAK.get() || !AfterfallConfig.HOUND_ENCOUNTERS.get()
                || level.dimension()!=Level.OVERWORLD || !level.canSeeSky(pos) || OutbreakCalendar.day(level.getDayTime())<14) return false;
        return !level.hasNearbyAlivePlayer(pos.getX(),pos.getY(),pos.getZ(),32)
                && level.getEntitiesOfClass(Survivor.class,new AABB(pos).inflate(32)).isEmpty()
                && level.getEntitiesOfClass(CarrionHound.class,new AABB(pos).inflate(48)).size()<3;
    }
    @Override public int getMaxSpawnClusterSize() { return 3; }
    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("Hunger",hunger());
        tag.putInt("Coat",coat());
        tag.putInt("Digestion",digestion);
        tag.putInt(KEY,dormant!=0?dormant:wounds());
        if (den!=null) tag.putLong(HOME,den.asLong());
    }
    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.contains("Hunger")) hunger(tag.getInt("Hunger"));
        if (tag.contains("Coat")) coat(tag.getInt("Coat"));
        digestion=Mth.clamp(tag.getInt("Digestion"),0,199);
        den=tag.contains(HOME)?BlockPos.of(tag.getLong(HOME)):null;
        int mask=InfectedAnatomy.clean(tag.getInt(KEY));
        dormant=InfectedAnatomy.enabled()?0:mask;
        wounds(dormant==0?mask:0);
    }

    // Forelegs use the two arm slots. The body axes stay aligned to the animal, not the attacker's camera.
    static InfectedAnatomy.Part zone(CarrionHound h,Vec3 hit) {
        var front=Vec3.directionFromRotation(0,h.yBodyRot);
        var d=hit.subtract(h.position());
        double x=d.dot(new Vec3(front.z,0,-front.x)), depth=d.dot(front);
        if (d.y<.61) {
            if (depth>0) return x>0?LEFT_ARM:RIGHT_ARM;
            return x>0?LEFT_LEG:RIGHT_LEG;
        }
        if (depth>.39 && Math.abs(x)<.36) return d.y>1.07?BRAIN:JAW;
        if (d.y>1.22) return SPINE;
        if (depth<-.13) return GUT;
        if (depth<.16 && d.y<.95) return HEART;
        return x>0?LEFT_LUNG:RIGHT_LUNG;
    }
    static void hit(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof CarrionHound h) || h.level().isClientSide || event.getNewDamage()<=0) return;
        var src=event.getSource();
        if (h.food!=null) h.release();
        if (h.isAlive() && h.getHealth()<=6 && src.getEntity()!=null) h.flee(src.getEntity().position());
        float power=event.getNewDamage();
        if (!InfectedAnatomy.enabled() || power<2 || !Float.isFinite(power)) return;
        if (src.is(DamageTypeTags.IS_EXPLOSION)) {
            h.wounds(InfectedAnatomy.blast(h,src,power,h.wounds()));
            return;
        }
        if (src.is(DamageTypeTags.BYPASSES_ARMOR) || src.getDirectEntity() instanceof Ballistics.Impact b && b.stoppedByPlate) return;
        Vec3 start,delta;
        if (src.getDirectEntity() instanceof Projectile projectile) {
            start=projectile.position(); delta=projectile.getDeltaMovement();
        } else if (src.getDirectEntity() instanceof Player player) {
            start=player.getEyePosition(); delta=player.getLookAngle().scale(player.entityInteractionRange()+1);
        } else return;
        var box=h.getBoundingBox();
        var at=box.contains(start)?start:box.clip(start,start.add(delta)).orElse(null);
        if (at!=null) h.wounds(InfectedAnatomy.advance(h.wounds(),zone(h,at),power,InfectedAnatomy.cutting(src)));
    }

    static boolean raw(ItemStack item) {
        return item.is(Items.BEEF) || item.is(Items.PORKCHOP) || item.is(Items.CHICKEN)
                || item.is(Items.MUTTON) || item.is(Items.RABBIT);
    }
    boolean canBite() {
        return isAlive() && !isRemoved() && !isNoAi() && !isPassenger() && !JAW.destroyed(wounds())
                && !BRAIN.destroyed(wounds()) && !SPINE.destroyed(wounds()) && legsLost()<3;
    }
    private int legsLost() {
        int w=wounds();
        return (LEFT_ARM.destroyed(w)?1:0)+(RIGHT_ARM.destroyed(w)?1:0)
                +(LEFT_LEG.destroyed(w)?1:0)+(RIGHT_LEG.destroyed(w)?1:0);
    }
    private double pace() {
        int w=wounds();
        return (1-.23*legsLost())*(HEART.destroyed(w)?.66:1)
                *(LEFT_LUNG.destroyed(w)?.84:1)*(RIGHT_LUNG.destroyed(w)?.84:1);
    }
    private boolean person(LivingEntity actor) {
        if (!actor.isAlive() || actor.isRemoved() || actor.level()!=level() || FieldRescue.down(actor)
                || actor.isSpectator() || isAlliedTo(actor)) return false;
        return actor instanceof Survivor || actor instanceof Player p && !p.isCreative();
    }
    boolean prey(LivingEntity actor) {
        if (hunger()<HUNT || !person(actor) || distanceToSqr(actor)>20*20 || getHealth()<=6) return false;
        return hunger()>=DESPERATE || level().getEntitiesOfClass(LivingEntity.class,actor.getBoundingBox().inflate(6),
                other->other!=actor && person(other) && other.distanceToSqr(actor)<36).isEmpty();
    }
    boolean owns(Remains r) { return food==r && (state()==HAUL || state()==FEED); }
    void release() {
        if (food instanceof Remains r && r.inJaws(this)) r.dropFrom(this);
        food=null;
        work=chew=blindTicks=0;
        if (getTarget()!=null) setTarget(null);
        getNavigation().stop();
        state(REST);
    }
    private void flee(Vec3 threat) {
        release();
        Vec3 away=position().subtract(threat).multiply(1,0,1).normalize();
        escape=position().add(away.scale(8));
        flight=70;
        state(FLEE);
        playSound(SoundEvents.WOLF_WHINE,.8F,.67F);
    }
    private void moveNear(Vec3 dest,double speed) {
        if (distanceToSqr(dest)<12.25 && Math.abs(dest.y-getY())<.8 && !horizontalCollision
                && FieldOps.clear(level(),position().add(0,.41,0),dest.add(0,.41,0),this)) {
            getNavigation().stop();
            getMoveControl().setWantedPosition(dest.x,dest.y,dest.z,speed*pace());
        } else if (getNavigation().isDone() || tickCount%10==0) {
            getNavigation().moveTo(dest.x,dest.y,dest.z,speed*pace());
        }
    }
    private void face(Entity e) {
        float yaw=(float)Math.toDegrees(Math.atan2(getX()-e.getX(),e.getZ()-getZ()));
        setYRot(Mth.approachDegrees(getYRot(),yaw,24));
        setYBodyRot(getYRot());
        getLookControl().setLookAt(e,32,25);
    }
    private void snack(int amount) {
        hunger(hunger()-amount);
        heal(4);
        playSound(SoundEvents.FOX_EAT,.82F,.56F);
    }
    private void findMeal() {
        if (hunger()<SCAVENGE || food instanceof ItemEntity || food instanceof Remains r && r.inJaws(this)) return;
        var region=getBoundingBox().inflate(13,4,13);
        Entity next=level().getEntitiesOfClass(ItemEntity.class,region,i->i.isAlive() && raw(i.getItem())
                && distanceToSqr(i)<144 && hasLineOfSight(i)).stream()
                .min(Comparator.comparingDouble(i->distanceToSqr(i))).orElse(null);
        if (next==null && food==null && FieldRescue.enabled()) {
            next=level().getEntitiesOfClass(Remains.class,region,r->r.carrion() && hasLineOfSight(r)
                    && (r.rival()==null || hunger()>=HUNT)).stream()
                    .min(Comparator.comparingDouble(r->distanceToSqr(r))).orElse(null);
        }
        if (next!=null && next!=food) {
            release(); food=next; state(TRACK);
        }
    }
    private void forage() {
        if (food.isRemoved() || ++work>500 || food.level()!=level() || distanceToSqr(food)>400) {
            release(); waitTicks=24; return;
        }
        if (food instanceof Remains r && r.inJaws(this)) {
            if (state()==HAUL) {
                Vec3 home=Vec3.atBottomCenterOf(den);
                if (distanceToSqr(home)>1.7 && work<420) { moveNear(home,.76); return; }
                getNavigation().stop();
                state(FEED);
            }
            face(r);
            if (++chew%13==1) playSound(SoundEvents.FOX_EAT,.61F,.67F);
            if (chew>=52) {
                for (var other:level().getEntitiesOfClass(CarrionHound.class,getBoundingBox().inflate(4),
                        d->d!=this && d.canBite() && d.hunger()>=SCAVENGE && d.food==null && d.hasLineOfSight(this))) {
                    other.snack(45);
                    other.release();
                }
                snack(80);
                release(); r.discard(); waitTicks=44;
            }
            return;
        }
        if (food instanceof Remains r && !r.carrion() || food instanceof ItemEntity i && !raw(i.getItem())) {
            release(); return;
        }
        double range=food instanceof Remains?3.24:1.96;
        if (distanceToSqr(food)>range || !hasLineOfSight(food)) {
            moveNear(food.position(),1.04); return;
        }
        getNavigation().stop();
        face(food);
        if (food instanceof ItemEntity item) {
            state(FEED);
            if (item.hasPickUpDelay() || ++chew<24) return;
            var stack=item.getItem().copy();
            stack.shrink(1);
            if (stack.isEmpty()) item.discard(); else item.setItem(stack);
            snack(75); release(); waitTicks=48;
        } else if (food instanceof Remains body) {
            if (body.rival()!=null) {
                var rival=body.rival();
                if (hunger()<HUNT || !rival.isAlive()) { release(); return; }
                if (distanceToSqr(rival)>3.61 || !hasLineOfSight(rival)) { moveNear(rival.position(),1.05); return; }
                face(rival);
                state(SNARL);
                if (++chew>=16 && biteCooldown==0) {
                    doHurtTarget(rival);
                    biteCooldown=30; chew=0;
                }
                return;
            }
            state(FEED);
            if (++chew>=12 && body.take(this)) {
                state(HAUL); work=chew=0;
            }
        }
    }

    private void hunt() {
        var prey=getTarget();
        if (prey==null) {
            if (tickCount%10!=0 || hunger()<HUNT) return;
            // Prefer a packmate's quarry only when this hound can also see and hunt it.
            var box=getBoundingBox().inflate(16,5,16);
            for (var other:level().getEntitiesOfClass(CarrionHound.class,box,d->d!=this && d.getTarget()!=null)) {
                if (prey(other.getTarget()) && hasLineOfSight(other.getTarget())) { prey=other.getTarget(); break; }
            }
            if (prey==null) prey=level().getEntitiesOfClass(LivingEntity.class,box,
                    e->prey(e) && hasLineOfSight(e)).stream().min(Comparator.comparingDouble(e->distanceToSqr(e))).orElse(null);
            if (prey==null) return;
            setTarget(prey);
            if (getTarget()!=prey) return;
            getNavigation().stop();
            state(SNARL); work=0;
            playSound(SoundEvents.WOLF_GROWL,1.05F,.61F);
        }
        if (!person(prey) || hunger()<HUNT || getHealth()<=6 || distanceToSqr(prey)>400
                || tickCount%8==0 && !prey(prey) || ++work>260) {
            release(); waitTicks=26; return;
        }
        if (!hasLineOfSight(prey)) {
            if (++blindTicks>16) release();
            return;
        }
        blindTicks=0;
        if (work<24) { face(prey); return; }
        if (biteCooldown>22) { state(BITE); face(prey); return; }
        state(CHASE);
        if (distanceToSqr(prey)<=3.24) {
            getNavigation().stop();
            face(prey);
            if (biteCooldown==0) {
                state(BITE);
                biteCooldown=28;
                doHurtTarget(prey);
            }
            return;
        }
        Vec3 aim=prey.position();
        if (distanceToSqr(prey)>16 && !level().getEntitiesOfClass(CarrionHound.class,getBoundingBox().inflate(9),
                d->d.getId()<getId() && d.getTarget()==getTarget()).isEmpty()) {
            Vec3 toward=aim.subtract(position()).multiply(1,0,1).normalize();
            aim=aim.add(new Vec3(toward.z,0,-toward.x).scale(getId()%2==0?2.1:-2.1));
        }
        moveNear(aim,hunger()>=DESPERATE?1.33:1.16);
    }

    @Override public void tick() {
        super.tick();
        if (level().isClientSide || !isAlive()) return;
        if (den==null) den=blockPosition().immutable();
        if (isNoAi() || isPassenger()) { if (food!=null || getTarget()!=null) release(); return; }
        if (++digestion>=200) {
            digestion=0;
            if (hunger()>=100) hurt(damageSources().starve(),1);
            else hunger(hunger()+(GUT.destroyed(wounds())?2:1));
        }
        if (!canBite()) {
            if (food!=null || getTarget()!=null) release();
            getNavigation().stop();
            return;
        }
        if (biteCooldown>0) biteCooldown--;
        if (flight>0) {
            if (--flight==0 || distanceToSqr(escape)<1.44) { flight=0; release(); waitTicks=36; }
            else moveNear(escape,1.35);
            return;
        }
        if (waitTicks>0) { waitTicks--; return; }
        if (tickCount%8==0) findMeal();
        if (food!=null) { forage(); return; }
        hunt();
        if (getTarget()==null && tickCount%60==0) {
            var home=Vec3.atBottomCenterOf(den);
            if (distanceToSqr(home)>49 && distanceToSqr(home)<1024) moveNear(home,.8);
            else if (hunger()>=SCAVENGE && random.nextFloat()<.42F) {
                var dest=net.minecraft.world.entity.ai.util.LandRandomPos.getPos(this,5,2);
                if (dest!=null) moveNear(dest,.63);
            }
        }
    }
}
