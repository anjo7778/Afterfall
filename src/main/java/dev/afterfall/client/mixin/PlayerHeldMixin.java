package dev.afterfall.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.afterfall.client.RoxyClient;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.PlayerItemInHandLayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Only the third-person player layer. FirstPersonHands owns the camera view.
@Mixin(PlayerItemInHandLayer.class)
abstract class PlayerHeldMixin {
    @Inject(method="renderArmWithItem",at=@At("HEAD"),cancellable=true)
    private void afterfall$arm(LivingEntity entity,ItemStack item,ItemDisplayContext display,HumanoidArm arm,
                               PoseStack stack,MultiBufferSource buffers,int light,CallbackInfo ci){
        if(entity instanceof AbstractClientPlayer p && RoxyClient.articulated(p))ci.cancel();
    }
}
