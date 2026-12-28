package dev.afterfall.client;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.HumanoidArm;
import software.bernie.geckolib.cache.object.GeoBone;

/** Jelly has already evaluated the model, including recoil and magazine animations.
 * Draw the dressed arm in its animated reference cube, leaving the gun pass intact. */
public final class JellySleeves {
    private static RoxyModel<LocalPlayer> roxy,regular;
    private static MultiBufferSource.BufferSource arms;
    private JellySleeves(){}
    public static boolean draw(PoseStack stack,GeoBone bone,int light,boolean right){
        var mc=Minecraft.getInstance();
        var player=mc.player;
        if(player==null || player.isInvisible() || player.isSpectator() || mc.getCameraEntity()!=player
                || !mc.options.getCameraType().isFirstPerson() || !RoxyClient.articulated(player)
                || !(player.getMainHandItem().getItem() instanceof mod.pbj.item.GunItem gun))return false;
        if(arms==null){
            // Do not flush Jelly's active vertex consumer while it traverses the bones.
            arms=MultiBufferSource.immediate(new ByteBufferBuilder(262144));
            roxy=new RoxyModel<>(false);
            regular=new RoxyModel<>(false,true);
        }
        var rig=RoxyClient.useAvatar(player)?roxy:regular;
        var side=right?HumanoidArm.RIGHT:HumanoidArm.LEFT;
        int sign=right?-1:1;
        float partial=mc.getTimer().getGameTimeDeltaPartialTick(false);
        rig.dress(player,partial);
        var arm=right?rig.rightArm:rig.leftArm;
        var elbow=arm.getChild("elbow");
        var wrist=elbow.getChild("wrist");
        arm.setPos(-elbow.x,0,0);
        arm.setRotation(0,0,0);
        elbow.setRotation(0,0,0);
        RoxyModel.blockHand(wrist,true);
        float yaw=switch(JellyPose.profile(gun.getName())){
            case PISTOL -> 1.32f;
            case COMPACT -> 1.04f;
            case RIFLE -> .86f;
            case PUMP -> .74f;
        };
        wrist.setRotation(0,-sign*(right?1.41f:yaw),0);
        stack.pushPose();
        try{
            stack.translate(bone.getPivotX()/16,bone.getPivotY()/16,bone.getPivotZ()/16);
            stack.scale(-2.26f,-2.48f,2.26f);
            RoxyModel.cover(arm,RoxyClient.gloves(player));
            rig.renderShoulder(player,side,stack,arms,light,OverlayTexture.NO_OVERLAY);
            rig.renderPlayerArm(player,side,stack,arms,light,OverlayTexture.NO_OVERLAY);
            arms.endBatch();
        }finally{
            RoxyModel.cover(arm,false);
            stack.popPose();
        }
        return true;
    }
}
