package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import static dev.afterfall.InfectedAnatomy.Part.*;

final class CarrionHoundRenderer extends MobRenderer<CarrionHound,CarrionHoundRenderer.Model> {
    private static final ResourceLocation MAT=ResourceLocation.withDefaultNamespace("textures/block/calcite.png");
    CarrionHoundRenderer(EntityRendererProvider.Context ctx) { super(ctx,new Model(),.69F); }
    @Override public ResourceLocation getTextureLocation(CarrionHound h) { return MAT; }

    @Override protected void setupRotations(CarrionHound h,PoseStack pose,float age,float yaw,float partial,float scale) {
        // A dog pulling by the scruff walks backwards. Resolve its view from the moving body anchor.
        var body=AfterfallRagdoll.gripped(h);
        if (body instanceof Remains) yaw=AfterfallRagdoll.facing(h,body,partial);
        super.setupRotations(h,pose,age,yaw,partial,scale);
    }
    void corpse(HoundRig rig,CarrionHound dog,PoseStack pose,MultiBufferSource buffers,int light,float partial) {
        model.setupAnim(dog,0,0,0,0,0);
        model.rig=rig;
        model.t=partial;
        model.breath=model.snarl=model.lower=model.chew=model.sway=0;
        try {
            model.renderToBuffer(pose,buffers.getBuffer(model.renderType(MAT)),light,OverlayTexture.NO_OVERLAY,-1);
        } finally { model.rig=null; }
    }

    static final class Model extends EntityModel<CarrionHound> {
        private static final int INK=0x19151b, CHAR=0x30262a, BONE=0xd1b585, IVORY=0xffeac1,
                SCAR=0x83443e, BLOOD=0x851c2a, RED=0xc3423a, MARROW=0x4b1523,
                STRAP=0xb26a1c, BRASS=0xf4b540, METAL=0x8b8982;
        private final ModelPart cube;
        private HoundRig rig;
        private float t,phase,travel,chew,breath,snarl,lower,sway,look;
        private int coat,shade,light,wounds;
        private boolean gore,haul,dead;
        Model() {
            var mesh=new MeshDefinition();
            mesh.getRoot().addOrReplaceChild("unit",CubeListBuilder.create().texOffs(0,0)
                    .addBox(-.5F,-.5F,-.5F,1,1,1),PartPose.ZERO);
            cube=LayerDefinition.create(mesh,4,4).bakeRoot().getChild("unit");
        }

        @Override public void setupAnim(CarrionHound h,float swing,float amount,float age,float yaw,float pitch) {
            rig=null;
            wounds=h.wounds();
            switch(h.coat()) {
                case 1 -> { coat=0x827e73; shade=0x49484d; light=0xc7bda4; }
                case 2 -> { coat=0x443b3c; shade=0x25222b; light=0x947364; }
                default -> { coat=0xa85732; shade=0x592e26; light=0xd29154; }
            }
            byte state=h.state();
            haul=state==CarrionHound.HAUL;
            boolean eating=state==CarrionHound.FEED;
            phase=swing*(haul?-.87F:.89F);
            travel=Mth.clamp(amount*2.65F,0,1);
            breath=Mth.sin(age*(h.hunger()>=65?.27F:.14F));
            sway=Mth.sin(age*.093F);
            lower=eating?(AfterfallRagdoll.gripped(h) instanceof Remains?.63F:1):haul?.55F:state==CarrionHound.TRACK?.44F:state==CarrionHound.FLEE?.32F:0;
            snarl=state==CarrionHound.SNARL || state==CarrionHound.BITE?1:state==CarrionHound.CHASE?.64F:0;
            chew=eating?.5F+.5F*Mth.sin(age*.86F):0;
            look=haul || eating?0:Mth.clamp(yaw*Mth.DEG_TO_RAD,-.49F,.49F);
        }

