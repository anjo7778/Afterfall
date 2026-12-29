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
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.phys.Vec3;
import static dev.afterfall.KnellbackAnatomy.*;

final class KnellbackRenderer extends MobRenderer<Knellback, KnellbackRenderer.Model> {
    private static final ResourceLocation MAT = ResourceLocation.withDefaultNamespace("textures/block/calcite.png");

    KnellbackRenderer(EntityRendererProvider.Context context) { super(context, new Model(), .86F); }

    @Override public ResourceLocation getTextureLocation(Knellback mob) { return MAT; }

    void corpse(KnellbackRig rig,Knellback mob,PoseStack pose,MultiBufferSource buffers,int light,float partial) {
        model.setupAnim(mob,0,0,0,0,0);
        model.rig=rig;
        model.partial=partial;
        model.flare=model.tremor=model.breath=0;
        try {
            model.renderToBuffer(pose,buffers.getBuffer(model.renderType(MAT)),light,OverlayTexture.NO_OVERLAY,-1);
        } finally {
            model.rig=null;
        }
    }

    /** Six stilt legs in alternating tripods, a porcelain rostrum and paired resonating forks. */
    static final class Model extends EntityModel<Knellback> {
        private static final int DARK = 0x16141f, HIDE = 0x322736, RIDGE = 0x574454,
                IVORY = 0xd8c8ad, HORN = 0x8d766d, COPPER = 0x872436, FLAME = 0xff6a38;
        private boolean gore;
        private int wounds;
        private KnellbackRig rig;
        private float partial;
        private final ModelPart cube;
        private float phase, travel, breath, flare, dip, turn, tremor;

        Model() {
            var mesh = new MeshDefinition();
            mesh.getRoot().addOrReplaceChild("unit", CubeListBuilder.create().texOffs(0,0)
                    .addBox(-.5F,-.5F,-.5F,1,1,1), PartPose.ZERO);
            cube = LayerDefinition.create(mesh,4,4).bakeRoot().getChild("unit");
        }

        @Override public void setupAnim(Knellback mob, float swing, float amount, float age, float yaw, float pitch) {
            rig=null;
            wounds=mob.wounds();
            gore = AfterfallConfig.GORE_DETAILS.get();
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
            dip+=Math.min(4,missing(wounds))*.76F;
            turn = Mth.clamp(yaw * Mth.DEG_TO_RAD, -.65F, .65F);
        }

