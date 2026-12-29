package dev.afterfall.shotprobe;

import dev.afterfall.Investigation;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.pathfinder.Path;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Preserve only vanilla replans of our own route. A new move command always ends the claim. */
@Mixin(PathNavigation.class)
abstract class InvestigationMixin implements Investigation {
    @Shadow protected Path path;
    @Shadow protected boolean hasDelayedRecomputation;
    @Unique private Path afterfall$claimed;

    @Override public void afterfall$claim() { afterfall$claimed = path; }
    @Override public boolean afterfall$owns() { return path != null && path == afterfall$claimed; }
    @Override public boolean afterfall$pending() { return hasDelayedRecomputation; }

    @Override public void afterfall$release() {
        if (afterfall$owns()) hasDelayedRecomputation = false;
        afterfall$claimed = null;
    }

    @Inject(method = "moveTo(Lnet/minecraft/world/level/pathfinder/Path;D)Z", at = @At("HEAD"), require = 1)
    private void afterfall$command(Path next, double speed, CallbackInfoReturnable<Boolean> ci) {
        // Even an identical path can be deliberately reused by a different goal.
        if (afterfall$claimed != null) afterfall$release();
    }

    @Inject(method = "stop", at = @At("HEAD"), require = 1)
    private void afterfall$stop(CallbackInfo ci) {
        // A deferred block update can otherwise recreate the expired path on the next navigation tick.
        if (afterfall$claimed != null) afterfall$release();
    }

    @Inject(method = "recomputePath", at = @At("HEAD"), require = 1)
    private void afterfall$beforeReplan(CallbackInfo ci) {
        if (afterfall$claimed != null && path != afterfall$claimed) afterfall$claimed = null;
    }

    @Inject(method = "recomputePath", at = @At("RETURN"), require = 1)
    private void afterfall$afterReplan(CallbackInfo ci) {
        if (afterfall$claimed != null && path != afterfall$claimed) {
            afterfall$claimed = path != null && path.getTarget().equals(afterfall$claimed.getTarget()) ? path : null;
        }
    }
}
