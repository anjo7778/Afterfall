package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import static dev.afterfall.PlantAnatomy.*;

/** Both plants share a root organ. The gunner has three spring arms and the healer a hanging solar disk. */
final class ColonyPlantRenderer extends MobRenderer<ColonyPlant,ColonyPlantRenderer.Model> {
    static final ResourceLocation SKIN=ResourceLocation.withDefaultNamespace("textures/block/calcite.png");
    static final ModelPart CUBE=cube();
    private static ModelPart cube() {
        var mesh=new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("unit",CubeListBuilder.create().texOffs(0,0)
                .addBox(-.5F,-.5F,-.5F,1,1,1),PartPose.ZERO);
        return LayerDefinition.create(mesh,4,4).bakeRoot().getChild("unit");
    }
    ColonyPlantRenderer(EntityRendererProvider.Context ctx) { super(ctx,new Model(),.54F); }
    @Override public ResourceLocation getTextureLocation(ColonyPlant plant) { return SKIN; }
    @Override protected float getFlipDegrees(ColonyPlant plant) { return 0; }

    static final class Model extends EntityModel<ColonyPlant> {
        private static final int DARK=0x183632,LEAF=0x286345,JADE=0x428650,VEIN=0x8cb347,
                LIME=0xc5ed54,IVORY=0xffedaf,LOAM=0x462939,RED=0xc0273e,WINE=0x65122c,
                PINK=0xf28469,BLACK=0x280f23,AMBER=0xeb7724,GOLD=0xffbe31,HONEY=0xffe269;
        private static final int FULL=LightTexture.FULL_BRIGHT;
        private ColonyPlant plant;
        private boolean gore,dead,sun;
        private float age,fall,wind,pulse,t;
        @Override public void setupAnim(ColonyPlant p,float swing,float amount,float age,float yaw,float pitch) {
            plant=p; sun=p.sun(); this.age=age;
            gore=AfterfallConfig.GORE_DETAILS.get();
            dead=p.isDeadOrDying();
            float x=dead?Mth.clamp((p.deathTime+age-p.tickCount)/24,0,1):0;
            fall=x*x*(3-2*x);
            wind=Mth.sin(age*.065F)*(1-fall);
            t=p.elapsed()<0?-1:p.elapsed()+age-p.tickCount;
            pulse=sun && t>=0?Mth.sin(Math.min(1,t/36)*Mth.PI):0;
        }
        @Override public void renderToBuffer(PoseStack pose,VertexConsumer out,int light,int overlay,int tint) {
            var d=new CreatureMesh(CUBE,pose,out,light,dead?OverlayTexture.NO_OVERLAY:overlay,tint);
            base(d);
            Vec3 start=new Vec3(0,16,.54);
            Vec3 tip=plant.lost(STEM)?new Vec3(-1,12.34,.52):
                    new Vec3(.42*wind+4*fall,sun?-8.32+27.84*fall:8.8+9.9*fall,-13*fall);
            stalk(d,start,tip);
            if (sun) {
                boolean cut=plant.lost(STEM);
                float drop=plant.severed(age-plant.tickCount);
                Vec3 hub=cut?new Vec3(2*drop,-8.32+28.32*drop*drop,-14*drop):tip;
                float tilt=cut?-1.55F*drop:-.076F+.066F*wind-.16F*pulse-1.43F*fall;
                d.begin(hub,tilt,.043F*wind,.033F*wind+.27F*fall);
                sunflower(d);
                d.end();
            } else if (!plant.lost(STEM)) {
                for(int i=0;i<3;i++) pod(d,i,tip);
            }
        }
        private void base(CreatureMesh d) {
            d.box(LOAM,0,20.84,.4,8.8,6.13,7.88);
            d.box(DARK,0,17.5,.47,7.19,4.2,6.9);
            for (int i=0;i<6;i++) {
                d.begin(Vec3.ZERO,0,-(i+.5F)*Mth.PI/3,0);
                int s=i%2==0?1:-1;
                d.line(DARK,0,15.9,-1.46,0,19.34,-6.4,3.57);
                d.line(JADE,0,15.43,-2.71,0,18.38,-6.95,.99);
                if (!plant.lost(ROOT+i)) {
                    d.line(LEAF,0,19.34,-6.4,0,22.35,-10.12,2.89);
                    d.line(sun?0x918032:JADE,0,22.35,-10.12,s*3.27,23.29,-13.75,1.26);
                    d.line(LOAM,0,22.13,-10,-s*2.35,23.7,-12,.88);
                } else cut(d,new Vec3(0,19.46,-6.5),2.97);
                d.end();
            }
            for(int i=0;i<7;i++) {
                d.begin(new Vec3(0,16,.3),0,(i+.5F)*Mth.PI*2/7,0);
                float tall=(i%3==0?3:7)+i%2;
                leaf(d,tall*(1-fall*.97),i%2==0?9:12,i%2==0?LEAF:JADE);
                d.end();
            }
            d.box(BLACK,0,18.86,-4.11,6.35,5.77,2.79);
            if (plant.lost(BULB) || dead) {
                if (gore) {
                    for(int s:new int[]{-1,1}) {
                        d.line(RED,s*2.1,16.35,-4.87,s*2.45,19.77,-5.98,1.41);
                        d.line(PINK,s*2.45,19.77,-5.98,s*1.6,22.8,-7.43,.87);
                        d.line(WINE,s*1.4,17.31,-5.48,s*.86,22,-6.76,1.17);
                    }
                }
            } else {
                float beat=.25F*Math.max(0,Mth.sin(age*.37F));
                for(int s:new int[]{-1,1}) {
                    d.boxLit(0xe23445,s*1.02,18.41,-5.48,2.04+beat,2.88+beat,2.49,FULL);
                    d.boxLit(0xff9576,s*1.12,17.8,-6.79,.92,.58,.36,FULL);
                    d.line(IVORY,s*2.86,15.77,-3.55,s*2.62,18.44,-6.18,.77);
                }
                d.boxLit(RED,0,19.96,-5.42,2.88,1.94,2.01,FULL);
            }
        }
        private void leaf(CreatureMesh d,double rise,double spread,int color) {
            Vec3 a=new Vec3(0,0,0),b=new Vec3(0,-rise*.81,-spread*.55),c=new Vec3(0,-rise,-spread);
            d.link(DARK,a,b,3.78,1.71);
            d.link(color,b,c,4.64,1.47);
            d.link(color,c,c.add(0,-rise*.25,-2.43),2.19,.96);
            d.link(VEIN,a.add(0,-.77,0),b.add(0,-.9,0),.68,.73);
            d.link(VEIN,b.add(0,-.9,0),c.add(0,-.77,0),.57,.53);
        }
        private void cut(CreatureMesh d,Vec3 loc,double width) {
            d.box(gore?WINE:LOAM,loc,width,width*.64,width);
            if (!gore) return;
            for(int k=-1;k<=1;k++) {
                Vec3 a=loc.add(k*.33*width,-.43,-width*.44);
                d.link(k==0?PINK:RED,a,a.add(k*.58,2.88+k,-.72),.83,.88);
                d.link(k==0?(sun?GOLD:LIME):WINE,a.add(0,.15,-.49),a.add(k*.72,4.4+k,-1),.53,.49);
            }
        }
        private void stalk(CreatureMesh d,Vec3 start,Vec3 tip) {
            boolean cut=plant.lost(STEM);
            Vec3 joint=start.lerp(tip,.53).add(cut?0:-1.02,0,cut?0:1.1);
            d.link(DARK,start,joint,4.75,4.36);
            d.link(LEAF,joint,tip,3.84,3.97);
            for(int s:new int[]{-1,1}) {
                d.link(sun?0x9e802d:JADE,start.add(s*1.64,0,-1.65),joint.add(s*1.8,0,-1.62),1.19,1.25);
                d.link(sun?VEIN:0x5b9146,joint.add(s*1.8,0,-1.62),tip.add(s*1.47,0,-1.69),.91,1.15);
            }
            if (cut || dead) cut(d,tip,4.54);
            if (cut) return;
            if (sun) for(int s:new int[]{-1,1}) {
                var base=start.lerp(tip,s>0?.23:.38);
                d.begin(base,.1F,-s*1.26F,.13F*wind);
                leaf(d,(6+s*2.7)*(1-fall),12.63,JADE);
                d.end();
            }
            if (gore && (dead || plant.lost(DISK))) {
                for(int i=-1;i<=1;i++) {
                    var a=start.add(i*1.34,-.2,-2.32);
                    d.link(RED,a,joint.add(i*2.76,0,-2.85),1.34,1.24);
                    d.link(i==0?GOLD:PINK,joint.add(i*2.76,0,-2.85),tip.add(i*1.53,0,-2.17),.91,.94);
                }
            }
        }
        private void pod(CreatureMesh d,int i,Vec3 fork) {
            int s=i==0?0:i==1?1:-1;
            var q=center(plant,i);
            boolean active=plant.bud()==i && t>=0;
            float load=active?Mth.clamp(t/16,0,1)*Mth.clamp((21-t)/5,0,1):0;
            float kick=active && t>16?Mth.sin(Mth.clamp((t-16)/6,0,1)*Mth.PI):0;
            Vec3 hub=new Vec3(q.x*16+.41*wind+.82*load*Mth.sin(t*2),24-q.y*16+.29*wind,-q.z*16+1.92*load-3.15*kick);
            hub=hub.lerp(new Vec3(11.7*s+2,19.38,-13.31+5.29*s*s),fall);
            Vec3 elbow=fork.lerp(hub,.5).add(s*1.62,1.21,2.29);
            d.link(DARK,fork,elbow,3.1,3.21);
            d.link(VEIN,fork.add(0,0,-1.46),elbow.add(0,0,-1.42),.83,.97);
            if (plant.lost(i)) {
                cut(d,elbow,3.6);
                if (gore) for (int side:new int[]{-1,1}) {
                    d.link(LEAF,elbow.add(side,0,0),elbow.add(side*3.13,-2,0),1.34,1.52);
                    d.link(RED,elbow.add(side,-.33,-1),elbow.add(side*2.78,-2.17,-.87),.91,.97);
                }
                return;
            }
            d.link(LEAF,elbow,hub,2.96,3.18);
            d.begin(hub,-.23F+.07F*wind+.42F*kick-1.05F*fall,.26F*s,s*.35F+.05F*wind);
            float width=(i==0?1.1F:.86F)*(1+.17F*load);
            d.pose.scale(width,i==0?1.07F:.85F,width);
            // Split seed case. The two halves spread as the peas press forward.
            d.box(DARK,0,.19,1.07,6.33,9.55,4.4);
            d.box(LOAM,0,0,-.76,5.63,9.99,1.92);
            for(int side:new int[]{-1,1}) {
                double x=side*(2.78+.83*load);
                d.line(LEAF,side*1.22,5.25,0,x,2.62,-.85,2.42);
                d.box(JADE,x,-.08,-.23,2.32,7.27,4.36);
                d.line(LEAF,x,-3.16,-.52,side*1.42,-5.82,-.37,2.28);
                d.line(VEIN,x,-3.45,-2.61,x,3.67,-2.61,.76);
                d.line(VEIN,x,-3.45,-2.54,side*1.29,-5.97,-1.47,.8);
                d.line(LEAF,side*1.37,-5.56,0,side*2.38,-8.28,1.11,1.11);
                d.line(VEIN,side*2.35,-8.12,1.11,side*3.52,-8.71,2.47,.65);
                for(int k=-1;k<=1;k++) {
                    double y=k*2.95;
                    d.line(IVORY,x-side*.24,y+.55,-2.77,x-side*1.03,y-.39,-3.18,.62);
                    d.line(LEAF,x,y,1.13,x+side*1.83,y-1.68,1.92,.97);
                }
            }
            for(int k=-1;k<=1;k++) {
                double y=k*3.09, z=-2.37-1.34*load+.49*Math.abs(k);
                d.box(0x598a24,0,y,z,3.55,3.14,2.76);
                d.boxLit(k==0?LIME:0x9ddc33,0,y-.36,z-.66,3.19,2.49,2.43,active?FULL:d.light);
                d.boxLit(0xf6ff98,.58,y-.91,z-2.01,1.12,.68,.35,FULL);
                d.box(0x447225,-.67,y+.22,z-1.89,.79,.53,.27);
            }
            d.end();
        }
        private void sunflower(CreatureMesh d) {
            boolean live=!dead && plant.functional() && plant.charge()>=ColonyPlant.COST;
            d.box(DARK,0,0,2.17,10.09,10.09,4.55);
            for(int i=0;i<12;i++) {
                d.pose.pushPose();
                d.pose.mulPose(Axis.ZP.rotation(i*Mth.PI/6));
                d.line(LEAF,0,-2.72,3.91,0,-8.02,1.55,2.28);
                if (plant.lost(i)) {
                    cut(d,new Vec3(0,-6.4,-1.62),3.03);
                } else {
                    float curl=.075F+.093F*Mth.sin(age*.08F+i)+.12F*(i%2)-.31F*pulse;
                    d.begin(new Vec3(0,-4.41,-1),curl,0,0);
                    d.box(0xb85721,0,-3.32,0,3.42,6.54,1.56);
                    d.box(AMBER,0,-4.97,-.37,4.08,5.64,1.45);
                    d.box(i%2==0?GOLD:HONEY,0,-6.76,-.81,3.46,4.91,1.31);
                    d.box(i%2==0?HONEY:IVORY,0,-9.1,-1.16,2.21,2.24,.96);
                    d.box(IVORY,0,-10.52,-1.52,1.18,1.32,.76);
                    d.line(0xcc6926,0,-2.08,-1.22,0,-7.94,-1.67,.59);
                    for(int s:new int[]{-1,1}) {
                        d.line(GOLD,s*.13,-3.27,-1.34,s*1.42,-5.18,-1.64,.45);
                        d.box(IVORY,s*1.57,-6.68,-1.31,.58,1.8,.66);
                    }
                    d.end();
                    d.begin(new Vec3(0,-4.3,1.88),-.38F,0,.35F);
                    d.box(0xc24d21,0,-4,0,3.76,7.79,1.49);
                    d.box(AMBER,0,-7.52,0,2.51,2.88,1.1);
                    d.box(GOLD,0,-9.12,0,1.27,1.89,.79);
                    d.end();
                }
                d.pose.popPose();
            }
            d.box(LOAM,0,0,-1.44,10.83,10.83,3.42);
            d.box(BLACK,0,0,-3.08,8.22,8.22,1.1);
            for(int i=0;i<16;i++) {
                d.begin(Vec3.ZERO,0,0,i*Mth.PI/8);
                d.box(i%2==0?0x8d3827:0xb34721,0,-5.24,-2.47,2.21,2.77,2.57);
                d.boxLit(live?GOLD:0x944128,0,-5.66,-3.89,1.11,1.27,.62,live?FULL:d.light);
                if (i%2==0) d.line(IVORY,0,-4.43,-3.57,.27,-3.41,-4.89,.53);
                d.end();
            }
            if (plant.lost(DISK) || dead) {
                if (gore) for(int i=-2;i<=2;i++) {
                    double x=i*1.33,y=2.72-i*i*.53;
                    d.line(RED,x,-3.86,-3.73,x*1.26,-1.22+Math.abs(i),-4.47,.91);
                    d.line(PINK,x*1.26,-1.22+Math.abs(i),-4.47,x*1.51,.51+Math.abs(i),-4.74,.55);
                    d.line(WINE,x,y,-4.11,x*1.47,6.56-i*.51,-5.38,1.38);
                    d.line(i%2==0?GOLD:RED,x,y+.36,-4.82,x*1.56,8.37+i,-5.84,.75);
                    d.box(i%2==0?HONEY:PINK,x*1.56,8.48+i,-5.84,1.05,1.23,.86);
                }
                return;
            }
            // Golden nectar cells are brightest during a transfer, dull when reserves run out.
            for(int i=-2;i<=2;i++) for(int j=-2;j<=2;j++) {
                double r=Math.hypot(i,j);
                if (r>2.31) continue;
                double x=i*1.58,y=j*1.6,z=-5.67+.58*r-pulse*.68;
                int tint=r<1?0xfff6a3:r<1.5?HONEY:GOLD;
                d.box(0xc35322,x,y,z,1.53,1.57,2.63);
                d.boxLit(live?tint:0xa7582c,x,y,z-1.41,1.19,1.17,.77,live?FULL:d.light);
                d.boxLit(live?IVORY:0xd08832,x-.21,y-.19,z-1.91,.39,.49,.33,live?FULL:d.light);
            }
            for(int s:new int[]{-1,1}) {
                d.line(AMBER,s*3.71,3.91,-3.71,s*4.19,6.02,-4.78,.73);
                d.line(GOLD,s*4.19,6.02,-4.78,s*3.74+.56*wind,8.63+s,-4.64,.53);
                d.boxLit(HONEY,s*3.74+.56*wind,8.89+s,-4.64,1.12,1.41,1.12,live?FULL:d.light);
            }
        }
    }
}
