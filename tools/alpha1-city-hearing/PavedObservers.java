package dev.afcity.observe;

import dev.afcity.PavedProof;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Count the real report before the noise limiter. No return-value, event or navigation changes. */
@Mixin(targets = "dev.afterfall.NativeHearing", remap = false)
abstract class ReportObserver {
    @Inject(method = "report", at = @At("HEAD"), require = 1)
    private static void afcity$report(CallbackInfo ci) {
        PavedProof.report();
    }
}

@Mixin(net.minecraft.world.entity.ai.navigation.PathNavigation.class)
abstract class MovementObserver {
    @Inject(method = "moveTo(Lnet/minecraft/world/level/pathfinder/Path;D)Z", at = @At("HEAD"), require = 1)
    private void afcity$move(net.minecraft.world.level.pathfinder.Path path, double speed,
                             org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> ci) {
        PavedProof.command(this);
    }
}
