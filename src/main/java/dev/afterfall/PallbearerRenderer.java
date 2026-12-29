package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import static dev.afterfall.InfectedAnatomy.Part.*;

/** One sculpt for a live scavenger, a collapsing body and a late observer's snapshot. */
final class PallbearerRenderer extends MobRenderer<Pallbearer,PallbearerRenderer.Model> {
    private static final ResourceLocation MAT=ResourceLocation.withDefaultNamespace("textures/block/calcite.png");
    PallbearerRenderer(EntityRendererProvider.Context ctx) { super(ctx,new Model(),.74F); }
    @Override public ResourceLocation getTextureLocation(Pallbearer p) { return MAT; }

    void corpse(AfterfallRagdoll rig,Pallbearer p,PoseStack pose,MultiBufferSource buffers,int light,float t) {
        model.wounds=p.wounds();
        model.rig=rig;
        model.partial=t;
        model.grip=null;
        model.breath=model.crouch=model.threat=model.sway=model.look=model.stride=0;
        try {
            model.renderToBuffer(pose,buffers.getBuffer(model.renderType(MAT)),light,OverlayTexture.NO_OVERLAY,-1);
        } finally { model.rig=null; }
    }

    static final class Model extends EntityModel<Pallbearer> {
        static final int COAT=0x334847,SEAM=0x53716a,PATCH=0x698077,SHADOW=0x1b292d,
                INK=0x190f19,LEATHER=0x56362c,EDGE=0x966345,RUST=0xa13f2b,GOLD=0xd6a261,
                SKIN=0x928379,SCAR=0x694749,LINEN=0xc2ad86,BONE=0xe5d3b1,TEETH=0xffe8bf,
                BLOOD=0x852237,MEAT=0xc54746,DARK=0x4c1020,BOOT=0x322731;
        private final ModelPart cube;
        private float breath,crouch,threat,sway,look,stride,partial;
        private int wounds;
        private Vec3 grip;
        private AfterfallRagdoll rig;
        private boolean gore;
        Model() {
            var mesh=new MeshDefinition();
            mesh.getRoot().addOrReplaceChild("unit",CubeListBuilder.create().texOffs(0,0)
                    .addBox(-.5F,-.5F,-.5F,1,1,1),PartPose.ZERO);
            cube=LayerDefinition.create(mesh,4,4).bakeRoot().getChild("unit");
        }
        @Override public void setupAnim(Pallbearer p,float swing,float speed,float age,float yaw,float pitch) {
            rig=null;
            wounds=p.wounds();
            partial=Mth.clamp(age-p.tickCount,0,1);
            float phase=swing*.54F;
            float gait=Math.min(1,speed*2.7F);
            stride=Mth.sin(phase)*gait;
            sway=Mth.cos(phase)*gait;
            breath=Mth.sin(age*.097F);
            look=Mth.clamp(yaw*Mth.DEG_TO_RAD,-.63F,.63F);
            threat=p.state()==Pallbearer.WARN?1:0;
            crouch=p.state()==Pallbearer.STOOP || p.state()==Pallbearer.LAY?1:p.state()==Pallbearer.HAUL?.32F:0;
            if (SPINE.destroyed(wounds) || LEFT_LEG.destroyed(wounds) || RIGHT_LEG.destroyed(wounds)) crouch+=.42F;
            grip=null;
            var r=AfterfallRagdoll.gripped(p);
            if (r instanceof Remains) {
                // Local coordinates of the neck on the lifted, trailing body.
                var gap=r.getPosition(partial).subtract(p.getPosition(partial));
                float angle=Mth.rotLerp(partial,p.yBodyRotO,p.yBodyRot);
                Vec3 front=Vec3.directionFromRotation(0,angle);
                Vec3 flat=gap.multiply(1,0,1);
                Vec3 point=flat.scale(Math.max(0,1-.49/Math.max(.01,flat.length())));
                grip=new Vec3(point.dot(new Vec3(front.z,0,-front.x))*16,14-gap.y*16,-point.dot(front)*16);
            }
        }
        @Override public void renderToBuffer(PoseStack pose,VertexConsumer out,int light,int overlay,int tint) {
            var d=new Draw(pose,out,light,overlay,tint);
            gore=AfterfallConfig.GORE_DETAILS.get();
            boolean dead=rig!=null;
            Vec3 neck=dead?rig.pallNeck(partial):new Vec3(.81*sway,-11.75+.54*breath+5*crouch+Math.abs(stride)-threat,-2.45-2.6*crouch);
            Vec3 hip=dead?rig.pallHips(partial):new Vec3(.69*sway,3.8+1.8*crouch+Math.abs(stride),1.6);
            Vec3 head=dead?rig.pallHead(partial):neck.add(-.5*look,.35+breath*.3+2*crouch-1.5*threat,-8.6F);
            float angle=(float)Math.atan2(hip.z-neck.z,hip.y-neck.y);
            d.begin(neck,angle,0,0);
            torso(d);
            d.end();
            d.link(COAT,neck,head,7,7);
            d.begin(head,dead?-1.35F:.06F+.09F*breath+.36F*crouch-.17F*threat,look,.09F*breath-.12F);
            face(d);
            d.end();
            for (int s=-1;s<=1;s+=2) {
                Vec3 shoulder=neck.add(9*s,2+.46*s*stride,0);
                Vec3 root=hip.add(s*3,0,0);
                if ((s>0?LEFT_ARM:RIGHT_ARM).destroyed(wounds)) stump(d,shoulder,s,dead);
                else arm(d,s,shoulder);
                if ((s>0?LEFT_LEG:RIGHT_LEG).destroyed(wounds)) stump(d,root,s,dead);
                else leg(d,s,root);
            }
        }