        @Override public void renderToBuffer(PoseStack pose, VertexConsumer out, int light, int overlay, int color) {
            var d = new Draw(pose, out, light, overlay, color);
            float y = rig!=null?rig.height(partial):12.5F + dip + .53F * breath + travel * .68F * Mth.cos(2 * phase);
            for (int s = -1; s <= 1; s += 2) {
                for (int i = -1; i <= 1; i++) {
                    float sign = i == 0 ? -s : s;
                    float lift = Math.max(0, sign * Mth.sin(phase)) * travel;
                    float step = sign * Mth.cos(phase) * travel;
                    float hipZ = i * 6, kneeX = s * (i == 0 ? 14 : 10);
                    float kneeY = y - (i<0 ? 8 : 4) - 2 * lift, kneeZ = i * 9 + step * 2;
                    float footX = kneeX + s * (i<0 ? 2.7F : -1.3F), footY = 23 - 4 * lift, footZ = i * 13 + step * 5;

                    float ankleX = footX-s*2, ankleY=footY-4, ankleZ=footZ+2.4F;
                    int slot=leg(s,i);
                    Vec3 hip=rig==null?new Vec3(s*4,y,hipZ):rig.hip(s,i,partial);
                    if (lost(wounds,slot)) {
                        stump(d,s,(float)hip.x,(float)hip.y,(float)hip.z,i);
                        continue;
                    }
                    if (rig!=null) {
                        var chain=rig.legs[slot];
                        if (chain==null) continue;
                        var k=chain.knee.sample(partial);
                        var a=chain.ankle.sample(partial);
                        var f=chain.claw.sample(partial);
                        kneeX=(float)k.x; kneeY=(float)k.y; kneeZ=(float)k.z;
                        ankleX=(float)a.x; ankleY=(float)a.y; ankleZ=(float)a.z;
                        footX=(float)f.x; footY=(float)f.y; footZ=(float)f.z;
                    }
                    d.link(HIDE,(float)hip.x,(float)hip.y,(float)hip.z,kneeX,kneeY,kneeZ,3.4F);
                    d.box(RIDGE,kneeX,kneeY,kneeZ,3.8F,4.3F,4);
                    if (gore && stage(wounds,slot)==1) {
                        d.box(0x77182e,kneeX,kneeY,kneeZ,4.12F,1.73F,4.26F);
                        d.link(0xc14b49,kneeX+s*2,kneeY,kneeZ,kneeX+s*2.3F,kneeY+3,kneeZ-.7F,.54F);
                    }
                    d.link(DARK, kneeX,kneeY,kneeZ, ankleX,ankleY,ankleZ, 2.16F);
                    d.link(RIDGE, kneeX+s*.85F,kneeY,kneeZ, ankleX+s*.67F,ankleY-1,ankleZ, 1.53F);
                    d.link(HIDE,ankleX,ankleY,ankleZ,footX,footY,footZ,1.64F);
                    d.link(HORN,kneeX-s*.85F,kneeY,kneeZ-1,ankleX-s*.76F,ankleY,ankleZ-.65F,.52F);
                    d.box(HORN, footX,footY,footZ-.9F, 1.7F,1.8F,3.6F);
                    d.link(IVORY, footX,footY-.3F,footZ-2,footX-s*.9F,footY+.47F,footZ-3.7F,.79F);
                    if (i<0) {
                        d.link(RIDGE,kneeX,kneeY,kneeZ,kneeX+s*2.4F,kneeY-3,kneeZ-3,2.1F);
                        d.link(HORN,kneeX+s*2.4F,kneeY-3,kneeZ-3,kneeX+s*4,kneeY-6,kneeZ-5,.97F);
                        d.link(IVORY,footX,footY-1,footZ-1,footX-s*2.86F,footY,footZ-3,.63F);
                        d.link(COPPER,kneeX,kneeY+2,kneeZ-1,ankleX+.4F,ankleY,ankleZ-1.5F,.72F);
                    }
                }
            }
            pose.pushPose();
            pose.translate(0,y/16,0);
            if (rig!=null) {
                pose.mulPose(Axis.ZP.rotation(rig.roll(partial)));
                pose.mulPose(Axis.XP.rotation(rig.pitch(partial)));
            }
            boolean heart=gore && stage(wounds,HEART)>0, gut=gore && stage(wounds,GUT)>0;
            d.box(DARK,0,0,0, 10,8,19);
            d.box(HIDE,0,0,8, 8,7,8);
            for (int i=0;i<5;i++) {
                float z = -7 + i*4;
                if (heart && i==2 || gut && i==3) {
                    d.box(0x3c101d,0,-4.24F,z,9,1.24F,3.72F);
                    for (int s:new int[]{-1,1}) {
                        d.box(0x8a1930,s*2.53F,-4.87F,z,3.92F,1.16F,3.18F);
                        d.link(IVORY,s*4.81F,-4.71F,z,s*3.3F,-6.17F,z-.43F,.84F);
                    }
                    continue;
                }
                d.box(i%2==0 ? RIDGE : HIDE,0,-3+i*.42F,z, 13-i,5,3.7F);
                d.box(HORN,0,-5.6F+i*.42F,z, 2,1.6F,3.3F);
            }
            for (int s=-1;s<=1;s+=2) {
                for (int i=0;i<3;i++) {
                    float z = -5+i*5;
                    if (heart && i==1 || gut && i==2) {
                        cavity(d,s,i==1);
                        continue;
                    }
                    d.box(COPPER, s*5,1,z, 1.3F,4,3.6F);
                    d.box(IVORY,s*5.8F,.5F,z, 1.2F,5.6F,1.25F);
                }
                // The hollow fork opens sideways during the audible warning.
                pose.pushPose();
                pose.translate(s*.25F,-.22F,-.19F);
                pose.mulPose(Axis.ZP.rotation(s*(rig==null?.16F+.68F*flare+.044F*tremor:1.24F)));
                if (lost(wounds,fork(s))) {
                    d.link(RIDGE,0,0,0,s*.9F,-3,.5F,3);
                    d.link(HORN,s*.9F,-3,.5F,s*.36F,-5.47F,1,.81F);
                    if (gore) {
                        d.box(0x73112a,s*.74F,-3,.52F,3.32F,1.05F,3.15F);
                        d.link(0xc65056,s*1.5F,-3.5F,0,s*3.81F,-1,-.84F,.79F);
                        d.link(0x9c2038,s*3.81F,-1,-.84F,s*3.6F,2.45F,-1.43F,.55F);
                    }
                    pose.popPose();
                    continue;
                }
                if (gore && stage(wounds,fork(s))==1)
                    d.box(0x962332,s*1.14F,-4,1,3.42F,1.29F,3.41F);
                d.link(RIDGE,0,0,0,s*1.6F,-6,1,3);
                d.link(HIDE,s*1.6F,-6,1,s*4,-11,2,2.18F);
                d.link(HORN,s*4,-11,2,s*3,-16,4,.92F);
                d.link(HORN,s*1.4F,-6,1,-s*1.7F,-11,-1,1.27F);
                d.link(IVORY,-s*1.7F,-11,-1,-s*1.42F,s<0?-15:-13,0,.59F);
                d.link(RIDGE,s*3,-9,2,s*7,-12,3,1.23F);
                d.link(HORN,s*7,-12,3,s*8.3F,-15,5,.52F);
                for (int k=0;k<3;k++) {
                    float n = 7+k*1.33F;
                    d.link(flare>0 ? FLAME : COPPER,s*(1-k*.69F),-n,-.65F,s*(2+k*.8F),-n-.8F,1,.44F);
                }
                pose.popPose();
            }
            for (int i=0;i<4;i++) {
                float z=i*3.22F-3;
                d.link(RIDGE,0,-4,z,0,-9+i,2+z,2);
                d.link(HORN,0,-9+i,2+z,0,-13+i*1.44F,5+z,.83F);
            }
            pose.translate(0,0,-.45F);
            pose.mulPose(Axis.YP.rotation(turn));
            pose.mulPose(Axis.ZP.rotation(.14F*breath+.07F*tremor));
            pose.mulPose(Axis.XP.rotation(rig!=null?-.035F:.11F-.32F*flare+.054F*breath));
            boolean broken=lost(wounds,JAW);
            d.box(HIDE,0,0,-2, 10,9,7);
            d.box(DARK,0,-2,-6, 9,6,6);
            d.box(RIDGE,0,-3.8F,-5, 7,4,6.7F);
            float jaw = (rig==null?4.4F:2.72F)+flare*3.3F+.33F*breath;
            if (broken) {
                d.box(DARK,0,.38F,-7.92F,7.7F,2.65F,4.15F);
                if (gore) {
                    d.box(0x491021,0,1.33F,-8.63F,7.8F,2.1F,3.44F);
                    d.link(0xa1273b,-1,1,-9.8F,.33F,3.61F,-11.33F,2.17F);
                    d.link(0xc7565c,.33F,3.61F,-11.33F,1.4F,rig==null?6.87F:4.04F,-12.41F,1.64F);
                    d.link(IVORY,-3.2F,1.12F,-9.8F,-4,3.84F,-10.67F,.86F);
                }
            } else {
            d.box(0x0d080e,0,jaw/2,-7.85F,8,jaw+1,4.54F);
            d.box(HIDE,0,jaw+.38F,-7.1F,8,1.42F,6.5F);
            d.box(gore ? 0x7c1e32 : RIDGE,0,jaw,-9.86F,7,.91F,1.23F);
            if (gore && stage(wounds,JAW)==1)
                d.link(0xc54447,-2,jaw,-10.4F,.3F,jaw+1.78F,-11,.93F);
            }
            d.box(gore ? 0x54132a : HIDE,0,-.52F,-9.77F,8,1.36F,1.51F);
            for (int i=-5;i<=5;i++) {
                float x=i*.67F;
                float len = 1.15F+Math.abs(i)*.25F+(i%2==0?.52F:0);
                d.link(IVORY,x,-.53F,-10.52F,x*.78F,len-.54F,-10.93F,.38F);
                if (!broken) d.link(HORN,x,jaw,-10.57F,x*.89F,jaw-len*.68F,-10.83F,.36F);
            }
            for (int s=-1;s<=1;s+=2) {
                for (int i=0;i<4;i++) {
                    d.link(i%2==0 ? HIDE : RIDGE,s*(1+i*1.26F),-5.44F+i*.46F,-5,
                            s*(.53F+i*1.08F),-1.2F,-10.62F+i*.18F,1.29F);
                    d.link(HORN,s*(.53F+i*1.08F),-1.26F,-10.71F+i*.18F,
                            s*(.38F+i*1.01F),-.47F,-10.94F,.39F);
                }
                d.link(RIDGE,s*4,-2,-5,s*5.21F,1,-9,2.22F);
                if (broken) {
                    if (gore) d.link(0x872035,s*4.43F,0,-9.03F,s*4.18F,3.43F,-10.67F,.91F);
                    if (flare>0) d.box(FLAME,s*3.78F,-1.42F,-10.6F,.91F,1.5F,.86F);
                    continue;
                }
                d.link(HORN,s*5,0,-8,s*5.5F,jaw-.3F,-10,1.18F);
                d.link(IVORY,s*5.5F,jaw-.3F,-10,s*3.7F,jaw+1.25F,-12,.71F);
                d.link(gore ? COPPER : RIDGE,s*3.8F,-1,-10.4F,s*4.16F,jaw,-10.45F,.77F);
                d.link(flare>0 ? FLAME : COPPER,s*4.48F,.53F,-10.09F,s*4.89F,jaw-.26F,-10.13F,.35F);
                if (gore) d.link(0x69192c,s*2.39F,jaw,-10.66F,s*2.2F,jaw+1.97F+s*.61F,-10.67F,.28F);
            }
            pose.popPose();
        }