        @Override public void renderToBuffer(PoseStack pose,VertexConsumer out,int packed,int overlay,int tint) {
            var d=new CreatureMesh(cube,pose,out,packed,overlay,tint);
            dead=rig!=null;
            gore=AfterfallConfig.GORE_DETAILS.get();
            boolean lame=LEFT_ARM.destroyed(wounds) || RIGHT_ARM.destroyed(wounds)
                    || LEFT_LEG.destroyed(wounds) || RIGHT_LEG.destroyed(wounds);
            float drop=SPINE.destroyed(wounds)?5:lame?2:0;
            float y=dead?rig.height(t):9.58F+.28F*breath+drop+.74F*lower+travel*Mth.cos(phase*2)*.57F;
            float roll=dead?rig.roll(t):.034F*travel*Mth.sin(phase);
            float tilt=dead?rig.pitch(t):.048F*lower+.03F*snarl;
            for (int s=-1;s<=1;s+=2) for (int row=-1;row<=1;row+=2) leg(d,s,row,y,tilt,roll);
            pose.pushPose();
            pose.translate(0,y/16,0);
            pose.mulPose(Axis.ZP.rotation(roll));
            pose.mulPose(Axis.XP.rotation(tilt));
            trunk(d);
            tail(d);
            Vec3 head=new Vec3(0,dead?-.2:-4.91+10.72*lower+.91*snarl+.52*chew,-12.3-.68*snarl);
            Vec3 base=new Vec3(0,-1.16,-6.65);
            d.link(shade,base,head,8.14,7.41);
            collar(d,base.lerp(head,.55));
            d.begin(head,.046F+.018F*breath+.24F*lower-.12F*snarl,look,.025F*sway);
            skull(d);
            d.end();
            pose.popPose();
        }

