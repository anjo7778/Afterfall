package dev.afterfall;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.PlayerModelPart;

/** Split the vanilla 64px skin at its original texel rows. The skin stays owned by the player. */
final class CasualtyPlayerModel extends HumanoidModel<AbstractClientPlayer>
        implements RenderLayerParent<AbstractClientPlayer,CasualtyPlayerModel> {
    private static CasualtyPlayerModel slimModel,classicModel;
    private final HumanoidModel<AbstractClientPlayer> inner,outer;
    final List<RenderLayer<AbstractClientPlayer,CasualtyPlayerModel>> layers;

    static CasualtyPlayerModel of(AbstractClientPlayer actor) {
        if (actor.getSkin().model()==PlayerSkin.Model.SLIM) {
            if (slimModel==null) slimModel=new CasualtyPlayerModel(true);
            return slimModel;
        }
        if (classicModel==null) classicModel=new CasualtyPlayerModel(false);
        return classicModel;
    }

    private CasualtyPlayerModel(boolean slim) {
        super(mesh(slim,0));
        inner=new HumanoidModel<>(mesh(false,.5F));
        outer=new HumanoidModel<>(mesh(false,1));
        layers=List.of(new PlateLayer<>(this),new HumanoidArmorLayer<>(this,inner,outer,Minecraft.getInstance().getModelManager()));
    }
    @Override public CasualtyPlayerModel getModel() { return this; }
    @Override public ResourceLocation getTextureLocation(AbstractClientPlayer actor) { return actor.getSkin().texture(); }

    private static ModelPart mesh(boolean slim,float armor) {
        var d=new CubeDeformation(armor);
        var mesh=HumanoidModel.createMesh(d,0);
        var root=mesh.getRoot();
        if (armor==0) root.getChild("body").addOrReplaceChild("jacket",CubeListBuilder.create()
                .texOffs(16,32).addBox(-4,0,-2,8,12,4,new CubeDeformation(.25F)),PartPose.ZERO);
        for (int side:new int[]{-1,1}) for (boolean arm:new boolean[]{true,false}) {
            boolean left=side>0;
            boolean mirror=left && armor>0;
            int u=arm?(left&&!mirror?32:40):(left&&!mirror?16:0);
            int v=left&&!mirror?48:16;
            int w=arm&&slim?3:4;
            int x=arm?(left?-1:1-w):-2;
            int y=arm?-2:0;
            var upper=root.addOrReplaceChild((left?"left_":"right_")+(arm?"arm":"leg"),
                    CubeListBuilder.create().texOffs(u,v).mirror(mirror).addBox(x,y,-2,w,6,4,d),PartPose.ZERO);
            var lower=upper.addOrReplaceChild(arm?"elbow":"knee",
                    CubeListBuilder.create().texOffs(u,v+6).mirror(mirror).addBox(x,0,-2,w,6,4,d),PartPose.offset(0,y+6,0));
            if (armor==0) {
                int ou=arm?(left?48:40):0,ov=left?48:32;
                var cloth=new CubeDeformation(.25F);
                upper.addOrReplaceChild("cloth",CubeListBuilder.create().texOffs(ou,ov).addBox(x,y,-2,w,6,4,cloth),PartPose.ZERO);
                lower.addOrReplaceChild("cloth",CubeListBuilder.create().texOffs(ou,ov+6).addBox(x,0,-2,w,6,4,cloth),PartPose.ZERO);
            }
        }
        return LayerDefinition.create(mesh,64,armor==0?64:32).bakeRoot();
    }

    void rescue(AbstractClientPlayer actor,net.minecraft.world.entity.Entity target,
                com.mojang.blaze3d.vertex.PoseStack pose,net.minecraft.client.renderer.MultiBufferSource buffers,
                float partial,int light) {
        pose.pushPose();
        pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(180-AfterfallRagdoll.facing(actor,target,partial)));
        pose.scale(-.9375F,-.9375F,.9375F);
        pose.translate(0,-1.55F,0);
        for (var part:List.of(head,body,leftArm,rightArm,leftLeg,rightLeg)) part.resetPose();
        crouching=true;
        float swing=actor.walkAnimation.position(partial), speed=actor.walkAnimation.speed(partial);
        setupAnim(actor,swing,speed,actor.tickCount+partial,0,0);
        crouching=false;
        AfterfallRagdoll.brace(this,false);
        dress(actor);
        renderToBuffer(pose,buffers.getBuffer(renderType(getTextureLocation(actor))),light,
                net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY,-1);
        for (var layer:layers) layer.render(pose,buffers,light,actor,swing,speed,partial,actor.tickCount,0,0);
        pose.popPose();
    }

    void dress(AbstractClientPlayer actor) {
        boolean display=!actor.isAddedToLevel();
        hat.visible=display || actor.isModelPartShown(PlayerModelPart.HAT);
        body.getChild("jacket").visible=display || actor.isModelPartShown(PlayerModelPart.JACKET);
        for (boolean left:new boolean[]{false,true}) for (boolean arm:new boolean[]{false,true}) {
            var flag=arm?(left?PlayerModelPart.LEFT_SLEEVE:PlayerModelPart.RIGHT_SLEEVE)
                    :(left?PlayerModelPart.LEFT_PANTS_LEG:PlayerModelPart.RIGHT_PANTS_LEG);
            String hinge=arm?"elbow":"knee";
            var part=arm?(left?leftArm:rightArm):(left?leftLeg:rightLeg);
            part.getChild("cloth").visible=part.getChild(hinge).getChild("cloth").visible=display || actor.isModelPartShown(flag);
            for (var armor:List.of(inner,outer)) {
                var target=arm?(left?armor.leftArm:armor.rightArm):(left?armor.leftLeg:armor.rightLeg);
                target.getChild(hinge).copyFrom(part.getChild(hinge));
            }
        }
    }
}
