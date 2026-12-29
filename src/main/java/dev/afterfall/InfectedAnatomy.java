package dev.afterfall;

import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

import static dev.afterfall.InfectedAnatomy.Part.*;

/** Server-owned anatomy. One synchronized integer, with stable two-bit slots in v1. */
final class InfectedAnatomy {
    private InfectedAnatomy() {}

    enum Part {
        BRAIN(0), JAW(1), LEFT_LUNG(2), RIGHT_LUNG(3), HEART(4), GUT(5), SPINE(6),
        LEFT_ARM(7), RIGHT_ARM(8), LEFT_LEG(9), RIGHT_LEG(10);
        private final int shift;

        Part(int slot) { shift = slot * 2; }
        int stage(int state) { return (state >>> shift) & 3; }
        boolean hurt(int state) { return stage(state) != 0; }
        boolean destroyed(int state) { return stage(state) == 2; }
        boolean limb() { return this == LEFT_ARM || this == RIGHT_ARM || this == LEFT_LEG || this == RIGHT_LEG; }
        int set(int state, int severity) { return (state & ~(3 << shift)) | (severity << shift); }
    }

    static boolean enabled() {
        return AfterfallConfig.ALPHA1_OUTBREAK.get() && AfterfallConfig.INFECTED_ANATOMY.get();
    }

    static int clean(int saved) {
        int state = 0;
        for (Part part : Part.values()) {
            int stage = part.stage(saved);
            if (stage == 1 || stage == 2) state = part.set(state, stage);
        }
        return state;
    }

    static int arms(int state) {
        return (LEFT_ARM.destroyed(state) ? 0 : 1) + (RIGHT_ARM.destroyed(state) ? 0 : 1);
    }

    static boolean collapse(int state) {
        return LEFT_LEG.destroyed(state) || RIGHT_LEG.destroyed(state) || SPINE.destroyed(state);
    }

    static boolean canScream(int state) {
        return !JAW.destroyed(state) && !LEFT_LUNG.destroyed(state) && !RIGHT_LUNG.destroyed(state);
    }

    // Use body-relative positions inside the existing entity bounds. Never guess a limb for a missed ray.
    static Part locate(Infected target, Vec3 hit, Vec3 towardSource) {
        Vec3 front = Vec3.directionFromRotation(0, target.yBodyRot);
        Vec3 left = new Vec3(front.z, 0, -front.x);
        Vec3 offset = hit.subtract(target.position());
        double x = offset.dot(left) / target.getBbWidth();
        double y = offset.y / target.getBbHeight();
        boolean back = front.dot(towardSource) < 0;
        if (target.crawling()) {
            double depth = offset.dot(front) / target.getBbWidth();
            if (Math.abs(x) > .31 && depth > -.12) return x > 0 ? LEFT_ARM : RIGHT_ARM;
            if (depth < -.18) return x > 0 ? LEFT_LEG : RIGHT_LEG;
            if (depth > .22) return y >= .56 ? BRAIN : JAW;
            return Math.abs(x) < .11 ? SPINE : x > 0 ? LEFT_LUNG : RIGHT_LUNG;
        }
        if (y >= .73) return !back && y < .822 ? JAW : BRAIN;
        if (y < .39) return x > 0 ? LEFT_LEG : RIGHT_LEG;
        if (Math.abs(x) >= .26 && y >= .60) return x > 0 ? LEFT_ARM : RIGHT_ARM;
        if (back && Math.abs(x) < .13) return SPINE;
        if (y < .535) return GUT;
        if (x >= -.07 && x <= .115 && y < .655) return HEART;
        return x > 0 ? LEFT_LUNG : RIGHT_LUNG;
    }

