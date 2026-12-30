package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.util.Optional;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleGroup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import static dev.afterfall.InfectedAnatomy.Part.*;

/** Short-lived client effects. Joining a world with old injuries must not replay the injury. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class InfectedDebris extends Particle {
    private static final ParticleGroup LIMIT = new ParticleGroup(32);
    private static final RenderType MAT = RenderType.entityCutoutNoCull(
            ResourceLocation.withDefaultNamespace("textures/block/white_concrete.png"));
    private static final ModelPart CUBE = cube();
    private final boolean arm,large;
    private boolean paw,solar;
    private int botanical=-1,mawPart=-1;
    private int knellPiece=-1, bloomPiece=-1, morsel;
    private InfectedAnatomy.Part fragment;
    private final float heading;
    private final int sleeve, skin;

    private static ModelPart cube() {
        MeshDefinition mesh = new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("piece", CubeListBuilder.create().texOffs(0,0)
                .addBox(-.5F,-.5F,-.5F,1,1,1), PartPose.ZERO);
        return LayerDefinition.create(mesh,4,4).bakeRoot().getChild("piece");
    }

    @SubscribeEvent public static void observe(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof net.minecraft.world.entity.LivingEntity mob)
                || !(mob.level() instanceof ClientLevel level)) return;
        int before,state;
        Strain strain;
        if (mob instanceof Infected z) {
            before=z.lastClientInjuries; state=z.injuries(); z.lastClientInjuries=state;
            strain=z.strain();
        } else if (mob instanceof CarrionHound h) {
            before=h.lastClientWounds; state=h.wounds(); h.lastClientWounds=state;
            strain=null;
        } else if (mob instanceof Pallbearer p) {
            before=p.lastClientWounds; state=p.wounds(); p.lastClientWounds=state;
            strain=null;
        } else return;
        if (before < 0 || before == state || state == 0 || mob.isInvisible()
                || !AfterfallConfig.GORE_DETAILS.get() || Minecraft.getInstance().gameRenderer.getMainCamera()
                        .getPosition().distanceToSqr(mob.position()) > 40*40) return;
        for (var part : InfectedAnatomy.Part.values()) {
            if (part.stage(state) <= part.stage(before)) continue;
            boolean arm = part == LEFT_ARM || part == RIGHT_ARM;
            int sign = part == LEFT_ARM || part == LEFT_LEG || part == LEFT_LUNG ? 1 : -1;
            Vec3 left = Vec3.directionFromRotation(0, mob.yBodyRot - 90);
            double y = switch (part) {
                case BRAIN, JAW -> .84;
                case LEFT_LEG, RIGHT_LEG -> .27;
                case GUT -> .47;
                default -> .64;
            };
            Vec3 point = mob.position().add(0, mob.getBbHeight()*y, 0)
                    .add(left.scale(part.limb() ? sign*(strain==null?.5:.24) : 0));
            if (strain==null && (part==BRAIN || part==JAW))
                point=point.add(Vec3.directionFromRotation(0,mob.yBodyRot).scale(.65));
            if (mob instanceof CarrionHound && part.limb())
                point=mob.position().add(0,.52,0).add(left.scale(sign*.35))
                        .add(Vec3.directionFromRotation(0,mob.yBodyRot).scale(arm?.44:-.45));
            if (part.limb() && part.destroyed(state)) {
                var piece=new InfectedDebris(level,point,left.scale(sign),arm,strain);
                piece.paw=mob instanceof CarrionHound;
                Minecraft.getInstance().particleEngine.add(piece);
            }
            if (part.destroyed(state) && !part.limb()) {
                for (int i=0;i<3;i++) {
                    var dir=left.scale((i-1)*.82).add(Vec3.directionFromRotation(0,mob.yBodyRot).scale(.48+i*.2));
                    var piece=new InfectedDebris(level,point,dir,false,strain);
                    piece.fragment=i==0 && part!=GUT && part!=HEART?SPINE:part;
                    piece.yd=.08+i*.064;
                    piece.setSize(.12F,.12F);
                    Minecraft.getInstance().particleEngine.add(piece);
                }
            }
            Minecraft.getInstance().particleEngine.add(new Stain(level,point,part.destroyed(state)));
            var outward=part.limb()?left.scale(sign):Vec3.directionFromRotation(0,mob.yBodyRot).scale(part==SPINE?-1:1);
            for (int i=0;i<(part.destroyed(state)?16:5);i++) {
                var velocity=outward.scale(.05+level.random.nextDouble()*.27)
                        .add(level.random.nextGaussian()*.14,level.random.nextDouble()*.4-.07,level.random.nextGaussian()*.14);
                Minecraft.getInstance().particleEngine.add(new Spray(level,point,velocity));
            }
            var red = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.RED_CONCRETE.defaultBlockState());
            for (int i=0; i<(part.destroyed(state) ? 7 : 3); i++)
                level.addParticle(red, point.x, point.y, point.z, level.random.nextGaussian()*.16,
                        level.random.nextFloat()*.25, level.random.nextGaussian()*.16);
        }
    }

    @SubscribeEvent public static void observeGutmaw(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Gutmaw g) || !(g.level() instanceof ClientLevel level)) return;
        int old=g.lastClientWounds,now=g.wounds();
        g.lastClientWounds=now;
        var mc=Minecraft.getInstance();
        if (old<0 || g.isInvisible() || !AfterfallConfig.GORE_DETAILS.get()
                || mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(g.position())>40*40) return;
        if (g.deathTime==21) pool(level,g.position().add(Vec3.directionFromRotation(0,g.yBodyRot).scale(.64)));
        int added=now&~old;
        if (g.deathTime==9 && !g.lost(GutmawAnatomy.GUT)) added|=1<<GutmawAnatomy.GUT;
        if (added==0) return;
        for(int id=0;id<GutmawAnatomy.COUNT;id++) {
            if ((added&(1<<id))==0) continue;
            var pos=GutmawAnatomy.world(g,GutmawAnatomy.center(id,g.openness(0)));
            var out=pos.subtract(g.position()).multiply(1,0,1).normalize();
            boolean acid=id==GutmawAnatomy.SAC_L || id==GutmawAnatomy.SAC_R;
            boolean organ=id==GutmawAnatomy.GUT || id==GutmawAnatomy.HEART;
            for (int k=0;k<(organ?5:acid?3:1);k++) {
                var v=out.scale(.88).add(level.random.nextGaussian()*.45,0,level.random.nextGaussian()*.45);
                var bit=new InfectedDebris(level,pos,v,false,null);
                bit.mawPart=id;bit.morsel=k;
                bit.lifetime=225;bit.yd=.12+level.random.nextDouble()*.11;
                bit.setSize(.24F,.15F);
                mc.particleEngine.add(bit);
            }
            for(int i=0;i<(organ?26:acid?23:15);i++) {
                var v=out.scale(.145).add(level.random.nextGaussian()*.128,level.random.nextDouble()*.39-.07,level.random.nextGaussian()*.128);
                var spray=new Spray(level,pos,v);
                spray.plant=true; spray.ichor=acid && i%4!=0;
                spray.green=id==GutmawAnatomy.GUT && i%3==0;
                mc.particleEngine.add(spray);
            }
        }
    }
    private void gutmawFragment(CreatureMesh d) {
        if (mawPart<=GutmawAnatomy.LOWER) {
            // Land gum-down. The shell's local origin is at the back of the head.
            d.pose.mulPose(Axis.XP.rotationDegrees(-90));
            d.pose.translate(0,onGround?.035:0,.32);
            if (mawPart==GutmawAnatomy.UPPER) d.pose.mulPose(Axis.ZP.rotationDegrees(180));
            d.pose.scale(.81F,.81F,.81F);
            GutmawRenderer.shell(d,mawPart,true);
        } else if (mawPart==GutmawAnatomy.TONGUE) {
            d.line(0xbe2636,-1.67,-6.49,0,.74,-1.52,0,2.33);
            d.line(0xf36154,.74,-1.52,0,-1.26,4,0,1.97);
            d.box(0x901529,-1.26,4,0,3.39,3.14,2.83);
            d.line(0xffe6ae,-.96,3.74,.31,.94,2.16,.52,.78);
        } else if (mawPart>=GutmawAnatomy.ROOT) {
            d.line(0x21553e,-1.51,-5.26,0,.87,1.4,0,3.4);
            d.line(0x409b60,.87,1.4,0,-1.6,5.41,0,1.84);
            d.box(0x9c2031,-1.51,-5.26,0,3.17,1.46,3.01);
        } else {
            boolean acid=mawPart==GutmawAnatomy.SAC_L || mawPart==GutmawAnatomy.SAC_R;
            d.box(acid?0xa75319:0x73102c,0,0,0,3.33,3.61,2.69);
            d.line(acid?0xffc42d:0xe3393a,-1.28,-1.95,.93,.97,.87,1.04,1.57);
            d.line(acid?0xffed8f:0xee7b70,.97,.87,1.04,-.27,3.49,1.14,.94);
        }
    }
    @SubscribeEvent public static void observePlant(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof ColonyPlant p) || !(p.level() instanceof ClientLevel level)) return;
        int old=p.lastClientWounds,now=p.wounds();
        p.lastClientWounds=now;
        var mc=Minecraft.getInstance();
        if (old<0 || p.isInvisible() || !AfterfallConfig.GORE_DETAILS.get()
                || mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(p.position())>40*40) return;
        int added=now&~old;
        if (p.deathTime==5 && !p.lost(PlantAnatomy.BULB)) added|=1<<PlantAnatomy.BULB;
        if (added==0) return;
        if (!p.sun() && (added&(1<<PlantAnatomy.STEM))!=0) added|=7&~old;
        for(int id=0;id<PlantAnatomy.COUNT;id++) {
            if ((added&(1<<id))==0) continue;
            Vec3 pos=PlantAnatomy.world(p,PlantAnatomy.center(p,id));
            Vec3 out=pos.subtract(p.position()).multiply(1,0,1).normalize();
            boolean pod=!p.sun() && id<3, disk=id==PlantAnatomy.DISK;
            for (int k=0;k<(pod?(id==PlantAnatomy.LAUNCHER?6:3):disk?5:id==PlantAnatomy.BULB?3:1);k++) {
                Vec3 dir=out.scale(.69).add(level.random.nextGaussian()*.53,0,level.random.nextGaussian()*.53);
                var bit=new InfectedDebris(level,pos,dir,false,null);
                bit.botanical=id; bit.solar=p.sun(); bit.morsel=k;
                bit.lifetime=190; bit.yd=.09+level.random.nextDouble()*.15;
                bit.setSize(.18F,.12F);
                mc.particleEngine.add(bit);
            }
            for(int k=0;k<(disk?32:pod?22:13);k++) {
                var v=out.scale(.13).add(level.random.nextGaussian()*.123,level.random.nextDouble()*.35-.05,level.random.nextGaussian()*.123);
                var drop=new Spray(level,pos,v);
                drop.plant=true;
                drop.ichor=p.sun() && k%3!=0;
                drop.green=!p.sun() && k%3!=0;
                mc.particleEngine.add(drop);
            }
        }
    }
    private void debrisPlant(CreatureMesh d) {
        if (botanical<12 && solar) {
            d.box(0xf48528,0,1,0,3.2,5.3,.83);
            d.box(0xffce37,0,-1.9,.09,3.69,4.8,1.04);
            d.box(0xffeda7,0,-4.41,.11,1.81,1.63,.81);
            d.line(0x9e2630,0,3.51,.52,.58,5.11,.09,.81);
        } else if (botanical==PlantAnatomy.LAUNCHER) {
            if (morsel==0) {
                SeedPodRenderer.pea(d);
            } else {
                d.line(0x2e713b,0,-4.4,0,0,1.23,0,2.92);
                d.line(0x90ba34,0,1.23,0,0,4.51,1.62,2.37);
                d.line(0xd1e45c,0,1.23,-1.33,0,4.51,.33,.86);
                d.line(0x8c1632,-.37,-4.54,1.31,0,1.54,1.49,1.23);
                d.line(0xee7453,-.37,-4.54,1.31,-1.75,-6.83,2.41,.78);
            }
        } else if (botanical<3) {
            if (morsel==0) {
                d.box(0x337d3f,0,0,0,2.81,7.47,1.61);
                d.box(0x961f32,0,0,-.94,1.73,6.33,.71);
            } else {
                d.box(0x83af24,0,0,0,2.88,2.88,2.88);
                d.box(0xe4f764,-.27,-.54,-1.21,1.62,1.17,.91);
            }
        } else if (botanical==PlantAnatomy.DISK) {
            d.box(0xad3926,0,0,0,2.31,2.77,2.2);
            d.box(0xffce35,.17,.6,.74,1.85,2.09,1.77);
            d.line(0xf18440,0,0,0,1,3.3,.44,.67);
        } else if (botanical==PlantAnatomy.BULB) {
            d.box(0x8a132b,0,0,0,2.8,3.69,1.83);
            d.line(0xe43642,.92,-1.53,1.03,-.14,2.46,1.04,.89);
        } else {
            d.line(0x293b24,-1,-4,0,1,1,0,2.68);
            d.line(0x43763c,1,1,0,-1,3.77,.37,1.63);
            d.line(0xa51b32,-1,-4,0,-1.37,-5.17,.41,2.27);
        }
    }
    @SubscribeEvent public static void observeBloom(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Bloom b) || !(b.level() instanceof ClientLevel level)) return;
        int old=b.lastClientWounds,now=b.wounds();
        b.lastClientWounds=now;
        var mc=Minecraft.getInstance();
        if (old<0 || b.isInvisible() || !AfterfallConfig.GORE_DETAILS.get()
                || mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(b.position())>40*40) return;
        var front=Vec3.directionFromRotation(0,b.yBodyRot);
        if (b.deathTime==18) pool(level,b.position().add(front.scale(.63)));
        int added=now&~old;
        if (added==0 && b.deathTime!=6) return;
        if (b.deathTime==6) added|=1<<BloomAnatomy.STALK;
        for (int part=0;part<BloomAnatomy.COUNT;part++) {
            if (!BloomAnatomy.lost(added,part)) continue;
            var point=BloomAnatomy.toWorld(b,BloomAnatomy.localCenter(part,b.opening(0),b.getHealth()/b.getMaxHealth()));
            Vec3 out=point.subtract(b.position()).multiply(1,0,1).normalize();
            boolean pod=part>=BloomAnatomy.SAC && part<BloomAnatomy.VINE;
            boolean vine=part>=BloomAnatomy.VINE && part<BloomAnatomy.ROOT;
            boolean organ=part==BloomAnatomy.HEART || part==BloomAnatomy.STALK;
            for(int i=0;i<(organ?4:pod?2:1);i++) {
                var piece=new InfectedDebris(level,point,out.scale(.83).add(level.random.nextGaussian()*.38,0,level.random.nextGaussian()*.38),false,null);
                piece.bloomPiece=part;
                piece.morsel=vine && !BloomAnatomy.lost(old,part-3)?1:0;
                piece.lifetime=252; piece.yd=.095+level.random.nextDouble()*.119;
                piece.setSize(.19F,.12F);
                mc.particleEngine.add(piece);
            }
            for(int i=0;i<(organ||pod?25:11);i++) {
                Vec3 v=out.scale(.15).add(level.random.nextGaussian()*.102,level.random.nextDouble()*.38-.06,
                        level.random.nextGaussian()*.102);
                var drop=new Spray(level,point,v);
                drop.ichor=pod?i%4!=0:vine && i%2==0;
                drop.plant=true;
                mc.particleEngine.add(drop);
            }
        }
    }
    private void bloomPiece(CreatureMesh d) {
        if (bloomPiece<BloomAnatomy.SAC) {
            d.box(0x821734,0,0,0,4.45,7.23,1.81);
            d.box(0xcc3232,0,-1.63,.31,5.39,4.14,1.54);
            d.box(0xed6642,0,-3.69,0,3.89,1.49,1.7);
            d.box(0xffcf8a,0,-4.71,0,1.67,1.04,1.21);
            d.line(0x521025,0,3.62,1.01,0,-2.33,1.16,.75);
            d.line(0xb81e33,1.08,3,0,1.41,5.01,.5,.68);
        } else if (bloomPiece<BloomAnatomy.VINE) {
            d.box(0x751227,0,0,0,3.34,3.71,1.66);
            d.box(0xe1a42b,.11,0,.72,2.03,2.71,.93);
            d.box(0xeda24a,.86,-2.3,.18,1.52,1.31,1.31);
        } else if (bloomPiece<BloomAnatomy.HEART) {
            d.line(0x45412b,-1.17,-4.67,0,.7,.22,0,2.49);
            d.line(0x68713b,.7,.22,0,-1.02,4.56,0,2.16);
            d.box(0x95142b,-1.1,-4.94,0,2.31,1.35,2.21);
            d.line(0xda5251,-1.6,-5.14,0,-2.33,-6.53,.44,.77);
            if (morsel!=0) {
                d.box(0x80142a,-1.02,5.84,0,4.1,4.81,4.1);
                d.box(0xe79124,-1.02,8.23,0,3.41,1.12,3.41);
            }
        } else {
            d.box(0x84122b,0,0,0,2.36,2.67,1.79);
            d.line(0xdb4544,-.91,-1.58,.54,1.06,.61,1.31,1.12);
            d.line(0xea8973,.81,.41,.81,.19,2.2,.23,.64);
        }
    }

    @SubscribeEvent public static void observeKnellback(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Knellback beast) || !(beast.level() instanceof ClientLevel level)) return;
        long before=beast.lastClientWounds, mask=beast.wounds();
        beast.lastClientWounds=mask;
        if (before<0 || mask==before || mask==0 || beast.isInvisible() || !AfterfallConfig.GORE_DETAILS.get()) return;
        var mc=Minecraft.getInstance();
        if (mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(beast.position())>40*40) return;
        Vec3 left=Vec3.directionFromRotation(0,beast.yBodyRot-90), front=Vec3.directionFromRotation(0,beast.yBodyRot);
        for (int slot=0;slot<KnellbackAnatomy.COUNT;slot++) {
            if (KnellbackAnatomy.stage(mask,slot)<=KnellbackAnatomy.stage(before,slot)) continue;
            boolean severe=KnellbackAnatomy.lost(mask,slot), leg=slot<6, fork=slot==6 || slot==7;
            int side=(leg?slot>=3:slot==7)?1:-1;
            Vec3 out=leg||fork?left.scale(side):slot==KnellbackAnatomy.JAW?front:
                    slot==KnellbackAnatomy.GUT?front.scale(-1):left.scale(level.random.nextBoolean()?1:-1);
            Vec3 point=beast.position().add(0,fork?1.13:.68,0).add(out.scale(leg?.48:fork?.32:.45))
                    .add(front.scale(leg?(1-slot%3)*.41:fork?.18:slot==KnellbackAnatomy.JAW?.53:0));
            if (slot>=KnellbackAnatomy.RIGHT_LUNG) {
                boolean sac=slot==KnellbackAnatomy.LEFT_SAC || slot==KnellbackAnatomy.RIGHT_SAC;
                boolean lung=slot==KnellbackAnatomy.LEFT_LUNG || slot==KnellbackAnatomy.RIGHT_LUNG;
                if (sac || lung) {
                    out=left.scale(slot==KnellbackAnatomy.LEFT_LUNG || slot==KnellbackAnatomy.LEFT_SAC?1:-1);
                    point=beast.position().add(out.scale(.46)).add(front.scale(.29)).add(0,sac?1:.68,0);
                } else if (slot==KnellbackAnatomy.STOMACH) {
                    out=left.scale(-1);
                    point=beast.position().add(out.scale(.49)).add(front.scale(-.38)).add(0,.45,0);
                } else {
                    boolean reserve=slot==KnellbackAnatomy.RESERVE;
                    out=slot==KnellbackAnatomy.NERVE?front:reserve?left:front.scale(-1);
                    point=beast.position().add(front.scale(slot==KnellbackAnatomy.NERVE?.5:-.24))
                            .add(left.scale(reserve?.24:0)).add(0,1.09,0);
                }
            }
            if (severe) {
                var piece=new InfectedDebris(level,point,out,false,null);
                piece.knellPiece=slot;
                piece.yd=fork?.27:.18;
                mc.particleEngine.add(piece);
                if (slot==KnellbackAnatomy.STOMACH) {
                    // The same particle budget and gravity as the rest of the debris. No loot.
                    for (int j=0;j<7;j++) {
                        var v=out.yRot((j-3)*.38F).scale(.42+.82*level.random.nextFloat());
                        var spill=new InfectedDebris(level,point,v,false,null);
                        spill.knellPiece=slot;
                        spill.morsel=j+1;
                        spill.yd=.03+.14*level.random.nextFloat();
                        spill.setSize(.12F,.1F);
                        mc.particleEngine.add(spill);
                    }
                }
                for (int i=-1;i<=1;i++) {
                    var direction=out.yRot(i*.75F);
                    var chip=new InfectedDebris(level,point,direction,false,null);
                    chip.fragment=i==0?SPINE:slot==KnellbackAnatomy.GUT?GUT:HEART;
                    chip.yd=.18+i*.09;
                    chip.setSize(.12F,.12F);
                    mc.particleEngine.add(chip);
                }
            }
            mc.particleEngine.add(new Stain(level,point,severe));
            for (int i=0;i<(severe?18:6);i++) {
                var v=out.scale(.08+level.random.nextDouble()*.25).add(level.random.nextGaussian()*.13,
                        level.random.nextDouble()*.37-.08,level.random.nextGaussian()*.13);
                mc.particleEngine.add(new Spray(level,point,v));
            }
        }
    }

    private void knellPiece(PoseStack pose,VertexConsumer buffer,int light) {
        if (knellPiece<6) {
            segment(pose,buffer,light,0x574454,-3.5F,3.6F,3.73F);
            segment(pose,buffer,light,0x8f162e,-5.44F,2.85F,1.34F);
            segment(pose,buffer,light,0xd8c8ad,-6.46F,.85F,1.74F);
            pose.translate(0,-.2,0);
            pose.mulPose(Axis.ZP.rotationDegrees(26));
            segment(pose,buffer,light,0x211c2b,5,2.17F,10);
            segment(pose,buffer,light,0x8d766d,10.4F,2.44F,1.72F);
            pose.translate(.05,.68,0);
            pose.mulPose(Axis.ZP.rotationDegrees(-81));
            segment(pose,buffer,light,0xd8c8ad,1.62F,.84F,3.86F);
        } else if (knellPiece<8) {
            segment(pose,buffer,light,0x851634,-5.66F,2.61F,1.16F);
            segment(pose,buffer,light,0x574454,-2.5F,2.42F,5.96F);
            for (int i:new int[]{-1,1}) {
                pose.pushPose();
                pose.mulPose(Axis.ZP.rotationDegrees(i*29));
                segment(pose,buffer,light,0x8d766d,2.41F,1.72F,5.55F);
                segment(pose,buffer,light,0xd8c8ad,5.75F,.86F,3.26F);
                pose.popPose();
            }
        } else if (knellPiece==KnellbackAnatomy.JAW) {
            segment(pose,buffer,light,0x882035,0,5.5F,1.61F);
            pose.translate(-.14,0,.13);
            for (int i=0;i<6;i++) {
                segment(pose,buffer,light,0xd8c8ad,-1.32F,.5F,i%2==0?2.39F:1.73F);
                pose.translate(.056,0,0);
            }
        } else if (morsel!=0) {
            boolean bone=morsel%3==0;
            segment(pose,buffer,light,bone?0xd4b89b:morsel%2==0?0x604226:0x8f7031,0,bone?.64F:1.52F,bone?3.39F:1.76F);
            segment(pose,buffer,light,bone?0xb5997b:0x562026,1.12F,1.07F,.86F);
        } else if (knellPiece==KnellbackAnatomy.SPINE || knellPiece==KnellbackAnatomy.NERVE) {
            segment(pose,buffer,light,0xeeb78d,0,.85F,5.55F);
            segment(pose,buffer,light,knellPiece==KnellbackAnatomy.SPINE?0xd8c8ad:0xa74d70,-.78F,2.31F,1.85F);
            segment(pose,buffer,light,0x8f243a,2.08F,1.38F,1.2F);
        } else if (knellPiece==KnellbackAnatomy.LEFT_SAC || knellPiece==KnellbackAnatomy.RIGHT_SAC) {
            segment(pose,buffer,light,0x953831,0,1.96F,3.85F);
            for (int j=-1;j<=1;j++) segment(pose,buffer,light,0xe4904a,j*1.48F,2.68F,.91F);
        } else if (knellPiece==KnellbackAnatomy.LEFT_LUNG || knellPiece==KnellbackAnatomy.RIGHT_LUNG) {
            segment(pose,buffer,light,0xcb6171,0,2.36F,3.81F);
            pose.translate(.12,.03,0);
            segment(pose,buffer,light,0x92334c,0,1.82F,2.7F);
        } else {
            segment(pose,buffer,light,0x79132b,0,3.9F,3.41F);
            pose.translate(.077,.09,0);
            segment(pose,buffer,light,0xbd4253,0,2.2F,1.87F);
            pose.translate(-.16,-.03,0);
            segment(pose,buffer,light,0xa42740,.54F,1.63F,2.74F);
        }
    }

    private InfectedDebris(ClientLevel level, Vec3 pos, Vec3 out, boolean arm, Strain strain) {
        super(level, pos.x, pos.y, pos.z);
        this.arm = arm;
        large=strain==null;
        sleeve = strain==null?0:InfectedModel.coat(strain);
        skin = strain==null?0:InfectedModel.skin(strain);
        heading = random.nextFloat()*360;
        gravity = 1;
        friction = .91F;
        lifetime = 160;
        xd = out.x*.16;
        yd = .18;
        zd = out.z*.16;
        setSize(.31F,.27F);
    }

    @Override public Optional<ParticleGroup> getParticleGroup() { return Optional.of(LIMIT); }
    @Override public ParticleRenderType getRenderType() { return ParticleRenderType.CUSTOM; }

    @Override public void render(VertexConsumer unused, Camera camera, float partial) {
        if ((knellPiece>=0 || bloomPiece>=0 || botanical>=0 || mawPart>=0) && !AfterfallConfig.GORE_DETAILS.get()) return;
        var eye = camera.getPosition();
        var pose = new PoseStack();
        pose.translate(Mth.lerp(partial,xo,x)-eye.x, Mth.lerp(partial,yo,y)-eye.y+(fragment==null && morsel==0?.13:.06), Mth.lerp(partial,zo,z)-eye.z);
        pose.mulPose(Axis.YP.rotationDegrees(heading));
        pose.mulPose(Axis.XP.rotationDegrees(onGround ? 90 : (age+partial)*24));
        float scale = Math.min(1, (lifetime-age)/16F);
        pose.scale(scale,scale,scale);
        var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        var buffer = buffers.getBuffer(MAT);
        int light = getLightColor(partial);
        if (mawPart>=0) {
            gutmawFragment(new CreatureMesh(CUBE,pose,buffer,light,OverlayTexture.NO_OVERLAY,-1));
            buffers.endBatch(MAT);
            return;
        }
        if (botanical>=0) {
            debrisPlant(new CreatureMesh(CUBE,pose,buffer,light,OverlayTexture.NO_OVERLAY,-1));
            buffers.endBatch(MAT);
            return;
        }
        if (bloomPiece>=0) {
            bloomPiece(new CreatureMesh(CUBE,pose,buffer,light,OverlayTexture.NO_OVERLAY,-1));
            buffers.endBatch(MAT);
            return;
        }
        if (knellPiece>=0) {
            knellPiece(pose,buffer,light);
            buffers.endBatch(MAT);
            return;
        }
        if (fragment!=null) {
            int color=switch(fragment) {
                case BRAIN -> 0xd77879;
                case GUT -> 0xb85752;
                case HEART -> 0x8c172a;
                case SPINE,JAW -> 0xe3cd9e;
                default -> 0x9e3847;
            };
            segment(pose,buffer,light,color,-.34F,1.6F,1.54F);
            pose.translate(.024,.02,.018);
            segment(pose,buffer,light,0x651326,.59F,1.19F,1.37F);
            buffers.endBatch(MAT);
            return;
        }
        if (paw) {
            segment(pose,buffer,light,0x8a2230,-4.29F,3.63F,1.75F);
            segment(pose,buffer,light,0xd1bc94,-5.52F,1.04F,1.95F);
            segment(pose,buffer,light,0x503a31,-1.32F,3.84F,4.93F);
            pose.mulPose(Axis.ZP.rotationDegrees(-24));
            segment(pose,buffer,light,0x302126,2.39F,2.85F,5.31F);
            segment(pose,buffer,light,0x211c22,5.36F,3.95F,2.46F);
            pose.translate(-.08,0,0);
            for(int i=0;i<3;i++) {
                segment(pose,buffer,light,0xd7b68a,6.94F,.68F,1.62F);
                pose.translate(.08,0,0);
            }
            buffers.endBatch(MAT);
            return;
        }
        if (large) {
            segment(pose,buffer,light,0x354748,-4,5.1F,8.6F);
            segment(pose,buffer,light,0x812e27,-8,4.4F,1.52F);
            segment(pose,buffer,light,0xc4b48e,-9.4F,1.1F,2.18F);
            pose.mulPose(Axis.ZP.rotationDegrees(22));
            segment(pose,buffer,light,0x83766a,3.88F,3.45F,8.32F);
            segment(pose,buffer,light,0xb09a76,5.24F,3.96F,1.54F);
            segment(pose,buffer,light,0x3d292a,8.31F,3.92F,2.1F);
            if (arm) {
                pose.translate(-.1,0,0);
                for (int i=0;i<4;i++) {
                    segment(pose,buffer,light,0xb9ab93,10.17F,.74F,3.78F-i*.32F);
                    pose.translate(.07,0,0);
                }
            }
            buffers.endBatch(MAT);
            return;
        }
        segment(pose, buffer, light, arm ? sleeve : 0x353841, -1.6F,4,4.8F);
        segment(pose, buffer, light, arm ? skin : 0x24212a, 2.5F,3.8F,3.6F);
        segment(pose, buffer, light, 0x8d2635,-4.35F,3.7F,.8F);
        segment(pose, buffer, light, 0xe3cd9e,-5.1F,1.1F,1.2F);
        buffers.endBatch(MAT);
    }

    private static void segment(PoseStack pose, VertexConsumer buffer, int light, int color, float y, float w, float h) {
        pose.pushPose();
        pose.translate(0,y/16,0);
        pose.scale(w,h,w);
        CUBE.render(pose,buffer,light,OverlayTexture.NO_OVERLAY,0xff000000 | color);
        pose.popPose();
    }

    /** Ballistic drops stop at the first block face, then spread and dry in place. */
    private static final class Spray extends Particle {
        private static final ParticleGroup MAX_DROPS=new ParticleGroup(128);
        private final float width,angle;
        private boolean plant,ichor,green;
        private net.minecraft.core.Direction surface;
        private net.minecraft.core.BlockPos block;

        Spray(ClientLevel level,Vec3 pos,Vec3 v) {
            super(level,pos.x,pos.y,pos.z);
            xd=v.x; yd=v.y; zd=v.z;
            width=.52F+random.nextFloat()*.95F;
            angle=random.nextFloat()*360;
            lifetime=125+random.nextInt(95);
            setSize(.12F,.12F);
        }
        @Override public Optional<ParticleGroup> getParticleGroup() { return Optional.of(MAX_DROPS); }
        @Override public ParticleRenderType getRenderType() { return ParticleRenderType.CUSTOM; }
        @Override public void tick() {
            if (++age>=lifetime || !AfterfallConfig.GORE_DETAILS.get()) { remove(); return; }
            if (surface!=null) {
                if (age%10==0 && level.getBlockState(block).isAir()) remove();
                return;
            }
            if (age>22 || isInWater()) { remove(); return; }
            xo=x; yo=y; zo=z;
            Vec3 from=new Vec3(x,y,z), to=from.add(xd,yd,zd);
            var hit=level.clip(new net.minecraft.world.level.ClipContext(from,to,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,
                    net.minecraft.world.phys.shapes.CollisionContext.empty()));
            if (hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK) {
                block=hit.getBlockPos();
                surface=hit.getDirection();
                var v=hit.getLocation().add(Vec3.atLowerCornerOf(surface.getNormal()).scale(.005+random.nextFloat()*.004));
                setPos(v.x,v.y,v.z);
            } else {
                setPos(to.x,to.y,to.z);
                xd*=.91;
                yd=yd*.94-.043;
                zd*=.91;
            }
        }
        private boolean isInWater() {
            return !level.getFluidState(net.minecraft.core.BlockPos.containing(x,y,z)).isEmpty();
        }
        @Override public void render(VertexConsumer unused,Camera camera,float partial) {
            var eye=camera.getPosition();
            PoseStack pose=new PoseStack();
            float blend=surface==null?partial:1;
            pose.translate(Mth.lerp(blend,xo,x)-eye.x,Mth.lerp(blend,yo,y)-eye.y,Mth.lerp(blend,zo,z)-eye.z);
            var buffers=Minecraft.getInstance().renderBuffers().bufferSource();
            var buffer=buffers.getBuffer(MAT);
            int light=getLightColor(partial);
            float size=width*Math.min(1F,(lifetime-age)/24F);
            if (surface==null) {
                pose.mulPose(Axis.YP.rotationDegrees(angle));
                pose.mulPose(Axis.XP.rotationDegrees(age*27));
                segment(pose,buffer,light,green?0xb2de35:ichor?0xeaae29:plant?0x690f26:0xae1d2e,0,size,size*(plant?2.27F:1.85F));
            } else {
                pose.mulPose(surface.getRotation());
                pose.mulPose(Axis.YP.rotationDegrees(angle));
                pose.scale(size,1,size);
                segment(pose,buffer,light,green?0x90b023:ichor?0xe3a81d:plant?0x620d24:age<55?0x97132a:0x5f1021,0,plant?3.19F:2.65F,.058F);
                pose.translate(.099,.001,.062);
                segment(pose,buffer,light,green?0xc2e43c:ichor?0xffcb34:0x781120,0,1.49F,.068F);
                pose.translate(-.265,.001,-.18);
                segment(pose,buffer,light,green?0x6f9c2f:ichor?0xc9801d:0x5c1022,0,.79F,.063F);
            }
            buffers.endBatch(MAT);
        }
    }

    static void pool(ClientLevel level,Vec3 position) {
        if (!AfterfallConfig.GORE_DETAILS.get()) return;
        var pool=new Stain(level,position.add(0,.14,0),true);
        pool.pin();
        pool.setLifetime(410);
        pool.pool=true;
        Minecraft.getInstance().particleEngine.add(pool);
    }

    static void smear(ClientLevel level,Vec3 position,float yaw) {
        if (!AfterfallConfig.GORE_DETAILS.get()) return;
        var mark=new Stain(level,position.add(0,.04,0),true);
        mark.orientation=-yaw+level.random.nextFloat()*12-6;
        mark.pin();
        mark.drag=true;
        Minecraft.getInstance().particleEngine.add(mark);
    }

    /** A bounded splash, using normal particle collisions. No decals are written to the save. */
    private static final class Stain extends Particle {
        private static final ParticleGroup STAINS = new ParticleGroup(48);
        private float orientation;
        private final float size;
        private boolean drag,pool;
        void pin() { xd=zd=0; }

        Stain(ClientLevel level, Vec3 pos, boolean severe) {
            super(level,pos.x,pos.y,pos.z);
            gravity = 1;
            friction = .78F;
            lifetime = 210;
            xd = random.nextGaussian()*.045;
            zd = random.nextGaussian()*.045;
            orientation = random.nextFloat()*360;
            size = severe ? 1 : .55F;
            setSize(.1F,.04F);
        }

        @Override public Optional<ParticleGroup> getParticleGroup() { return Optional.of(STAINS); }
        @Override public ParticleRenderType getRenderType() { return ParticleRenderType.CUSTOM; }

        @Override public void render(VertexConsumer unused, Camera camera, float partial) {
            if (!onGround || !AfterfallConfig.GORE_DETAILS.get()) return;
            var eye = camera.getPosition();
            PoseStack pose = new PoseStack();
            pose.translate(x-eye.x, y-eye.y+.005, z-eye.z);
            pose.mulPose(Axis.YP.rotationDegrees(orientation));
            float width = size * Math.min(1F,Math.min(age/18F,(lifetime-age)/20F));
            if (pool) {
                width=2.42F*Math.min(1F,Math.min((age+partial)/36F,(lifetime-age)/40F));
                pose.scale(width,1,width*.86F);
            } else if (drag) pose.scale(width*.72F,1,width*1.62F);
            else pose.scale(width,1,width);
            var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
            var buffer = buffers.getBuffer(MAT);
            int light = getLightColor(partial);
            if (pool) {
                for (int i=0;i<11;i++) {
                    pose.pushPose();
                    pose.mulPose(Axis.YP.rotationDegrees(i*32.73F));
                    pose.translate(.17+(i%3)*.04,.0004*i,0);
                    segment(pose,buffer,light,i%2==0?0x771427:0x59101b,0,3.13F-(i%3)*.5F,.053F);
                    pose.translate(.19,.0004,.044);
                    segment(pose,buffer,light,0x7f1724,0,.58F+i%3*.18F,.054F);
                    pose.popPose();
                }
                pose.translate(0,.005,0);
            }
            segment(pose,buffer,light,0x691624,0,6,.07F);
            pose.translate(.15,.003,.05);
            segment(pose,buffer,light,0x89212a,0,4.1F,.07F);
            pose.translate(-.32,.001,.10);
            segment(pose,buffer,light,0x4b101c,0,3.2F,.07F);
            pose.translate(-.14,0,.13);
            segment(pose,buffer,light,0x771522,0,1.2F,.07F);
            pose.translate(.28,0,.06);
            segment(pose,buffer,light,0x821522,0,1.6F,.07F);
            buffers.endBatch(MAT);
        }
    }
}
