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

/** Both plants share a root organ. The gunner has a spring-loaded seed chamber and the healer a hanging solar disk. */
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
                rattle(d,tip);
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
                float tall=sun?(i%3==0?3:7)+i%2:2.55F+i%2;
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
        private float draw() {
            if (dead || t<0 || t>=ColonyPlant.WINDUP) return 0;
            float f=t/ColonyPlant.WINDUP;
            return f*f*(3-2*f);
        }
        private float recoil() {
            if (dead || t<ColonyPlant.WINDUP) return 0;
            float f=t-ColonyPlant.WINDUP;
            return f<2?f*.5F:1-Mth.sin(Math.min(1,(f-2)/7)*Mth.PI*.5F);
        }
        private void rattle(CreatureMesh d,Vec3 fork) {
            float load=draw(),kick=recoil();
            boolean broken=plant.lost(LAUNCHER);
            for(int side:new int[]{1,-1}) reserve(d,side,fork,load);
            // Two tendons keep the horizontal seed case sprung against the stalk.
            Vec3 hinge=new Vec3(.44*wind,24-16*HEIGHT+.23*wind+.4*load-.65*kick,
                    .48*wind+1.03*load+3.06*kick).lerp(new Vec3(2,17.46,-15.63),fall);
            Vec3 collar=fork.lerp(hinge,.60).add(0,0,2.21);
            d.link(LEAF,fork,collar,3.22,3.46);
            for (int s:new int[]{-1,1}) {
                d.link(VEIN,fork.add(s*1.26,0,-1.13),collar.add(s*1.38,0,-1.25),.76,1);
                d.link(DARK,collar,collar.add(s*3.52,-2.25,1.16),1.63,1.94);
            }
            if (broken) {
                cut(d,collar,4.31);
                if (gore) for (int s:new int[]{-1,1}) {
                    var a=collar.add(s*1.52,-.56,-1.56);
                    var b=a.add(s*1.4,-1.87,-.83);
                    d.link(RED,a,b,1.43,1.1);
                    d.link(PINK,b,b.add(s*.5,3.2,-1.74),.8,.75);
                    d.link(LIME,a,a.add(-s*.8,2.6,-1.72),.51,.47);
                }
                return;
            }
            d.link(DARK,collar,hinge,3.83,3.76);
            float aim=t>=0?plant.tilt():.029F+.034F*wind;
            d.begin(hinge,Mth.lerp(fall,aim-.145F*kick,-.34F),0,.042F*wind+.48F*fall);
            // A ridged husk, translucent seed chambers and a helical spray of swept-back bracts.
            float swell=1+.084F*load-.047F*kick;
            d.pose.scale(swell,swell,1);
            d.box(DARK,0,0,1.37,10.44,9.61,9.28);
            d.box(0x56972f,0,-.74,2.61,8.47,9.72,8.49);
            d.box(0x3c8143,0,-.98,6.97,6.31,6.38,3.67);
            d.box(LEAF,0,-1.39,9.18,4.96,4.44,2.43);
            for (int s:new int[]{-1,1}) {
                d.box(JADE,s*4.29,.11,1.58,3.23,6.5,8.46);
                d.box(0x294632,s*5.89,0,1.83,.76,3.32,7.24);
                for(int i=0;i<3;i++) {
                    double z=-.91+i*2.63;
                    d.box(i==0?0x87ba28:0x639c31,s*6.19,-.06,z,1.08,2.48,2.26);
                    d.boxLit(i==0?0xdaf04a:0xaacf2f,s*6.74,-.54,z,.18,.73,1.46,load>.3F?FULL:d.light);
                }
                for (int v:new int[]{-1,1}) {
                    d.line(v<0?0xace044:0x599432,s*4.22,v*2.69,-4.67,s*5.9,v*2.17,3.76,1.56);
                    d.line(v<0?VEIN:JADE,s*5.9,v*2.17,3.76,s*2.27,v*1.66,9.03,1.22);
                }
                d.line(LEAF,s*4.56,2.9,3.88,s*6.77,3.4,8.48,2.1);
                d.line(VEIN,s*6.77,3.4,8.48,s*7.21,1.95,11.85,1.05);
            }
            for(int i=0;i<3;i++) {
                d.begin(new Vec3(0,-3.03,1.33+i*2.44),-.13F-.1F*i,0,(i-1)*.42F);
                Vec3 fold=new Vec3(0,-3.26,4.38);
                d.link(i==1?JADE:LEAF,Vec3.ZERO,fold,3.76,1.74);
                d.link(i==1?0x81b635:JADE,fold,fold.add(0,-.59,4.98),2.55,1.09);
                d.line(VEIN,0,-.51,0,0,-4.07,4.51,.73);
                d.line(LIME,0,-4.07,4.51,0,-4.16,9.16,.54);
                d.end();
            }
            d.box(BLACK,0,0,-3.88,7.56,7.47,2.54);
            // Each rib opens independently to let a single seed through the six-lobed throat.
            for (int i=0;i<6;i++) {
                d.begin(Vec3.ZERO,0,0,i*Mth.PI/3);
                double spread=.66*load+.31*kick;
                double rim=3.17+spread, z=-11.41-(i%2)*.85;
                Vec3 shoulder=new Vec3(0,-4.68,-1.41);
                Vec3 lip=new Vec3(0,-rim,-8.7);
                Vec3 tip=new Vec3(0,-rim-.73-spread*.33,z);
                d.link(i%2==0?0x83bc30:0x5da22f,shoulder,lip,4.81,2.48);
                d.link(i%2==0?0x9ed638:0x7ab82e,lip,tip,3.86,1.87);
                d.link(0xd7e853,lip.add(0,-1.14,0),tip.add(0,-.9,.11),.91,.66);
                d.line(0xbbda4e,0,-6.01,-1.61,0,-rim-1.29,-8.56,.88);
                d.line(LOAM,0,-2.19,-4.66,0,-rim+1.01,-8.91,2.4);
                d.line(0x8d2e3a,0,-rim+1.06,-8.86,0,-rim+.31,z+.59,1.55);
                d.box(i%2==0?LIME:0xc7db53,0,-rim-.58,z,2.98,1.65,1.08);
                d.end();
            }
            if (!dead && t<ColonyPlant.WINDUP) {
                d.begin(new Vec3(0,0,-6.34-load*4.64),0,0,0);
                SeedPodRenderer.pea(d);
                d.end();
            }
            d.end();
        }
        private void reserve(CreatureMesh d,int s,Vec3 fork,float load) {
            int id=s==1?1:2;
            var q=center(plant,id);
            Vec3 end=new Vec3(q.x*16+.39*wind,24-q.y*16+.27*wind,-q.z*16);
            end=end.lerp(new Vec3(s*8,20.76,-7.6),fall);
            Vec3 elbow=fork.lerp(end,.59).add(0,-1.04,1.21);
            d.link(LEAF,fork,elbow,2.08,2.29);
            if (plant.lost(id)) {
                cut(d,elbow,2.87);
                return;
            }
            d.link(VEIN,elbow,end,1.71,1.47);
            d.begin(end,-.26F-.76F*fall,.24F*s,s*(.55F+.058F*wind+.055F*load*Mth.sin(t*2)));
            float size=1+.097F*load;
            d.pose.scale(size,size,size);
            d.box(LEAF,0,0,0,4.43,6.48,3.82);
            d.box(LOAM,0,0,-1.83,3.25,5.42,.81);
            for(int j:new int[]{-1,1}) {
                d.box(0x8dc13a,0,j*1.26,-2.38,2.55,2.23,1.96);
                d.box(LIME,.34,j*1.26-.41,-3.39,1.33,.78,.37);
                d.line(JADE,j*1.89,2.78,-1.95,j*2.08,-2.61,-1.87,1.1);
                d.line(VEIN,j*2.08,-2.61,-1.87,0,-4.12,-1.29,.93);
            }
            d.line(LEAF,0,-3.01,0,0,-5.06,.83,1.84);
            d.line(VEIN,0,-4.54,.45,0,-6.17,2.1,.83);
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
