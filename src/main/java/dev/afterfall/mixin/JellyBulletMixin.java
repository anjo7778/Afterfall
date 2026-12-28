package dev.afterfall.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.afterfall.BulletImpact;
import mod.pbj.item.GunItem;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value=mod.pbj.entity.ProjectileBulletEntity.class,remap=false)
abstract class JellyBulletMixin {
    @WrapOperation(method="onHitEntity",at=@At(value="INVOKE",
            target="Lnet/minecraft/world/entity/Entity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private boolean afterfall$impact(Entity victim,DamageSource source,float amount,Operation<Boolean> original,
                                    EntityHitResult hit){
        var bullet=(mod.pbj.entity.ProjectileBulletEntity)(Object)this;
        var stack=bullet.gunStack;
        var point=mod.pbj.util.HitboxHelper.getFixedBoundingBox(victim,bullet.getOwner())
                .clip(bullet.position(),bullet.position().add(bullet.getDeltaMovement())).orElse(hit.getLocation());
        if(stack==null || !(stack.getItem() instanceof GunItem gun))return original.call(victim,source,amount);
        return BulletImpact.apply(victim,source,amount,point,gun,n->original.call(victim,source,(float)n));
    }
}
