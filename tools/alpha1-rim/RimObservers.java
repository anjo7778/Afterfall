package dev.afterfall.rimprobe;

import dev.afterfall.RimTrace;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Read-only probes in the disposable GameTest source set. No return values or arguments are changed. */
@Mixin(Entity.class)
abstract class MotionObserver {
    @Inject(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), require = 1)
    private void rim$beforePush(Entity other, CallbackInfo ci) {
        RimTrace.contact((Entity) (Object) this, other, true);
    }

    @Inject(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At("RETURN"), require = 1)
    private void rim$afterPush(Entity other, CallbackInfo ci) {
        RimTrace.contact((Entity) (Object) this, other, false);
    }

    @Inject(method = "move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V",
            at = @At("HEAD"), require = 1)
    private void rim$beforeMove(MoverType cause, Vec3 request, CallbackInfo ci) {
        RimTrace.move((Entity) (Object) this, cause, request, true);
    }

    @Inject(method = "move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V",
            at = @At("RETURN"), require = 1)
    private void rim$afterMove(MoverType cause, Vec3 request, CallbackInfo ci) {
        RimTrace.move((Entity) (Object) this, cause, request, false);
    }
}

@Mixin(MoveControl.class)
abstract class CommandObserver {
    @Inject(method = "setWantedPosition(DDDD)V", at = @At("HEAD"), require = 1)
    private void rim$wanted(double x, double y, double z, double speed, CallbackInfo ci) {
        RimTrace.wanted((MoveControl) (Object) this, x, y, z);
    }
}
