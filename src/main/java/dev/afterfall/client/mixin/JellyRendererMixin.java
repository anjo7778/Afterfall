package dev.afterfall.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.afterfall.client.JellyPose;
import dev.afterfall.client.JellySleeves;
import mod.pbj.client.render.GunItemRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import software.bernie.geckolib.cache.object.GeoBone;

@Mixin(value=GunItemRenderer.class,remap=false)
abstract class JellyRendererMixin {
    @com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod(method="renderRecursively(Lcom/mojang/blaze3d/vertex/PoseStack;Lmod/pbj/item/GunItem;Lsoftware/bernie/geckolib/cache/object/GeoBone;Lnet/minecraft/client/renderer/RenderType;Lnet/minecraft/client/renderer/MultiBufferSource;Lcom/mojang/blaze3d/vertex/VertexConsumer;ZFIII)V",remap=false)
    private void afterfall$movePart(PoseStack stack,mod.pbj.item.GunItem item,GeoBone bone,
            net.minecraft.client.renderer.RenderType type,net.minecraft.client.renderer.MultiBufferSource buffers,
            VertexConsumer vertices,boolean rerender,float partial,int light,int overlay,int color,
            com.llamalad7.mixinextras.injector.wrapoperation.Operation<Void> original){
        boolean shifted=JellyPose.shiftPart(stack,bone.getName());
        try{
            original.call(stack,item,bone,type,buffers,vertices,rerender,partial,light,overlay,color);
        }finally{if(shifted)stack.popPose();}
    }

    @Inject(method="renderRightArm",at=@At("HEAD"),cancellable=true)
    private void afterfall$right(PoseStack stack,GeoBone bone,VertexConsumer vertices,int light,int overlay,int color,CallbackInfo ci){
        if(JellySleeves.draw(stack,bone,light,true))ci.cancel();
    }
    @Inject(method="renderLeftArm",at=@At("HEAD"),cancellable=true)
    private void afterfall$left(PoseStack stack,GeoBone bone,VertexConsumer vertices,int light,int overlay,int color,CallbackInfo ci){
        if(JellySleeves.draw(stack,bone,light,false))ci.cancel();
    }
    // Jelly skips non-player holders. Supply its client render context only during
    // our NPC item pass. The stack and pose still belong to the villager.
    @Inject(method="getPlayer",at=@At("RETURN"),cancellable=true)
    private void afterfall$context(ItemDisplayContext context,CallbackInfoReturnable<Player> result){
        if(JellyPose.drawingNpc() && context==ItemDisplayContext.THIRD_PERSON_RIGHT_HAND && result.getReturnValue()==null)
            result.setReturnValue(Minecraft.getInstance().player);
    }
}
