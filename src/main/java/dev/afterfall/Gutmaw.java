package dev.afterfall;

import java.util.Comparator;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import static dev.afterfall.GutmawAnatomy.*;

/** A rooted trap. A grab never changes the victim's mount, AI, gravity or saved data. */
final class Gutmaw extends Monster {
    static final int IDLE=0, WARN=1, LASH=2, REEL=3, BITE=4, REST=5, DIGEST=6, GULP=7, INSIDE=8;
    static final int HOLD=60;
    static final int CHEW_ONLY=0, LOW=1, UPRIGHT=2;
    static final int LOW_TICKS=32, UPRIGHT_TICKS=44;
    static final int WARNING=24, STRIKE=8, MEAL=120, RECOVER=64;
    static final double RANGE=5.5;
    private static final EntityDataAccessor<Integer> MODE=integer(), CUTS=integer(), TARGET=integer();
    private static final EntityDataAccessor<Long> START=SynchedEntityData.defineId(Gutmaw.class,EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Float> DEPTH=scalar(), ELEVATION=scalar(),
            RELEASE_Y=scalar(), RELEASE_Z=scalar(), RELEASE_TILT=scalar(), RELEASE_GAP=scalar();
    private static final EntityDataAccessor<Integer> GRIP=integer();
    private static EntityDataAccessor<Integer> integer() {
        return SynchedEntityData.defineId(Gutmaw.class,EntityDataSerializers.INT);
    }
    private static EntityDataAccessor<Float> scalar() {
        return SynchedEntityData.defineId(Gutmaw.class,EntityDataSerializers.FLOAT);
    }
    private LivingEntity prey;
    private Vec3 mark;
    private float facing;
    private int struggle;
    private boolean biting;
    int lastClientWounds=-1;
    Gutmaw(EntityType<? extends Gutmaw> type,Level level) { super(type,level); }
    @Override protected void defineSynchedData(SynchedEntityData.Builder b) {
        super.defineSynchedData(b);
        b.define(MODE,IDLE); b.define(CUTS,0); b.define(TARGET,0); b.define(START,0L);
        b.define(DEPTH,0F); b.define(ELEVATION,0F);
        b.define(GRIP,CHEW_ONLY);
        b.define(RELEASE_Y,(float)HINGE.y); b.define(RELEASE_Z,(float)HINGE.z);
        b.define(RELEASE_TILT,.055F); b.define(RELEASE_GAP,.22F);
    }
    @Override public boolean isPushable() { return false; }
    @Override protected SoundEvent getHurtSound(DamageSource s) { return SoundEvents.WET_GRASS_BREAK; }
    @Override protected SoundEvent getDeathSound() { return SoundEvents.SLIME_BLOCK_BREAK; }
    @Override protected void tickDeath() {
        if (deathTime<239) deathTime++;
        else super.tickDeath();
    }
    int mode() { return entityData.get(MODE); }
    int elapsed() { return (int)(level().getGameTime()-entityData.get(START)); }
    int wounds() { return entityData.get(CUTS); }
    int captive() { return holding()?entityData.get(TARGET):0; }
    boolean holding() { return mode()==REEL || mode()==BITE || mode()==GULP || mode()==INSIDE; }
    static boolean person(LivingEntity e) { return e instanceof Player || e instanceof Survivor; }
    static int gripFor(LivingEntity victim) {
        if (person(victim) && !victim.isBaby() && victim.getBbWidth()<=.85F
                && victim.getBbHeight()<=2.05F && ColonyPlant.prey(victim)) return UPRIGHT;
        if (!(victim instanceof Infected z) || z.strain().heavy() || z.getBbWidth()>.76F)
            return CHEW_ONLY;
        if (z.crawling()) return z.getBbHeight()<=1.05F?LOW:CHEW_ONLY;
        return (z.strain()==Strain.WALKER || z.strain()==Strain.FRESH)
                && !z.isBaby() && z.getBbHeight()<=2.05F?UPRIGHT:CHEW_ONLY;
    }
    private int swallowTicks() {
        return entityData.get(GRIP)==UPRIGHT?UPRIGHT_TICKS:LOW_TICKS;
    }
    Head head(float partial) {
        float t=Math.max(0,elapsed()+partial);
        Head rest=stroke(mode(),t,entityData.get(DEPTH),entityData.get(ELEVATION),entityData.get(GRIP));
        if (mode()==REST || mode()==DIGEST || mode()==INSIDE) {
            Head start=new Head(new Vec3(0,entityData.get(RELEASE_Y),entityData.get(RELEASE_Z)),entityData.get(RELEASE_TILT));
            return start.towards(rest,ease(t/14));
        }
        return rest;
    }
    boolean lost(int part) { return (wounds() & (1<<part))!=0; }
    boolean canBite() { return isAlive() && (wounds()&DISABLING)==0; }
    double reach() { return lost(TONGUE)?1.75:RANGE; }
    int biteDamage() { return 4-Integer.bitCount(wounds()&GLANDS); }
    boolean consuming(LivingEntity actor) {
        return biting && prey==actor && actor instanceof Mob && !(actor instanceof Survivor);
    }
    private void phase(int mode) {
        entityData.set(MODE,mode);
        entityData.set(START,level().getGameTime());
    }
    private static void tell(LivingEntity victim,String message) {
        if (victim instanceof ServerPlayer p)
            p.displayClientMessage(Component.translatable("message.afterfall.gutmaw."+message),true);
    }
    private void rememberHead() {
        Head last=head(0);
        entityData.set(RELEASE_Y,(float)last.pivot().y);
        entityData.set(RELEASE_Z,(float)last.pivot().z);
        entityData.set(RELEASE_TILT,last.tilt());
        entityData.set(RELEASE_GAP,openness(0));
    }
    private void release(int next) {
        rememberHead();
        if (prey instanceof Infected z && mode()==GULP) z.mawGrip(0);
        if (mode()==INSIDE && prey!=null && prey.isAlive() && !prey.isRemoved()
                && prey.level()==level() && (prey instanceof Survivor || FieldRescue.down(prey)) && distanceToSqr(prey)<3) {
            // Move survivors and downed players clear even when their AI or movement is suspended.
            Vec3 exit=Vec3.directionFromRotation(0,yBodyRot).scale(1.18);
            prey.move(MoverType.SELF,exit);
            if (prey instanceof ServerPlayer p) p.connection.teleport(p.getX(),p.getY(),p.getZ(),p.getYRot(),p.getXRot());
        }
        if (holding() && prey!=null && prey.isAlive() && !prey.isRemoved() && !FieldRescue.down(prey)) {
            tell(prey,"free");
            if (prey.level()==level() && prey.distanceToSqr(this)<3 && ColonyPlant.prey(prey)
                    && !(mode()==INSIDE && prey instanceof Survivor)) {
                Vec3 away=Vec3.directionFromRotation(0,yBodyRot).scale(mode()==INSIDE?.64:.39);
                prey.setDeltaMovement(away.x,.14,away.z);
                prey.hurtMarked=true;
            }
        }
        prey=null; mark=null; struggle=0;
        entityData.set(TARGET,0);
        phase(next);
    }
    void injure(int mask) {
        int added=mask&~wounds();
        entityData.set(CUTS,mask&MASK);
        if (lost(HEART)) setHealth(0);
        if (!canBite() || (added & (1<<TONGUE))!=0 && prey!=null) release(REST);
    }
    @Override public void die(DamageSource src) {
        if (!level().isClientSide && prey!=null) release(REST);
        super.die(src);
    }
    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("afterfall:GutmawWounds",wounds());
        // Unloading always releases a living target. Preserve the delay before another attack.
        if (mode()==DIGEST) tag.putInt("afterfall:Digest",Math.max(1,MEAL-elapsed()));
        else if (mode()!=IDLE) tag.putInt("afterfall:MawRest",mode()==REST?Math.max(1,RECOVER-elapsed()):RECOVER);
    }
    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        entityData.set(CUTS,tag.getInt("afterfall:GutmawWounds")&MASK);
        int meal=Mth.clamp(tag.getInt("afterfall:Digest"),0,MEAL);
        int rest=Mth.clamp(tag.getInt("afterfall:MawRest"),0,RECOVER);
        release(meal>0?DIGEST:rest>0?REST:IDLE);
        if (meal>0 || rest>0) entityData.set(START,level().getGameTime()-(meal>0?MEAL-meal:RECOVER-rest));
    }
    // Clamp shut on the same ticks that chew() applies damage, then slowly wind back.
    static float biteGap(float t) {
        float since=(t+4)%20;
        if (t<12) return 1;
        float f=Mth.clamp(Math.min((since-1)/10,(20-since)/4),0,1);
        return .055F+.945F*f*f*(3-2*f);
    }
    float openness(float partial) {
        float t=Math.max(0,elapsed()+partial);
        return switch(mode()) {
            case WARN -> .22F+.78F*Mth.clamp(t/17,0,1);
            case LASH,REEL -> 1;
            case GULP -> {
                float gap=entityData.get(GRIP)==UPRIGHT?1+.18F*ease(t/9):1;
                yield Mth.lerp(ease((t-swallowTicks()+6)/6),gap,.045F);
            }
            case BITE -> biteGap(t);
            case DIGEST,INSIDE -> .045F;
            case REST -> Mth.lerp(ease(t/16),entityData.get(RELEASE_GAP),canBite()?.22F:.58F);
            default -> canBite()?.22F:.58F;
        };
    }
    static Vec3 chest(LivingEntity e) { return e.position().add(0,e.getBbHeight()*.54,0); }
    private Vec3 mouth() { return world(this,head(0).move(THROAT)); }
    private boolean visible(LivingEntity e) {
        return FieldOps.clear(level(),mouth(),chest(e),this)
                && FieldOps.clear(level(),position().add(0,.36,0),e.position().add(0,.36,0),this);
    }
    private boolean edible(LivingEntity e) {
        return e.level()==level() && ColonyPlant.prey(e) && !e.isPassenger() && !e.isVehicle()
                && e.getBbWidth()<=1.42 && e.getBbHeight()<=2.18 && Math.abs(e.getY()-getY())<=1.15;
    }
    private boolean taken(LivingEntity e) {
        return !level().getEntitiesOfClass(Gutmaw.class,e.getBoundingBox().inflate(RANGE+1),
                m->m!=this && m.isAlive() && m.captive()==e.getId()).isEmpty();
    }
    private void face() {
        setYRot(facing);setYBodyRot(facing);setYHeadRot(facing);
    }
    private void sense() {
        double r=reach();
        prey=level().getEntitiesOfClass(LivingEntity.class,getBoundingBox().inflate(r),
                e->edible(e) && distanceToSqr(e)<=r*r && visible(e) && !taken(e)).stream()
                .min(Comparator.comparingDouble(e->distanceToSqr(e))).orElse(null);
        if (prey==null) return;
        mark=chest(prey);
        Vec3 v=mark.subtract(position());
        facing=(float)Math.toDegrees(Math.atan2(-v.x,v.z));
        face();
        entityData.set(DEPTH,(float)v.horizontalDistance());
        entityData.set(ELEVATION,(float)v.y);
        entityData.set(GRIP,lost(TONGUE)?CHEW_ONLY:gripFor(prey));
        entityData.set(TARGET,prey.getId());
        phase(WARN);
        tell(prey,"warn");
        playSound(SoundEvents.SNIFFER_SNIFFING,1.55F,.67F);
    }
    // Position in plant-local blocks, shared between client rendering and the tongue hit test.
    Vec3 tip(float partial) {
        Vec3 folded=head(partial).move(FOLDED);
        if (mode()==INSIDE) return head(partial).move(THROAT);
        if (mode()==LASH) {
            float f=Mth.clamp((elapsed()+partial)/STRIKE,0,1);
            return folded.lerp(new Vec3(0,entityData.get(ELEVATION),entityData.get(DEPTH)),1-(1-f)*(1-f));
        }
        if (holding() && level().getEntity(captive()) instanceof LivingEntity e) {
            var d=e.getPosition(partial).add(0,e.getBbHeight()*.54,0).subtract(position());
            return BloomAnatomy.local(d,Vec3.directionFromRotation(0,yBodyRot));
        }
        return folded;
    }
    private void seize() {
        if (mark.distanceToSqr(chest(prey))>.95*.95 || distanceToSqr(prey)>reach()*reach() || taken(prey)) {
            release(REST);return;
        }
        phase(REEL);
        tell(prey,"grip");
        playSound(SoundEvents.SLIME_BLOCK_HIT,1.4F,.62F);
    }
    private void pull() {
        boolean lift=entityData.get(GRIP)!=CHEW_ONLY && entityData.get(GRIP)==gripFor(prey);
        Vec3 anchor=position().add(Vec3.directionFromRotation(0,facing).scale(lift?2.0:1.16));
        Vec3 diff=anchor.subtract(prey.position()).multiply(1,0,1);
        if (diff.lengthSqr()>.0025) {
            Vec3 motion=diff.normalize().scale(Math.min(.177,diff.length()));
            if (prey instanceof Player) {
                prey.setDeltaMovement(motion.x,prey.getDeltaMovement().y,motion.z);
                prey.hurtMarked=true;
            } else prey.move(MoverType.SELF,motion);
        }
        if (mode()==REEL) {
            if (lift && diff.lengthSqr()<.042) {
                if (prey instanceof Infected z) z.mawGrip(getId());
                phase(GULP);
            } else if (!lift && diff.lengthSqr()<.20) {
                entityData.set(GRIP,CHEW_ONLY);
                phase(BITE);
            }
            else if (elapsed()>39) release(REST);
        }
    }
    // Revalidate the live victim throughout the lift. A change of posture breaks the hold.
    private void swallow() {
        int grip=entityData.get(GRIP);
        if (grip==CHEW_ONLY || gripFor(prey)!=grip || lost(TONGUE) || prey.isPassenger() || prey.isVehicle() ||
                !ColonyPlant.prey(prey) || prey.level()!=level() || !visible(prey)) {
            release(REST); return;
        }
        int t=elapsed();
        Vec3 point=head(0).move(gripPoint(grip,t));
        Vec3 travel=world(this,point).subtract(chest(prey));
        if (!guide(travel)) { release(REST);return; }
        if (t==12) playSound(SoundEvents.FROG_TONGUE,1.24F,.61F);
        if (t>=swallowTicks()) {
            if (person(prey)) {
                rememberHead();
                phase(INSIDE);
                tell(prey,"inside");
                playSound(SoundEvents.FOX_EAT,1.2F,.53F);
                return;
            }
            bite(biteDamage()*6);
            if (mode()==GULP) release(REST);
        }
    }
    // During the lift, players keep control of their view and use normal velocity updates.
    private boolean guide(Vec3 travel) {
        if (travel.lengthSqr()>.85*.85) return false;
        Vec3 step=travel.scale(Math.min(1,.30/Math.max(.001,travel.length())));
        if (prey instanceof Player) {
            prey.setDeltaMovement(step.scale(.72));
            prey.hurtMarked=true;
        } else {
            prey.setDeltaMovement(Vec3.ZERO);
            Vec3 before=prey.position();
            prey.move(MoverType.SELF,step);
            prey.setYRot(facing+180);prey.setYBodyRot(facing+180);prey.setYHeadRot(facing+180);
            if (prey.position().distanceToSqr(before.add(travel))>.32*.32) return false;
        }
        return true;
    }
    private void contain() {
        if (!person(prey) || !ColonyPlant.prey(prey) || prey.level()!=level() || prey.isPassenger()
                || prey.isVehicle() || !visible(prey)) { release(REST);return; }
        int t=elapsed();
        Vec3 start=head(0).move(gripPoint(UPRIGHT,UPRIGHT_TICKS));
        Vec3 point=start.lerp(new Vec3(0,1.04,.53),ease(t/17F));
        if (!guide(world(this,point).subtract(chest(prey)))) { release(REST);return; }
        if (t>0 && t%20==0) bite(biteDamage());
        if (mode()==INSIDE && t>=HOLD) release(REST);
    }
    private void chew() {
        int t=elapsed();
        if (t>65) { release(REST);return; }
        if (t!=16 && t!=36 && t!=56) return;
        if (distanceToSqr(prey)>2.2*2.2) { release(REST);return; }
        bite(biteDamage());
    }
    private void bite(int power) {
        playSound(SoundEvents.FOX_EAT,1.27F,.52F);
        LivingEntity victim=prey;
        boolean hit;
        biting=true;
        try { hit=victim.hurt(damageSources().mobAttack(this),power); }
        finally { biting=false; }
        if (prey!=victim) return;
        if (!victim.isAlive() || FieldRescue.down(victim)) {
            if (hit && !victim.isAlive() && victim instanceof Mob && !(victim instanceof Survivor)) {
                victim.setInvisible(true);
                release(DIGEST);
            } else release(REST);
        }
    }
    @Override public void tick() {
        super.tick();
        if (!(level() instanceof ServerLevel server) || !isAlive()) return;
        if (mode()==DIGEST) {
            if (elapsed()>=MEAL) { if (!lost(GUT)) heal(4); phase(IDLE); }
            else if (elapsed()%10==0) server.sendParticles(ParticleTypes.COMPOSTER,getX(),getY()+1.73,getZ(),5,.43,.34,.43,.04);
            return;
        }
        if (mode()==REST) { if (elapsed()>=RECOVER) phase(IDLE);return; }
        if (isNoAi() || !canBite()) { if (prey!=null) release(REST);return; }
        if (mode()==IDLE) { if (tickCount%5==0) sense(); return; }
        if (holding()) {
            struggle=prey instanceof Player && prey.isShiftKeyDown()?struggle+1:0;
            if (struggle>=12) { release(REST);return; }
        }
        if (mode()==INSIDE) { face();contain();return; }
        if (mode()==GULP) { face();swallow();return; }
        if (prey==null || !edible(prey) || distanceToSqr(prey)>36 || !visible(prey)) { release(REST);return; }
        face();
        if (mode()==WARN) {
            if (elapsed()>=WARNING) {
                phase(LASH);
                playSound(SoundEvents.FROG_TONGUE,1.54F,.76F);
            } else if (elapsed()%7==0) server.sendParticles(ParticleTypes.CRIMSON_SPORE,
                    mark.x,mark.y-.41,mark.z,10,.34,.27,.34,.04);
        } else if (mode()==LASH) {
            if (elapsed()>=STRIKE) seize();
        } else {
            pull();
            if (mode()==BITE) chew();
        }
    }
}