        private void collar(CreatureMesh d,Vec3 p) {
            d.begin(p,dead?0:.52F-.94F*lower,0,0);
            d.box(CHAR,0,0,0,9.42,8.65,3.04);
            d.box(STRAP,0,0,0,9.63,8.82,2.61);
            for (int s=-1;s<=1;s+=2) {
                d.box(BRASS,s*4.93,-.24,0,.54,7.47,1.67);
                d.box(CHAR,s*5.02,.88,.03,.59,1.78,2);
                d.box(METAL,s*5.33,.85,.04,.21,1.04,1.3);
            }
            d.box(METAL,0,4.55,0,1.61,.98,1.18);
            double end=dead?5.44:7.91-lower*1.27;
            d.line(CHAR,-.63,4.85,0,-.45,end,.39,.47);
            d.line(METAL,.63,4.85,0,.45,end,.39,.47);
            d.box(BRASS,0,end,-.18,1.63,1.51,.52);
            d.end();
        }
        private void skull(CreatureMesh d) {
            d.box(shade,0,-.62,.41,8.51,7.48,7.42);
            d.box(coat,0,-1.62,.01,8.91,6.39,7.13);
            d.box(light,0,-4.49,-.71,5.87,1.26,4.72);
            d.box(CHAR,0,-3.94,-2.21,1.97,1.82,3.42);
            // Paired swept ears, one with a torn outer rim. Brow plates over recessed amber eyes.
            for(int s=-1;s<=1;s+=2) {
                double ear=s<0?4.79:6.25;
                d.begin(new Vec3(s*3.15,-3.58,1.36),-.21F-.55F*snarl,0,s*(.29F+.23F*snarl));
                d.box(shade,0,-1.39,0,3.61,4.44,2.12);
                d.box(CHAR,s*.2,-ear+1.21,.1,2.66,3.38,1.83);
                d.box(SCAR,0,-1.72,-1.12,1.96,3.23,.54);
                d.box(0xbb7560,0,-3.57,-.94,.96,1.39,.4);
                if (s>0) d.box(INK,.35,-ear-.46,.07,1.24,1.11,1.39);
                else d.box(gore?BLOOD:CHAR,-.63,-ear,-.71,1.55,.78,.76);
                d.end();
                d.line(shade,s*3.08,-2.3,1.33,s*5.39,2.2,2.77,2.15);
                d.line(coat,s*3.85,-1.03,-1.1,s*4.51,2.16,.8,1.68);
                // A single recessed eye on each chamfer stays visible in profile.
                d.begin(new Vec3(s*3.54,-1.24,-3.16),0,-s*.84F,0);
                d.box(INK,0,0,-.36,3.04,1.95,1.63);
                if (!dead && !BRAIN.destroyed(wounds)) {
                    d.boxLit(0xf26f19,0,.02,-1.22,1.47,.87,.28,LightTexture.FULL_BRIGHT);
                    d.boxLit(0xffdb73,-s*.16,-.03,-1.39,.62,.76,.12,LightTexture.FULL_BRIGHT);
                }
                d.end();
                d.line(s<0?light:BONE,s*.78,-1.68,-4.32,s*4.01,-2.76,-3.47,1.05);
                d.line(s<0?coat:light,s*3.86,-2.73,-3.41,s*4.52,-1.9,-.45,.96);
                d.line(BONE,s*3.63,.18,-3.26,s*3.07,1.16,-5.32,1.11);
                d.box(gore?SCAR:shade,s*3.72,1.29,-2.79,1.09,2.08,1.76);
            }
            if (gore && BRAIN.hurt(wounds)) {
                d.box(MARROW,-1.91,-4.23,-1.35,4.35,2.19,4.18);
                for(int j=0;j<3;j++) d.box(j%2==0?0xc86c68:BLOOD,-3.34+j*1.21,-5.17,-1.55,1.05,1.37,3.19);
            }
            // Extended snout over the open jaw. The nose, teeth and tongue move independently.
            d.box(coat,0,-.05,-5.7,5.5,2.91,5.66);
            d.box(light,0,-1.28,-5.93,3.12,.87,4.54);
            d.box(shade,0,-.1,-8.16,5.34,2.32,1.74);
            d.box(INK,0,-.63,-9.13,4.19,1.94,1.52);
            for(int s=-1;s<=1;s+=2) d.box(0x0b0a0d,s*1.16,-.81,-9.96,.87,.54,.21);
            d.box(gore?MARROW:INK,0,1.56,-5.34,5.22,.91,6.95);
            d.box(INK,0,2.11,-3.2,4.82,2.61,3.7);
            for(int s=-1;s<=1;s+=2) {
                for(int j=0;j<5;j++) {
                    double z=-3.62-j*1.14;
                    double len=j==3?2.06:j%2==0?1.05:1.36;
                    d.line(IVORY,s*2.55,1.69,z,s*2.53,1.69+len,z+.3,j==3?.84:.56);
                }
                d.box(BONE,s*1.38,2.11,-8.46,.76,.91,.81);
            }
            if (JAW.destroyed(wounds)) {
                if(gore) d.line(RED,0,2.06,-3.67,0,5.35,-5.17,1.45);
                return;
            }
            d.begin(new Vec3(0,2.05,-2.52),dead?.28F:.19F+.047F*breath+.25F*snarl+.21F*chew-(haul?.14F:0),0,0);
            d.box(shade,0,1.48,-2.66,5.08,1.96,6.36);
            d.box(gore?BLOOD:CHAR,0,.48,-3,4.43,.77,5.97);
            d.box(gore?0xaf4c50:shade,0,.01,-3.3,2.69,.61,4.78);
            for(int s=-1;s<=1;s+=2) {
                d.line(BONE,s*2.42,1.46,.61,s*2.43,1.68,-5.13,.78);
                for(int j=0;j<4;j++) d.box(IVORY,s*2.14,.24,-1.48-j*1.29,.59,j==3?1.98:1.16,.68);
            }
            d.end();
        }

