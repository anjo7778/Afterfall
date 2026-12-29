package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;

final class KnellbackRenderer extends MobRenderer<Knellback, KnellbackRenderer.Model> {
    private static final ResourceLocation MAT = ResourceLocation.withDefaultNamespace("textures/block/white_concrete.png");

    KnellbackRenderer(EntityRendererProvider.Context context) { super(context, new Model(), .86F); }

    @Override public ResourceLocation getTextureLocation(Knellback mob) { return MAT; }

    /** Six stilt legs in alternating tripods, a porcelain rostrum and paired resonating forks. */
    static final class Model extends EntityModel<Knellback> {
        private static final int DARK = 0x181723, HIDE = 0x293642, RIDGE = 0x476163,
                IVORY = 0xe7d2a0, HORN = 0x9b866c, COPPER = 0xb35136, FLAME = 0xffb440;
        private final ModelPart cube;
        private float phase, travel, breath, flare, dip, turn, tremor;

        Model() {
            var mesh = new MeshDefinition();
            mesh.getRoot().addOrReplaceChild("unit", CubeListBuilder.create().texOffs(0,0)
                    .addBox(-.5F,-.5F,-.5F,1,1,1), PartPose.ZERO);
            cube = LayerDefinition.create(mesh,4,4).bakeRoot().getChild("unit");
        }

        @Override public void setupAnim(Knellback mob, float swing, float amount, float age, float yaw, float pitch) {
            phase = swing * .94F;
            travel = Math.min(1, amount * 1.8F);
            breath = Mth.sin(age * .13F);
            flare = mob.state() == Knellback.WARN ? 1 : 0;
            tremor = flare * Mth.sin(age * 1.9F);
            dip = switch (mob.state()) {
                case Knellback.WARN -> -2F;
                case Knellback.RUSH -> 1.6F;
                case Knellback.RECOVER -> 3.3F;
                default -> 0F;
            };
            turn = Mth.clamp(yaw * Mth.DEG_TO_RAD, -.65F, .65F);
        }

