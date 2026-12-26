package dev.afterfall.client.mixin;

import dev.afterfall.client.UndeadGait;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.ZombieVillagerModel;
import net.minecraft.world.entity.monster.Zombie;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ZombieVillagerModel.class)
abstract class ZombieVillagerModelMixin {
    @Inject(method="setupAnim(Lnet/minecraft/world/entity/monster/Zombie;FFFFF)V",at=@At("HEAD"))
    private void afterfall$reset(Zombie mob,float stride,float speed,float age,float yaw,float pitch,CallbackInfo ci){
        UndeadGait.reset((HumanoidModel<?>)(Object)this);
    }

    @Inject(method="setupAnim(Lnet/minecraft/world/entity/monster/Zombie;FFFFF)V",at=@At("TAIL"))
    private void afterfall$pose(Zombie mob,float stride,float speed,float age,float yaw,float pitch,CallbackInfo ci){
        UndeadGait.animate((HumanoidModel<?>)(Object)this,mob,stride,speed,age);
    }
}
