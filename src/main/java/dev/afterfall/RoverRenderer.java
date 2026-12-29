package dev.afterfall;

import com.mojang.blaze3d.vertex.*;
import com.mojang.math.Axis;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.entity.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;

final class RoverRenderer extends EntityRenderer<Rover> {
    private static final ResourceLocation MAT=ResourceLocation.withDefaultNamespace("textures/block/white_concrete.png");
    private static final int DARK=0x20252a, SILVER=0x89969b;
    private final ModelPart cube;
    RoverRenderer(EntityRendererProvider.Context ctx) {
        super(ctx);
        shadowRadius=1;
        var mesh=new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("unit",CubeListBuilder.create().texOffs(0,0)
                .addBox(-.5F,-.5F,-.5F,1,1,1),PartPose.ZERO);
        cube=LayerDefinition.create(mesh,4,4).bakeRoot().getChild("unit");
    }
    @Override public ResourceLocation getTextureLocation(Rover vehicle) { return MAT; }
    @Override public void render(Rover car,float yaw,float partial,PoseStack pose,MultiBufferSource buffers,int light) {
        var d=new Draw(pose,buffers.getBuffer(RenderType.entityCutoutNoCull(MAT)),light);
        int paint=car.truck()?0x788559:0x476782;
        pose.pushPose();
        pose.mulPose(Axis.YP.rotationDegrees(-yaw));
        if (car.flipped()) { pose.translate(0,2,0); pose.mulPose(Axis.ZP.rotationDegrees(180)); }
        for (int i=0;i<4;i++) {
            int side=i%2==0?1:-1;
            pose.pushPose();
            pose.translate(side*.72,.37+car.springs[i],i<2?.95:-.95);
            pose.mulPose(Axis.XP.rotation((float)(car.travel/.37)));
            for (int j=0;j<4;j++) {
                pose.mulPose(Axis.XP.rotationDegrees(45));
                d.box(0x191b1c,0,0,0,5,11.8F,5);
            }
            d.box(SILVER,0,0,0,5.3F,6,6);
            d.box(DARK,0,0,0,5.6F,3,3);
            pose.popPose();
        }
        pose.translate(0,car.truck()?.1:0,0);
        pose.mulPose(Axis.XP.rotation((float)-car.pitch));
        pose.mulPose(Axis.ZP.rotation((float)car.roll));
        d.box(DARK,0,7,0,19,4,46);
        d.box(paint,0,11,15,24,6,16);
        d.box(paint,0,10,-16,24,4,14);
        d.box(DARK,0,10,0,20,3,20);
        d.box(SILVER,0,8,24,25,2,2);
        d.box(DARK,0,11,23,12,4,1);
        d.box(paint,0,29,0,24,1.4F,20);
        d.box(DARK,0,15,-6,12,9,2);
        for (int side:new int[]{-1,1}) {
            d.box(paint,side*11,12,0,2,6,18);
            for (int end:new int[]{-1,1}) d.box(paint,side*11,21,end*8,1.4F,15,1.5F);
            d.box(0xffdf98,side*9,12,23,5,3,1.4F);
            d.box(0xc44738,side*9,11,-23,4,2,1);
            d.box(DARK,side*12,13,0,1,1,4);
            d.box(paint,side*11,14,-16,2,car.truck()?6:3,14);
        }
        d.box(paint,0,14,-22,21,car.truck()?6:3,2);
        if (car.truck()) d.box(0xc78939,0,30,-6,12,1.5F,2);
        pose.popPose();
        super.render(car,yaw,partial,pose,buffers,light);
    }
    private final class Draw {
        final PoseStack pose;
        final VertexConsumer out;
        final int light;
        Draw(PoseStack p,VertexConsumer v,int l) { pose=p; out=v; light=l; }
        void box(int color,float x,float y,float z,float w,float h,float length) {
            pose.pushPose();
            pose.translate(x/16,y/16,z/16);
            pose.scale(w,h,length);
            cube.render(pose,out,light,OverlayTexture.NO_OVERLAY,0xff000000|color);
            pose.popPose();
        }
    }
}