        private void stump(Draw d,int s,float x,float y,float z,int row) {
            float end=x+s*3.39F, depth=z+row*1.66F;
            d.link(HIDE,x,y,z,end,y-1,depth,3.73F);
            if (!gore) return;
            d.box(0x4a0d20,end,y-.89F,depth,2.27F,3.91F,3.78F);
            d.link(0xa21d37,end,y-1,depth,end+s*1.35F,y-1.4F,depth-.41F,2.56F);
            d.link(IVORY,end+s*.66F,y-1.64F,depth,end+s*3.3F,y-2.79F,depth+.48F,1.08F);
            d.link(HORN,end+s*1.26F,y-1.48F,depth+.83F,end+s*2.42F,y-1.17F,depth+1.21F,.68F);
            for (int i=0;i<3;i++) {
                float a=end+s*(.92F+i*.49F), b=depth-1.44F+i*1.05F;
                float drop=rig==null?2+i*1.4F:1.42F+i*.58F;
                d.link(i==1?0xbf4044:0x842039,end,y-.51F,b,a,y+1.25F,b-.38F,1.21F);
                d.link(i==0?0xe36761:0x771128,a,y+1.25F,b-.38F,a+s*(.3F+breath*.17F),y+drop,b,.59F);
            }
        }

        private void cavity(Draw d,int side,boolean chest) {
            float z=chest?0:5;
            boolean severe=lost(wounds,chest?HEART:GUT);
            d.box(0x460f20,side*5.06F,0,z,.89F,7.75F,5.25F);
            for (int i:new int[]{-1,1}) {
                d.link(0x8b1d31,side*5.48F,-3.25F,z+i*2.42F,side*5.64F,3.36F,z+i*2.08F,1.12F);
                d.link(IVORY,side*5.87F,-3.36F,z+i*1.58F,side*7.12F,severe?-1.59F:.4F,z+i*2.1F,.73F);
                d.link(HORN,side*5.5F,3.1F,z+i*1.26F,side*6.91F,2.13F,z+i*1.91F,.68F);
            }
            if (chest) {
                float pulse=severe?0:breath*.24F;
                d.box(0x9c2035,side*6.23F,.25F,z,2.93F+pulse,3.76F+pulse,3.23F+pulse);
                d.link(0xda5359,side*6.01F,-2.86F,z+.91F,side*7.32F,-.79F,z+.44F,.76F);
                d.link(0x592347,side*7.41F,-.71F,z+.44F,side*7.76F,1.53F,z-1.24F,.49F);
                if (severe) {
                    d.box(0x3a0c1c,side*7.69F,.27F,z,.58F,1.87F,1.67F);
                    d.link(0xb53040,side*7.64F,.76F,z,side*8.19F,3.66F,z-.57F,.69F);
                }
            } else {
                for (int i=0;i<3;i++) {
                    float a=side*(6.33F+i*.71F), b=z+i*1.34F-1.2F;
                    float length=severe?(rig==null?5.65F+i*1.37F:2.38F+i*.43F):2.55F;
                    float sway=side*.21F*breath;
                    d.link(0x862038,side*5.27F,-1.85F,b,a,-.61F,b,1.58F);
                    d.link(0xc54e55,a,-.61F,b,a+side+sway,length,b-.51F,1.13F);
                    d.link(0x932037,a+side+sway,length,b-.51F,a+sway,length,b+1,1.25F);
                    d.link(0xb64251,a+sway,length,b+1,a-side*.65F,1.1F,b+.84F,1.01F);
                }
            }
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
