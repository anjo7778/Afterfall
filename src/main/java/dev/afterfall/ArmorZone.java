package dev.afterfall;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;

enum ArmorZone {
    FRONT("Front", EquipmentSlot.CHEST), BACK("Back", EquipmentSlot.CHEST),
    LEFT("Left side", EquipmentSlot.CHEST), RIGHT("Right side", EquipmentSlot.CHEST),
    HELMET("Helmet", EquipmentSlot.HEAD), FACE("Face shield", EquipmentSlot.HEAD),
    LEFT_SHOULDER("Left shoulder", EquipmentSlot.CHEST), RIGHT_SHOULDER("Right shoulder", EquipmentSlot.CHEST),
    LEFT_LEG("Left leg", EquipmentSlot.LEGS), RIGHT_LEG("Right leg", EquipmentSlot.LEGS);

    final String label;
    final EquipmentSlot base;
    ArmorZone(String label, EquipmentSlot base) { this.label = label; this.base = base; }
    ArmorZone next() { return values()[(ordinal()+1)%values().length]; }
    static ArmorZone read(String name) {
        for (var z : values()) if (z.name().equals(name)) return z;
        return FRONT;
    }

    // Body yaw determines the wearer's left and right, independently of head rotation.
    static ArmorZone locate(LivingEntity target, Vec3 impact, Vec3 incoming) {
        double y = (impact.y-target.getY()) / target.getBbHeight();
        Vec3 forward = Vec3.directionFromRotation(0, target.yBodyRot);
        Vec3 left = new Vec3(forward.z, 0, -forward.x);
        double side = incoming.dot(left);
        double facing = incoming.dot(forward);
        double offset = impact.subtract(target.position()).dot(left) / target.getBbWidth();
        boolean onLeft = Math.abs(offset) > .04 ? offset > 0 : side > 0;
        if (y >= .73) return y < .91 && facing > Math.abs(side) && facing > 0 ? FACE : HELMET;
        if (y < .39) return onLeft ? LEFT_LEG : RIGHT_LEG;
        if (y >= .6 && Math.abs(offset) >= .26) return onLeft ? LEFT_SHOULDER : RIGHT_SHOULDER;
        if (Math.abs(side) > Math.abs(facing)) return side > 0 ? LEFT : RIGHT;
        return facing < 0 ? BACK : FRONT;
    }

    static ArmorZone hit(LivingEntity target, DamageSource source) {
        var direct = source.getDirectEntity();
        if (direct instanceof Projectile shot) {
            Vec3 start = shot.position(), velocity = shot.getDeltaMovement();
            Vec3 point = target.getBoundingBox().clip(start, start.add(velocity)).orElse(start);
            return locate(target, point, velocity.scale(-1));
        }
        Vec3 incoming = direct.position().subtract(target.position());
        if (direct instanceof Player player) {
            Vec3 eye = player.getEyePosition();
            var ray = target.getBoundingBox().clip(eye, eye.add(player.getLookAngle().scale(6)));
            if (ray.isPresent()) return locate(target, ray.get(), incoming);
        }
        // Mob melee has no impact vector. Keep one deterministic contact site for damage and exposure.
        int roll = Math.floorMod(target.tickCount + direct.getId()*13, 10);
        Vec3 point = target.position().add(0, target.getBbHeight() * (roll<2?.28:roll==2?.81:roll==3?.96:roll<6?.66:.5), 0);
        if (roll<2 || roll==4 || roll==5) {
            Vec3 left = Vec3.directionFromRotation(0, target.yBodyRot-90);
            point = point.add(left.scale(target.getBbWidth()*(roll%2==0?.36:-.36)));
        }
        return locate(target, point, incoming);
    }
}
