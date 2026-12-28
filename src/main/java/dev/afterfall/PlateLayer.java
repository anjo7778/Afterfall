package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;

final class PlateLayer<T extends LivingEntity,M extends HumanoidModel<T>> extends RenderLayer<T,M> {
    private static final ResourceLocation FABRIC=ResourceLocation.withDefaultNamespace("textures/block/white_concrete.png");
    private static final int[] COLORS={0x996a49,0x76815d,0x59767b,0xcbbea2,0x45566e,0x433b52};
    private static final int TRIM=0x22292d;
    private final ModelPart unit;

    PlateLayer(RenderLayerParent<T,M> parent) {
        super(parent);
        var mesh=new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("unit",CubeListBuilder.create().texOffs(0,0)
                .addBox(-.5F,-.5F,-.5F,1,1,1),PartPose.ZERO);
        unit=LayerDefinition.create(mesh,4,4).bakeRoot().getChild("unit");
    }

    @Override public void render(PoseStack pose,MultiBufferSource buffers,int light,T actor,
            float swing,float amount,float partial,float age,float yaw,float pitch) {
        if (actor.isInvisible() || !AfterfallConfig.ALPHA1_OUTBREAK.get()) return;
        var slots=PlateSync.view(actor);
        if (slots.length!=PlateSync.ZONES.length) return;
        var m=getParentModel();
        var draw=new Draw(pose,buffers.getBuffer(RenderType.entityCutoutNoCull(FABRIC)),light);
        boolean large=actor instanceof Infected mob && mob.strain().heavy();
        for (var zone:PlateSync.ZONES) {
            int value=slots[zone.ordinal()];
            var rating=PlateSync.rating(value);
            if (rating==null) continue;
            ModelPart part=switch(zone) {
                case HELMET,FACE -> m.head;
                case LEFT_SHOULDER -> m.leftArm;
                case RIGHT_SHOULDER -> m.rightArm;
                case LEFT_LEG -> m.leftLeg;
                case RIGHT_LEG -> m.rightLeg;
                default -> m.body;
            };
            if (!part.visible) continue;
            pose.pushPose();
            part.translateAndRotate(pose);
            int color=COLORS[rating.ordinal()];
            var stage=Protection.stage(value&255,rating.durability);
            int marker=switch(stage) {
                case INTACT -> 0xf4c66a;
                case DAMAGED -> 0xef853a;
                default -> 0xec483c;
            };
            switch(zone) {
                case HELMET -> {
                    draw.box(TRIM,0,-8.8F,0,10.6F,1.5F,10.6F);
                    draw.box(color,0,-9.65F,0,8.6F,.8F,8.6F);
                    draw.box(color,0,-6.7F,4.96F,10,3.6F,1);
                    for (int side:new int[]{-1,1}) draw.box(color,side*5,-6.4F,0,1.1F,4,9);
                    draw.box(marker,0,-8.68F,-5.4F,3,.5F,.25F);
                }
                case FACE -> {
                    draw.box(TRIM,0,-3.7F,-5.94F,9.4F,5.6F,.55F);
                    draw.box(0x719394,0,-4.45F,-6.27F,8.5F,1.55F,.25F);
                    draw.box(color,0,-2,-6.29F,6.6F,2.2F,.4F);
                    draw.box(marker,2,-2,-6.56F,1,.45F,.2F);
                }
                case FRONT,BACK -> {
                    if (zone==ArmorZone.BACK) pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(180));
                    float depth=actor instanceof Infected?4.45F:3.35F;
                    draw.panel(color,marker,0,5.8F,-depth,large?10:8,9,rating.level());
                }
                case LEFT,RIGHT -> {
                    pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(zone==ArmorZone.LEFT?-90:90));
                    draw.panel(color,marker,0,7.5F,large?-6.4F:-5.3F,5,6,rating.level());
                }
                case LEFT_SHOULDER,RIGHT_SHOULDER -> {
                    int s=zone==ArmorZone.LEFT_SHOULDER?1:-1;
                    float x=actor instanceof Infected?0:s;
                    draw.box(color,x,-2.65F,0,6.4F,1.1F,6.5F);
                    draw.box(TRIM,x+s*3.16F,-.4F,0,.8F,4.2F,6.3F);
                    draw.box(color,x+s*3.62F,-.55F,0,.4F,3.5F,5.6F);
                    draw.box(marker,x,-2.65F,-3.34F,2.6F,.45F,.24F);
                }
                case LEFT_LEG,RIGHT_LEG -> {
                    draw.box(TRIM,0,6,0,5.6F,1.6F,5.7F);
                    draw.panel(color,marker,0,6,-3.14F,4.4F,6,rating.level());
                }
            }
            pose.popPose();
        }
    }

    private final class Draw {
        final PoseStack pose;
        final VertexConsumer sink;
        final int light;
        Draw(PoseStack pose,VertexConsumer sink,int light) { this.pose=pose; this.sink=sink; this.light=light; }
        void panel(int color,int marker,float x,float y,float z,float w,float h,int level) {
            box(TRIM,x,y,z,w+.45F,h+.45F,.8F);
            box(color,x,y,z-.5F,w,h,.56F);
            box(TRIM,x,y+h*.24F,z-.83F,w*.86F,h*.18F,.2F);
            for (int i=0;i<level;i++) box(marker,x+(i-(level-1)*.5F)*w*.13F,y+h*.24F,z-.98F,w*.08F,.62F,.16F);
        }
        void box(int color,float x,float y,float z,float w,float h,float d) {
            pose.pushPose();
            pose.translate(x/16,y/16,z/16);
            pose.scale(w,h,d);
            unit.render(pose,sink,light,OverlayTexture.NO_OVERLAY,0xff000000|color);
            pose.popPose();
        }
    }
}