        private void trunk(CreatureMesh d) {
            d.box(shade,0,-.21,.43,7.72,7.95,20.32);
            d.box(coat,0,-.56,-4.27,9.9,10.53,10.16);
            d.box(shade,0,-4.26,-5.31,9.74,5.32,7.82);
            d.box(coat,0,-.6,7.35,8.85,8.79,6.72);
            d.box(light,0,2.01,-8.21,6.16,4.35,2.93);
            d.box(CHAR,0,-4.68,1.21,5.97,1.9,14.04);
            // Coarse mane and splintered ridge highest at the shoulders.
            for(int i=0;i<9;i++) {
                double z=-8.45+i*2.04;
                double y=i<3?-6.4-i*.46:-7.85+(i-3)*.59;
                boolean broken=gore && SPINE.hurt(wounds) && i>=3 && i<=5;
                d.box(broken?MARROW:CHAR,0,y+.98,z,4.54,2.81,2.34);
                d.line(broken?RED:i%2==0?BONE:light,0,y+.23,z,0,y-(broken?.24:1.47),z+1.64,1.26);
                for(int s=-1;s<=1;s+=2) {
                    d.line(i%3==1?shade:CHAR,s*1.32,y+.31,z,s*3.01,y+1.88,z+2.16,1.49);
                    if (i<5 && !dead) d.line(i%2==0?shade:coat,s*2.37,y+.66,z,s*2.99,y-1.13,z+2.91,1.11);
                }
            }
            for(int s=-1;s<=1;s+=2) {
                var lung=s<0?RIGHT_LUNG:LEFT_LUNG;
                boolean torn=gore && lung.hurt(wounds);
                // Ribs emerge through a patch of missing hide between the shoulder and haunch.
                d.box(gore?MARROW:shade,s*4.29,.28,.63,1.57,6.92,9.04);
                if (torn) {
                    d.box(0x451420,s*5.26,-.52,-.67,.95,6.35,6.92);
                    for(int i=0;i<2;i++) d.box(i==0?0xb74553:0xc17a7a,s*5.74,.07,-2.26+i*2.18,
                            1.69,lung.destroyed(wounds)?3.57:5.21+.23*breath,2.21);
                }
                for(int i=0;i<5;i++) {
                    double z=-3.22+i*1.68,top=-3.74+i*.17;
                    boolean cut=torn && i>0 && i<4;
                    d.line(gore?BONE:light,s*4.62,top,z,s*(cut?6.67:5.56),cut?top+.87:-.41,z+.61,.81);
                    if (!cut) d.line(gore?BONE:light,s*5.56,-.41,z+.61,s*4.85,3.18-i*.32,z+1.29,.66);
                }
                if (gore && HEART.hurt(wounds)) {
                    d.box(MARROW,s*4.31,2.23,-1.39,2.91,4.13,4.85);
                    d.box(RED,s*5.61,2.59,-1.71,2.24,3.46,2.58);
                    d.line(BLOOD,s*5.81,2.17,-2.11,s*6.42,.12,-.73,.95);
                }
                if (gore && GUT.hurt(wounds)) {
                    d.box(MARROW,s*3.64,2.21,4.05,2.9,4.33,5.24);
                    for (int i=0;i<3;i++) {
                        double z=2.73+i*1.3;
                        double low=dead?4.91:7.4+i*.73+.23*breath;
                        d.line(i==1?RED:BLOOD,s*4.65,2.03,z,s*5.75,low,z-.47,1.06);
                        d.line(0xd77265,s*5.75,low,z-.47,s*5.19,low-.05,z+.83,1.01);
                        d.line(BLOOD,s*5.19,low,z+.83,s*4.91,2.53,z+.92,.93);
                    }
                }
                // Irregular saddle markings and short tufts break up the flank.
                d.line(shade,s*4.1,-4.5,4.95,s*4.57,-2.12,7.34,1.1);
                d.line(shade,s*4.09,-4.35,7.5,s*4.51,-2.6,9.34,1.04);
                d.line(light,s*4.03,-3.07,5.57,s*4.45,-.5,8.72,1.48);
                d.line(shade,s*4.82,-5.15,-6.46,s*5.26,-2.58,-4.38,1.15);
                d.line(shade,s*4.74,-5.31,-4.03,s*5.19,-3.39,-2.19,1.01);
                d.line(light,s*4.96,-2.21,-8.04,s*5.25,-.94,-6.33,.89);
                d.line(CHAR,s*4.26,-2.87,6.95,s*4.64,-.97,8.79,.84);
            }
        }

