package dev.afterfall.client.mixin;

import dev.afterfall.client.UndeadGait;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.AbstractZombieModel;
import net.minecraft.world.entity.monster.Monster;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractZombieModel.class)
abstract class AbstractZombieModelMixin {
    @Inject(method="setupAnim(Lnet/minecraft/world/entity/monster/Monster;FFFFF)V",at=@At("HEAD"))
    private void afterfall$reset(Monster mob,float stride,float speed,float age,float yaw,float pitch,CallbackInfo ci){
        if(mob instanceof net.minecraft.world.entity.monster.Zombie)
            UndeadGait.reset((HumanoidModel<?>)(Object)this);
    }

    @Inject(method="setupAnim(Lnet/minecraft/world/entity/monster/Monster;FFFFF)V",at=@At("TAIL"))
    private void afterfall$pose(Monster mob,float stride,float speed,float age,float yaw,float pitch,CallbackInfo ci){
        if(mob instanceof net.minecraft.world.entity.monster.Zombie)
            UndeadGait.animate((HumanoidModel<?>)(Object)this,(net.minecraft.world.entity.monster.Zombie)mob,stride,speed,age);
    }
}