        private void face(Draw d) {
            // Hood, a sunken porcelain face with uneven sockets, exposed pegs and a split lower jaw.
            d.box(SHADOW,0,-.7,1.1,11,11,9);
            d.box(COAT,0,-5.44,1,10.22,2.53,8.66);
            d.box(SCAR,0,.3,-2.66,8.68,9.91,4.3);
            d.box(INK,0,.89,-4.66,8.25,6.01,1.02);
            d.box(BONE,0,-3.44,-4.17,8.71,3.6,2.94);
            d.box(LINEN,-1.3,-5.09,-3.75,6.32,1.13,3.12);
            if (gore && BRAIN.hurt(wounds)) {
                d.box(DARK,2.52,-4.58,-4.8,4.21,3.2,2.1);
                for(int i=0;i<3;i++) d.box(i%2==0?0xaa4054:0xd8756c,1.19+i*1.17,-4.82,-5.41,1.11,2.04-i*.27,1.65);
            }
            for (int s=-1;s<=1;s+=2) {
                d.line(s<0?SEAM:COAT,s*4.82,-5.8,-2.45,s*5.28,2.92,-1.98,2.35);
                d.line(SHADOW,s*5.11,2.51,-1.93,s*4.76,s<0?8.6:6.24,-1.25,1.47);
                d.box(INK,s*2.13,-.98,-5.06,3.39,2.21,1.28);
                d.line(s<0?BONE:LINEN,s*.61,-1.86,-5.64,s*4.29,-2.69,-5.35,.97);
                d.box(LINEN,s*3.83,.28,-4.94,1.3,2.71,1.29);
                d.line(BONE,s*3.79,.23,-5.36,s*2.55,1.41,-5.51,1.12);
                if (!BRAIN.destroyed(wounds)) {
                    d.box(RUST,s*2.09,-.99,-5.77,.96,.73,.34);
                    d.box(0xffca73,s*2.13,-1.04,-5.98,.49,.45,.14);
                }
                if (!JAW.destroyed(wounds)) {
                    d.line(SKIN,s*3.63,1.51,-3.99,s*2.48,5.12+threat*1.35,-4.73,1.34);
                    d.box(LINEN,s*1.21,5.03+threat*1.35,-4.79,2.43,1.41,2.6);
                }
            }
            d.box(BONE,0,-.56,-5.38,1.14,2.76,1.07);
            d.box(INK,0,.93,-5.14,1.21,.92,1.01);
            d.box(INK,0,3.35,-4.94,5.24,3.66,1.18);
            for(int i=-2;i<=2;i++) {
                d.box(TEETH,i*.97,2.12,-5.76,.79,i%2==0?1.86:1.16,.88);
                if (!JAW.destroyed(wounds))
                    d.box(LINEN,i*.96,4.19+threat*1.35,-5.58,.66,i%2==0?1.2:1.72,.84);
                else if (gore) d.box(i%2==0?MEAT:DARK,i*.93,4.06,-5.42,.86,2.31+i*.6,.85);
            }
            for(int i=0;i<3;i++) d.box(LEATHER,-3.23+i*.83,-4.68+i*.99,-5.7,1.43,.29,.23);
        }