        private void tail(CreatureMesh d) {
            Vec3 end=new Vec3(0,-2.26,9.57);
            for(int i=0;i<6;i++) {
                double w=2.76-.26*i;
                Vec3 next=end.add(dead?0:.61*sway+.21*i,dead?.56:(1.22+.57*Mth.sin(i*.77F))*(1-.67*snarl),1.79);
                d.link(i==0?coat:i<4?shade:CHAR,end,next,w,w);
                if (i==2) d.box(light,next,w+.33,w+.18,w+.17);
                end=next;
            }
        }
        private void leg(CreatureMesh d,int s,int row,float y,float tilt,float roll) {
            boolean front=row<0;
            var part=HoundRig.part(s,row);
            Vec3 root=dead?rig.joint(s,row,t):new Vec3(s*3.56,1,row*7).xRot(-tilt).zRot(-roll).add(0,y,0);
            if (part.destroyed(wounds)) {
                var end=root.add(s*1.27,dead?0:2.88,row*1.38);
                d.link(coat,root,end,4.03,4.55);
                if (gore) {
                    d.box(BLOOD,end,3.96,2.61,3.94);
                    d.link(BONE,end,end.add(s*.84,dead?-.15:2.23,row*.72),1.25,1.25);
                    d.link(RED,end.add(-s*1.01,0,-.43),end.add(-s*.6,dead?-.3:3.58,-.5),.9,.9);
                }
                return;
            }
            Vec3 knee,hock,paw;
            if (dead) {
                var chain=rig.leg(s,row);
                knee=chain.knee.sample(t); hock=chain.hock.sample(t); paw=chain.paw.sample(t);
            } else {
                // Diagonal pairs trot together. The heel stays high on the hind leg.
                double step=s*row*travel*Mth.sin(phase),lift=Math.max(0,s*row*Mth.cos(phase))*travel;
                double reach=step*5.35;
                double x=s*(4.37+snarl*.97);
                paw=new Vec3(x,22.62-3.71*lift,row*7.88+reach);
                knee=new Vec3(x,root.y+(front?5.53:4.13)-2.17*lift,row*(front?5.16:3.01)+reach*.54);
                hock=new Vec3(x,front?19.74-3.06*lift:18.41-3.2*lift,(front?-7.04:10.78)+reach*.88);
            }
            d.link(shade,root,knee,front?4.47:4.96,front?5.46:5.95);
            var bulk=root.lerp(knee,.23);
            d.box(coat,bulk,front?5.42:5.06,front?8.47:6.49,front?6.01:5.43);
            d.link(light,bulk.add(s*2.62,-2,-1.24),knee.add(s*2.19,-1,.78),.97,1.31);
            d.link(shade,bulk.add(s*2.46,-2.17,1.14),bulk.add(s*2.62,.38,2.61),1.01,.91);
            d.link(shade,bulk.add(s*2.51,-1.01,-.32),bulk.add(s*2.69,.83,.97),.66,.77);
            d.box(gore && part.hurt(wounds)?BLOOD:shade,knee,3.52,3.54,3.87);
            d.link(front?coat:shade,knee,hock,2.81,3.14);
            d.link(front?light:coat,knee.add(s*1.3,0,-.31),hock.add(s*1.13,0,-.33),.68,.82);
            d.box(CHAR,hock,2.89,2.28,3.1);
            d.link(CHAR,hock,paw,2.29,2.71);
            d.box(CHAR,paw,3.71,2.18,3.68);
            for(int i=-1;i<=1;i++) {
                double z=-1.83+Math.abs(i)*.27;
                d.box(shade,paw.add(i*1.32,.16,z),1.22,1.62,1.99);
                d.link(IVORY,paw.add(i*1.32,.21,z-.62),paw.add(i*1.39,.73,z-1.59),.48,.52);
            }
        }
    }
}
