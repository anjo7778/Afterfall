package dev.afterfall;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

/** A bit per severed part. Local X points to the plant's left, Y up, Z out of the flower. */
final class BloomAnatomy {
    static final int PETAL=0, SAC=8, VINE=11, ROOT=14, HEART=24, STALK=25, COUNT=26;
    static final int MASK=(1<<COUNT)-1;
    static boolean lost(int mask,int part) { return (mask & (1<<part))!=0; }
    static int pods(int mask) {
        int disabled=(mask>>SAC | mask>>VINE)&7;
        return 3-Integer.bitCount(disabled);
    }
    static Vec3 pod(int i,float open) {
        double x=i==0?11.1:i==1?9:7.8;
        return new Vec3((i==0?1:-1)*(x+2.21*open),i==0?21.69:i==1?17.53:24.37,
                i==0?1.8:i==1?4:-4.53).scale(1/16.0);
    }
    static Vec3 elbow(int i) {
        var p=pod(i,0);
        return new Vec3(p.x+(i==0?-1:1)/16.0,.875,p.z*.66);
    }
    static double height(float fraction) { return 1.75-.144*(1-fraction); }
    static Vec3 localCenter(int part,float open,float fraction) {
        if (part==HEART) return new Vec3(0,height(fraction),.38);
        if (part==STALK) return new Vec3(0,.88,.21);
        if (part>=ROOT) {
            double rad=(part-ROOT)*Math.PI/5;
            return new Vec3(-.63*Math.sin(rad),.18,.63*Math.cos(rad));
        }
        if (part>=VINE) return elbow(part-VINE);
        if (part>=SAC) return pod(part-SAC,open);
        double angle=part*Math.PI/4+.079;
        return new Vec3(.54*Math.sin(angle),height(fraction)+.54*Math.cos(angle),.29);
    }
    static Vec3 left(Vec3 front) { return new Vec3(front.z,0,-front.x); }
    static Vec3 toWorld(Bloom b,Vec3 pos) {
        var front=Vec3.directionFromRotation(0,b.yBodyRot);
        return b.position().add(left(front).scale(pos.x)).add(0,pos.y,0).add(front.scale(pos.z));
    }
    private static Vec3 local(Vec3 v,Vec3 front) {
        return new Vec3(v.dot(left(front)),v.y,v.dot(front));
    }
    // Test the ray against the visible organs, not just its first contact with the mob box.
    // A sphere at the elbow and several along the shoot cover its bending shaft.
    private static final class Ray {
        final Vec3 start,dir;
        double best=Double.POSITIVE_INFINITY;
        int part=STALK;
        Ray(Vec3 start,Vec3 dir) { this.start=start; this.dir=dir.normalize(); }
        void sphere(int id,Vec3 center,double radius) {
            Vec3 delta=center.subtract(start);
            double t=delta.dot(dir);
            double d=radius*radius-delta.lengthSqr()+t*t;
            if (d<0 || t+Math.sqrt(d)<0) return;
            double entry=Math.max(0,t-Math.sqrt(d));
            if (entry<best) { best=entry;part=id; }
        }
    }
    static int trace(Bloom b,Vec3 origin,Vec3 path) {
        var front=Vec3.directionFromRotation(0,b.yBodyRot);
        Ray ray=new Ray(local(origin.subtract(b.position()),front),local(path,front));
        int w=b.wounds();
        float open=b.opening(0), hp=b.getHealth()/b.getMaxHealth();
        // The heart sits behind the teeth. A rear shot must hit the back of the crown.
        if (b.exposed() && ray.dir.z<-.25 && ray.start.z>.28)
            ray.sphere(HEART,localCenter(HEART,open,hp),.225);
        if (ray.part==HEART) return HEART;
        for(int i=0;i<3;i++) if (!lost(w,VINE+i)) {
            Vec3 pod=pod(i,open),joint=elbow(i);
            if (!lost(w,SAC+i)) ray.sphere(SAC+i,pod,i==0?.217:.185);
            for (int k=0;k<4;k++) {
                ray.sphere(VINE+i,joint.lerp(pod,.21*k),.093);
                ray.sphere(VINE+i,joint.lerp(new Vec3(i==0?.2:-.2,.53,-.06),.21*k),.1);
            }
        }
        for(int i=0;i<10;i++) if (!lost(w,ROOT+i)) {
            var p=localCenter(ROOT+i,open,hp);
            ray.sphere(ROOT+i,p,.215);
            ray.sphere(ROOT+i,p.multiply(.68,1.72,.68),.17);
        }
        for(int i=0;i<8;i++) if (!lost(w,i)) {
            double a=i*Math.PI/4+.079;
            for(int k=0;k<3;k++) {
                double r=.36+k*(.113+.093*open);
                ray.sphere(i,new Vec3(r*Math.sin(a),height(hp)+r*Math.cos(a),.24+k*.113*(1-open)),.187);
            }
        }
        ray.sphere(STALK,new Vec3(0,.85,0),.34);
        ray.sphere(STALK,new Vec3(0,height(hp),-.11),.39);
        return ray.part;
    }

    static void hit(LivingDamageEvent.Post e) {
        if (!(e.getEntity() instanceof Bloom b) || b.level().isClientSide || b.isRemoved()) return;
        float power=e.getNewDamage();
        if (!Float.isFinite(power) || power<=0) return;
        var damage=e.getSource();
        if (damage.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return;
        boolean blast=damage.is(DamageTypeTags.IS_EXPLOSION);
        var direct=damage.getDirectEntity();
        if (!blast && !(direct instanceof LivingEntity || direct instanceof Projectile)) return;
        int w=b.wounds(),next=w;
        if (blast && power>=4) {
            int i=b.getRandom().nextInt(8);
            next|=1<<i;
            if (power>=8) next|=(1<<STALK)|(1<<(SAC+i%3))|(1<<((i+1)%8));
            if (power>=13) next|=(1<<(VINE+(i+1)%3))|(1<<(ROOT+i));
        } else if (power>=2 && InfectedAnatomy.cutting(damage)) {
            Vec3 from,path;
            if (direct instanceof Projectile shot) {
                from=shot.position(); path=shot.getDeltaMovement();
            } else if (direct instanceof Player p) {
                from=p.getEyePosition(); path=p.getLookAngle().scale(p.entityInteractionRange()+1);
            } else return;
            if (path.lengthSqr()>1e-8 && (b.getBoundingBox().contains(from)
                    || b.getBoundingBox().clip(from,from.add(path)).isPresent()))
                next|=1<<trace(b,from,path);
        }
        if (next!=w) {
            b.wounds(next);
            b.playSound(lost(next^w,HEART)?SoundEvents.SLIME_BLOCK_BREAK:SoundEvents.WET_GRASS_BREAK,1.1F,.62F);
        }
        // Post runs after actual health loss but before LivingEntity decides whether to die.
        // Bypass kills, environmental damage and a hit destroying the heart always keep their result.
        boolean saved=b.getHealth()<=0 && b.regenerates();
        if (saved) b.setHealth(1);
        b.struck();
        if (damage.getEntity() instanceof ServerPlayer p) {
            String key=lost(next^w,HEART)?"heart":saved?"regrowing":pods(next)<pods(w)?"sac":null;
            if (key!=null) p.displayClientMessage(Component.translatable("message.afterfall.bloom."+key,pods(next)),true);
        }
    }
}