        private void torso(Draw d) {
            boolean dead=rig!=null;
            // Scapular mantle, the vertebral ridge and projecting broken ribs.
            d.box(SHADOW,0,6.6,0,11.49,15.85,8);
            d.box(COAT,0,2.8,.08,17.44,10,10.5);
            d.box(SEAM,0,-1.33,1.04,14.36,6.82,10.7);
            d.box(COAT,0,-4.1,1.77,10.08,4.03,7.24);
            d.box(SHADOW,0,4.92,dead?3.38:5.45,10.3,12.22,dead?2.34:4.76);
            for(int i=0;i<8;i++) {
                double y=-5.24+i*2.2, z=dead?4.6:8-Math.abs(i-4)*.92;
                boolean broken=gore && SPINE.hurt(wounds) && i>=3 && i<=5;
                d.box(broken?DARK:SCAR,0,y,z,4.7,2.33,2.41);
                d.box(broken?MEAT:LINEN,0,y,z+1.24,2.5,1.79,1.67);
                if (dead || broken) continue;
                d.line(BONE,0,y,z+1.21,0,y-1.37,z+2.95,1.24);
                for (int s=-1;s<=1;s+=2) {
                    d.line(SKIN,s*1.3,y,z+.39,s*(4.81+i*.32),y+.75,z-.31,1.41);
                    if (i<4) d.line(BONE,s*2.3,y,z+.42,s*(5.56+i*.71),y-3.77+i*.34,z+1.71,.93);
                }
            }
            d.box(LEATHER,0,14.69,0,12.6,3.55,8.89);
            d.box(GOLD,-1.72,14.63,-4.66,3,2.24,.73);
            d.box(LEATHER,-1.72,14.63,-5.07,1.75,1.14,.58);
            for(int s=-1;s<=1;s+=2) {
                d.box(s==1?COAT:SEAM,s*7.71,2.06,-.37,5.98,8.59,10.5);
                d.line(LEATHER,s*7.2,-1,-5.47,s*4.76,13,-4.39,2.22);
                d.line(EDGE,s*7.86,-1,-6.45,s*5.43,12,-5.31,.45);
                d.box(GOLD,s*6.94,4.62,-6.12,2.8,1.47,.67);
                d.box(BOOT,s*6.94,4.53,-6.49,1.76,.76,.31);
                for(int i=0;i<3;i++) {
                    double h=dead?3.8:6.2+((i+(s>0?1:0))%3)*1.97;
                    d.box(i==0?SEAM:COAT,s*(5.2-i*1.95),16+h*.49,2.66+i*.74,2.13,h,1.44);
                    d.box(SHADOW,s*(5.2-i*1.95),15.6+h,2.7+i*.74,1.93,.93,1.47);
                }
                d.box(COAT,s*4.83,17.53,-2.14,3.1,4.2,4.95);
            }
            // Narrow sternum between two torn lapels, with oxidized brass mortuary tags.
            d.box(BOOT,0,7.82,-4.51,8.58,11.8,1.34);
            d.box(SCAR,0,8.36,-5.23,7.13,9.91,.87);
            for (int s=-1;s<=1;s+=2) {
                var lung=s<0?RIGHT_LUNG:LEFT_LUNG;
                if (gore && lung.hurt(wounds)) {
                    d.box(DARK,s*2.38,6.55,-5.78,4.2,6.61,1.5);
                    for(int i=0;i<2;i++)
                        d.box(i==0?0xa34152:0xd6777b,s*(1.59+i*1.62),6.74,-6.65,1.65,lung.destroyed(wounds)?3.23:5.42,1.79);
                }
                for (int i=0;i<4;i++) {
                    double y=4.56+i*1.69;
                    boolean split=gore && (lung.hurt(wounds) || HEART.hurt(wounds)) && i>0;
                    d.line(split?BONE:SKIN,s*4.37,y,-5.59,s*(split?3.23:.59),y+1.02,-6.32-(split?1.69:0),.84);
                }
            }
            if (gore && HEART.hurt(wounds)) {
                d.box(DARK,0,8.12,-6.63,4.05,4.25,1.44);
                d.box(MEAT,.48,8.57,-7.75,2.91,3.03,2.32);
                d.line(BLOOD,1,7.69,-8.7,-1,6.04,-7.32,.84);
            }
            if (gore && GUT.hurt(wounds)) {
                d.box(DARK,0,12.55,-5.37,8.7,4.73,2.51);
                for(int i=0;i<4;i++) {
                    double x=i*1.76-2.62,y=dead?15.1:16.8+Math.sin(i*2+breath*.31)*1.79;
                    d.line(i%2==0?MEAT:BLOOD,x,12,-6.18,x-.8,y,-7.94,1.32);
                    d.line(0xd16a63,x-.8,y,-7.94,x+1.26,y-.25,-7.63,1.24);
                    d.line(BLOOD,x+1.26,y-.25,-7.63,x+.81,13.13,-6.31,1.1);
                }
            } else {
                d.box(LEATHER,0,12,-5.36,9.27,2.11,1.34);
                for(int i=0;i<5;i++) d.box(EDGE,-3.62+1.7*i,12,-6.08,.39,.45,.23);
            }
            d.line(GOLD,-6.83,5.47,-6.35,-7.91,10.42,-6.32,.42);
            d.box(LINEN,-7.92,10.62,-6.38,2.14,3.26,.57);
            for(int i=0;i<3;i++) d.box(BOOT,-7.92,10.1+i*.61,-6.74,1.4-i*.24,.23,.16);
        }
        private static Vec3 bend(Vec3 start,Vec3 end,Vec3 pole,double length) {
            Vec3 delta=end.subtract(start);
            Vec3 axis=delta.normalize();
            Vec3 out=pole.subtract(axis.scale(pole.dot(axis))).normalize();
            return start.lerp(end,.49).add(out.scale(Math.sqrt(Math.max(.64,length*length-.25*delta.lengthSqr()))));
        }

