package dev.afterfall.shotprobe;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.item.ModernKineticGunScriptAPI;
import dev.afterfall.PaidNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Pinned to hotfix2. Observe only the completed round. No equipment, audio or event changes. */
@Mixin(value = ModernKineticGunScriptAPI.class, remap = false)
abstract class PaidPostMixin {
    @ModifyExpressionValue(method = "lambda$shootOnce$2", require = 1, allow = 1,
            at = @At(value = "NEW", target = "com/tacz/guns/api/event/common/GunFirePostEvent"))
    private GunFirePostEvent trial$observe(GunFirePostEvent post, @Local(argsOnly = true, index = 10) int distance,
                                          @Local(argsOnly = true, index = 11) boolean quiet) {
        PaidNoise.capture(post, distance, quiet);
        return post;
    }
}