    static Part part(Infected target, DamageSource source) {
        if (source.is(DamageTypeTags.BYPASSES_ARMOR) || source.is(DamageTypeTags.IS_EXPLOSION)) return null;
        if (source.getDirectEntity() instanceof Ballistics.Impact impact && impact.stoppedByPlate) return null;
        Vec3 start, delta;
        if (source.getDirectEntity() instanceof Projectile projectile) {
            start = projectile.position();
            delta = projectile.getDeltaMovement();
        } else if (source.getDirectEntity() instanceof Player player) {
            start = player.getEyePosition();
            delta = player.getLookAngle().scale(player.entityInteractionRange() + 1);
        } else return null;
        var bounds = target.getBoundingBox();
        Vec3 hit = bounds.clip(start, start.add(delta)).orElse(bounds.contains(start) ? start : null);
        return hit == null ? null : locate(target, hit, delta.scale(-1));
    }

    static boolean head(Infected target, DamageSource source) {
        Part part = part(target, source);
        return part == BRAIN || part == JAW;
    }

    static boolean cutting(DamageSource source) {
        if (source.getDirectEntity() instanceof Projectile) return true;
        if (!(source.getDirectEntity() instanceof Player player)) return false;
        var weapon = player.getMainHandItem().getItem();
        return weapon instanceof SwordItem || weapon instanceof AxeItem;
    }

    // Use the final explosion damage including falloff and armor. Some blasts have no source entity.
    static int blast(net.minecraft.world.entity.LivingEntity mob, DamageSource source, float damage, int state) {
        if (damage < 8 || !Float.isFinite(damage)) return state;
        Vec3 origin = source.getSourcePosition();
        Vec3 left = Vec3.directionFromRotation(0, mob.yBodyRot-90);
        boolean nearLeft = origin == null ? (mob.getId() & 1) == 0
                : origin.subtract(mob.position()).dot(left) > 0;
        var arm = nearLeft ? LEFT_ARM : RIGHT_ARM;
        var leg = nearLeft ? LEFT_LEG : RIGHT_LEG;
        boolean low = origin == null || origin.y < mob.getY()+mob.getBbHeight()*.45;
        int result = (low ? leg : arm).set(state, 2);
        if (damage >= 13) result = (low ? arm : leg).set(result, 2);
        if (damage >= 16) result = GUT.set(result, 2);
        if (damage >= 22) result = (nearLeft ? RIGHT_LEG : LEFT_LEG).set(result, 2);
        return result;
    }

    static int advance(int state, Part part, float damage, boolean cutting) {
        if (part == null || part.destroyed(state) || !Float.isFinite(damage) || damage < 2) return state;
        boolean severe = damage >= (part.limb() ? 3.5F : part == BRAIN ? 10F : 6F)
                || part.hurt(state) && damage >= (part == BRAIN ? 5F : 2.5F);
        if (part.limb() && !cutting) severe = false;
        return part.set(state, severe ? 2 : 1);
    }

    // LOWEST follows ArmorRig. Let the normal damage pipeline handle absorption, death and drops.
    static void adjust(LivingDamageEvent.Pre event) {
        if (!(event.getEntity() instanceof Infected mob) || mob.level().isClientSide || !enabled()) return;
        float damage = event.getNewDamage();
        if (!(damage > 0)) return;
        Part part = part(mob, event.getSource());
        if (part == null) return;
        if (part.limb()) {
            event.setNewDamage(damage * .5F);
        } else if (part == BRAIN && BRAIN.destroyed(advance(mob.injuries(), BRAIN,
                damage - mob.getAbsorptionAmount(), true))) {
            event.setNewDamage(Math.max(damage, mob.getHealth() + mob.getAbsorptionAmount()));
        }
    }

    static void recordHit(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof Infected mob) || mob.level().isClientSide || !enabled()) return;
        float damage = event.getNewDamage();
        if (damage < 2) return;
        Part part = part(mob, event.getSource());
        int before = mob.injuries();
        int after = event.getSource().is(DamageTypeTags.IS_EXPLOSION)
                ? blast(mob,event.getSource(),damage,before)
                : advance(before, part, damage, cutting(event.getSource()));
        if (after != before) {
            mob.injuries(after);
            if (arms(after) == 0 || JAW.destroyed(after)) Infection.checkContact();
        }
    }
}