        private void arm(Draw d,int s,Vec3 shoulder) {
            boolean dead=rig!=null;
            boolean pulling=grip!=null && (s<0 || RIGHT_ARM.destroyed(wounds));
            Vec3 elbow,wrist;
            if (dead) {
                elbow=rig.pallJoint(s,true,false,partial);
                wrist=rig.pallJoint(s,true,true,partial);
                if (wrist==null || elbow==null) return;
            } else {
                Vec3 palm=pulling?grip.add(s*1.79,0,0):new Vec3(
                        s*(12.47+4.58*threat-5.69*crouch),17.79-8.24*threat-Math.abs(stride),
                        -6.37+stride*6.88*s-7.1*crouch-7*threat);
                wrist=palm.add(shoulder.subtract(palm).normalize().scale(2.56));
                elbow=bend(shoulder,wrist,new Vec3(s*.57,0,1),13.68);
            }
            // The outside sleeve carries a faded first-aid patch on one side.
            double h=d.between(shoulder,elbow);
            d.box(SHADOW,0,h*.47,0,5.98,h,6.37);
            d.box(COAT,0,h*.3,0,7.1,h*.83,7.62);
            d.box(SEAM,0,-.63,0,7.6,3.74,8.01);
            d.box(s<0?RUST:LEATHER,0,h*.39,0,7.3,3.8,7.94);
            if (s<0) {
                for (int k=0;k<2;k++) {
                    d.box(LINEN,0,h*.39,-4.07,k==0?2.72:.96,k==0?.94:2.89,.34);
                    d.box(LINEN,-3.77,h*.39,0,.34,k==0?.94:2.94,k==0?2.72:.96);
                }
            } else {
                for(int i=0;i<4;i++) d.box(EDGE,i*1.27-1.91,h*.39,-4.11,.53,.65,.3);
            }
            for(int i=0;i<4;i++) d.box(i%2==0?COAT:SEAM,-2.52+i*1.63,h*.72,-3.18,1.58,1.47+(i%3)*1.62,1.12);
            d.end();
            d.box(SCAR,elbow,5.08,5.21,5.29);
            h=d.between(elbow,wrist);
            var part=s<0?RIGHT_ARM:LEFT_ARM;
            d.box(gore && part.hurt(wounds)?BLOOD:SKIN,0,h*.5,0,3.43,h,3.82);
            d.box(SCAR,0,h*.24,0,4.07,h*.52,4.8);
            d.line(LINEN,s*1.83,.22,-1.48,s*1.54,h*.79,-1.8,1.06);
            d.line(SKIN,-s*1.56,.4,-2.21,-s*.93,h*.97,-1.96,.81);
            for (int j=0;j<3;j++) d.box(j==1?EDGE:LINEN,0,h*(.25+.119*j),0,4.87,1.46,5.23);
            d.box(BOOT,0,h-.98,0,4.51,2.93,4.52);
            d.box(GOLD,0,h-1.43,-2.33,2.49,1.45,.37);
            d.box(SCAR,0,h+1.48,0,4.84,3.42,3.61);
            double length=dead?1.86:pulling?2.58:3.13;
            for (int i=0;i<4;i++) {
                double x=(i-1.5)*1.24,y=h+length+2.49-Math.abs(i-1.4)*.57;
                d.line(SKIN,x,h+2.37,-.54,x*1.13,y,-.04,.97);
                d.line(LINEN,x*1.13,y,-.04,x*.94,y+.84,pulling?-2.81:-1.65,.71);
                d.line(TEETH,x*.94,y+.84,pulling?-2.81:-1.65,x*.85,y-.09,pulling?-3.34:-2.61,.46);
            }
            d.line(SKIN,-s*1.64,h+.56,-.19,-s*3.2,h+2,-1.84,1.36);
            d.line(BONE,-s*3.2,h+2,-1.84,-s*2.53,h+3.62,-2.06,.84);
            d.end();
        }

