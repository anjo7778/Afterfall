package dev.afterfall.shotprobe;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.item.ModernKineticGunScriptAPI;
import dev.afterfall.NpcShot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Pinned to hotfix2. Only the test villager uses an offhand gun. Never post a second event. */
@Mixin(value = ModernKineticGunScriptAPI.class, remap = false)
abstract class ShotProbeMixin {
    @WrapOperation(method = "lambda$shootOnce$2", require = 2, allow = 2,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getMainHandItem()Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack trial$held(LivingEntity owner, Operation<ItemStack> original) {
        return NpcShot.isGunner(owner) ? owner.getOffhandItem() : original.call(owner);
    }

    @ModifyExpressionValue(method = "lambda$shootOnce$2", require = 1, allow = 1,
            at = @At(value = "NEW", target = "com/tacz/guns/api/event/common/GunFirePostEvent"))
    private GunFirePostEvent trial$observe(GunFirePostEvent post, @Local(argsOnly = true, index = 10) int distance,
                                          @Local(argsOnly = true, index = 11) boolean quiet) {
        NpcShot.capture(post, distance, quiet);
        return post;
    }
}