        @Override public void renderToBuffer(PoseStack pose, VertexConsumer out, int light, int overlay, int color) {
            var d = new Draw(pose, out, light, overlay, color);
            float y = 11 + dip + .34F * breath + travel * .68F * Mth.cos(2 * phase);
            for (int s = -1; s <= 1; s += 2) {
                for (int i = -1; i <= 1; i++) {
                    float sign = i == 0 ? -s : s;
                    float lift = Math.max(0, sign * Mth.sin(phase)) * travel;
                    float step = sign * Mth.cos(phase) * travel;
                    float hipZ = i * 6, kneeX = s * (i == 0 ? 12 : 10);
                    float kneeY = y - 3 - 2 * lift, kneeZ = i * 9 + step * 2;
                    float footX = kneeX + s * 1.9F, footY = 23 - 4 * lift, footZ = i * 11 + step * 5;
                    d.link(HIDE, s*4, y, hipZ, kneeX, kneeY, kneeZ, 3.4F);
                    d.box(RIDGE, kneeX,kneeY,kneeZ, 3.8F,4.3F,4);
                    d.link(DARK, kneeX,kneeY,kneeZ, footX,footY,footZ, 1.85F);
                    d.link(HORN, kneeX+s*.56F,kneeY,kneeZ, footX+s*.6F,footY-5,footZ, 1.25F);
                    d.box(HORN, footX,footY,footZ-.9F, 1.7F,1.8F,3.6F);
                    d.link(IVORY, footX,footY-.3F,footZ-2,footX-s*.9F,footY+.47F,footZ-3.7F,.79F);
                    if (i<0) {
                        d.link(HORN,kneeX,kneeY,kneeZ,kneeX+s*1.7F,kneeY-2,kneeZ-3,2.2F);
                        d.link(IVORY,kneeX+s*1.7F,kneeY-2,kneeZ-3,kneeX+s*2,kneeY-1,kneeZ-6,1.1F);
                    }
                }
            }
            pose.pushPose();
            pose.translate(0,y/16,0);
            d.box(DARK,0,0,0, 10,8,19);
            d.box(HIDE,0,0,8, 8,7,8);
            for (int i=0;i<5;i++) {
                float z = -7 + i*4;
                d.box(i%2==0 ? RIDGE : HIDE,0,-3+i*.42F,z, 13-i,5,3.7F);
                d.box(HORN,0,-5.6F+i*.42F,z, 2,1.6F,3.3F);
            }
            for (int s=-1;s<=1;s+=2) {
                for (int i=0;i<3;i++) {
                    float z = -5+i*5;
                    d.box(COPPER, s*5,1,z, 1.3F,4,3.6F);
                    d.box(IVORY,s*5.8F,.5F,z, 1.2F,5.6F,1.25F);
                }
                // The hollow fork opens sideways during the audible warning.
                pose.pushPose();
                pose.translate(s*.25F,-.22F,-.19F);
                pose.mulPose(Axis.ZP.rotation(s*(.31F+.49F*flare+.044F*tremor)));
                d.box(HORN,0,-3,0, 3.5F,8,3.5F);
                d.box(IVORY,0,-7,0, 5.5F,2,2.7F);
                for (int j=-1;j<=1;j+=2) {
                    float len = j==s ? 5 : 7;
                    d.box(IVORY,j*2,-7-len/2,0, 1.42F,len,2);
                    d.box(RIDGE,j*2,-7-len,0, 1.55F,1.6F,2.1F);
                }
                d.box(flare>0 ? FLAME : COPPER,0,-9,0, 1.3F,4,1.3F);
                pose.popPose();
            }
            pose.translate(0,0,-.45F);
            pose.mulPose(Axis.YP.rotation(turn));
            pose.mulPose(Axis.XP.rotation(.19F-.45F*flare+.04F*breath));
            d.box(HIDE,0,0,-2, 10,9,7);
            d.box(HORN,0,-2,-5, 9,6,5);
            d.box(IVORY,0,-2,-7, 6,6,4);
            d.box(IVORY,0,-.6F,-9, 3.5F,5,2);
            d.box(DARK,0,2,-5.9F, 7,4,5);
            d.box(0x53172b,0,3+flare,-8.15F,6,4+flare*2,1);
            for (int i=-2;i<=2;i++) {
                float h = 3.6F-Math.abs(i)*.65F+flare*2+.25F*breath;
                d.box(flare>0 ? FLAME : COPPER,i*1.14F,1+h/2,-8.84F, .55F,h,.72F);
                d.link(IVORY,i*1.08F,1,-9.3F,i*.87F,2.36F+Math.abs(i)*.57F,-9.8F,.67F);
            }
            d.box(HIDE,0,5+flare*2,-7.1F,6.7F,1.18F,4);
            for (int s=-1;s<=1;s+=2) {
                d.link(IVORY,s*4,-2,-5,s*4.3F,4,-7,1.65F);
                d.link(HORN,s*4.3F,4,-7,s*3,5+flare*2,-10,1.1F);
                d.link(IVORY,s*3,5+flare*2,-10,s*2.3F,3.23F+flare*2,-11,1);
                d.link(HORN,s*3.75F,-3,-5,s*1.6F,-1.66F,-9.3F,.86F);
            }
            pose.popPose();
        }

        private final class Draw {
            final PoseStack pose;
            final VertexConsumer out;
            final int light, overlay, color;
            Draw(PoseStack pose, VertexConsumer out, int light, int overlay, int color) {
                this.pose=pose; this.out=out; this.light=light; this.overlay=overlay; this.color=color;
            }
            void link(int rgb,float x,float y,float z,float a,float b,float c,float width) {
                float dx=a-x, dy=b-y, dz=c-z;
                pose.pushPose();
                pose.translate((x+a)/32,(y+b)/32,(z+c)/32);
                pose.mulPose(new Quaternionf().rotationTo(0,1,0,dx,dy,dz));
                box(rgb,0,0,0,width,Mth.sqrt(dx*dx+dy*dy+dz*dz)+.5F,width);
                pose.popPose();
            }
            void box(int rgb,float x,float y,float z,float w,float h,float depth) {
                pose.pushPose();
                pose.translate(x/16,y/16,z/16);
                pose.scale(w,h,depth);
                cube.render(pose,out,light,overlay,FastColor.ARGB32.multiply(color,0xff000000|rgb));
                pose.popPose();
            }
        }
    }
}