        private void leg(Draw d,int s,Vec3 root) {
            Vec3 knee,ankle;
            if (rig!=null) {
                knee=rig.pallJoint(s,false,false,partial);
                ankle=rig.pallJoint(s,false,true,partial);
                if (knee==null || ankle==null) return;
            } else {
                double step=stride*s;
                ankle=new Vec3(s*(4.54+.6*sway),21.72-3.1*Math.max(s*sway,0),1.63-step*6.43);
                knee=bend(root,ankle,new Vec3(s*.48,0,-1),9.72);
            }
            double h=d.between(root,knee);
            d.box(SHADOW,0,h*.48,0,5.14,h+1,5.21);
            d.box(COAT,0,h*.29,0,5.77,h*.62,5.88);
            d.box(LEATHER,0,h*.59,0,5.62,1.43,5.85);
            d.end();
            d.box(LEATHER,knee,5.09,4.52,5.29);
            d.box((s>0?LEFT_LEG:RIGHT_LEG).hurt(wounds) && gore?BLOOD:EDGE,knee.add(0,-.03,-2.03),3.6,3.1,2.27);
            h=d.between(knee,ankle);
            d.box(BOOT,0,h*.49,0,4.18,h,4.7);
            for (int i=0;i<3;i++) d.box(i==1?LEATHER:SKIN,0,h*(.26+i*.17),0,4.41,1.26,5.12);
            d.end();
            d.begin(ankle,rig==null?0:-1.02F,s*.15F,0);
            d.box(BOOT,0,-.11,-.87,5.32,3.47,7.33);
            d.box(LEATHER,0,.26,-3.72,5.42,2.56,3.88);
            d.box(INK,0,1.62,-1.48,5.56,1.07,8.59);
            d.end();
        }
        private void stump(Draw d,Vec3 base,int s,boolean dead) {
            Vec3 end=base.add(1.04*s,dead?0:3.07,dead?-2.84:0);
            d.link(SHADOW,base,end,5.37,5.37);
            if (gore) {
                d.box(BLOOD,end,4.63,3.4,3.6);
                d.link(BONE,end,end.add(.67*s,dead?-.2:2.6,dead?-2.19:-.54),1.53,1.53);
                d.link(MEAT,end.add(-s*1.72,0,.52),end.add(-s*1.52,dead?.22:4,dead?-2.54:.8),.86,.86);
            }
        }

        private final class Draw {
            final PoseStack pose;
            final VertexConsumer out;
            final int light,overlay,color;
            Draw(PoseStack p,VertexConsumer v,int l,int o,int c) { pose=p; out=v; light=l; overlay=o; color=c; }
            void begin(Vec3 p,float x,float y,float z) {
                pose.pushPose();
                pose.translate(p.x/16,p.y/16,p.z/16);
                pose.mulPose(new Quaternionf().rotationYXZ(y,x,z));
            }
            double between(Vec3 a,Vec3 b) {
                Vec3 v=b.subtract(a);
                pose.pushPose();
                pose.translate(a.x/16,a.y/16,a.z/16);
                if(v.lengthSqr()>.00001) pose.mulPose(new Quaternionf().rotationTo(0,1,0,(float)v.x,(float)v.y,(float)v.z));
                return v.length();
            }
            void end() { pose.popPose(); }
            void line(int rgb,double x,double y,double z,double a,double b,double c,double w) {
                link(rgb,new Vec3(x,y,z),new Vec3(a,b,c),w,w);
            }
            void link(int rgb,Vec3 a,Vec3 b,double w,double depth) {
                double len=between(a,b);
                box(rgb,0,len*.5,0,w,len+.28,depth);
                end();
            }
            void box(int rgb,Vec3 v,double w,double h,double dep) { box(rgb,v.x,v.y,v.z,w,h,dep); }
            void box(int rgb,double x,double y,double z,double w,double h,double dep) {
                pose.pushPose();
                pose.translate(x/16,y/16,z/16);
                pose.scale((float)w,(float)h,(float)dep);
                cube.render(pose,out,light,overlay,FastColor.ARGB32.multiply(color,0xff000000|rgb));
                pose.popPose();
            }
        }
    }
}
