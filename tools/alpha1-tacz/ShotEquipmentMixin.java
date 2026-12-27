package dev.afterfall.shotprobe;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tacz.guns.entity.shooter.GunScriptGuard;
import dev.afterfall.NpcShot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Use the same live stack for the provider's ID check and dispatch. Keep every validation. */
@Mixin(value = GunScriptGuard.class, remap = false)
abstract class ShotEquipmentMixin {
    @WrapOperation(method = "run", require = 1, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getMainHandItem()Lnet/minecraft/world/item/ItemStack;"))
    private static ItemStack trial$validate(LivingEntity owner, Operation<ItemStack> original) {
        return NpcShot.isGunner(owner) ? owner.getOffhandItem() : original.call(owner);
    }
}
