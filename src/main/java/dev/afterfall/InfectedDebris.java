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
    private final boolean arm;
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
        if (!(event.getEntity() instanceof Infected mob) || !(mob.level() instanceof ClientLevel level)) return;
        int before = mob.lastClientInjuries, state = mob.injuries();
        mob.lastClientInjuries = state;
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
                    .add(left.scale(part.limb() ? sign*.24 : 0));
            if (part.limb() && part.destroyed(state))
                Minecraft.getInstance().particleEngine.add(new InfectedDebris(level, point, left.scale(sign), arm, mob.strain()));
            if (part.destroyed(state) && !part.limb()) {
                for (int i=0;i<3;i++) {
                    var dir=left.scale((i-1)*.82).add(Vec3.directionFromRotation(0,mob.yBodyRot).scale(.48+i*.2));
                    var piece=new InfectedDebris(level,point,dir,false,mob.strain());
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

    private InfectedDebris(ClientLevel level, Vec3 pos, Vec3 out, boolean arm, Strain strain) {
        super(level, pos.x, pos.y, pos.z);
        this.arm = arm;
        sleeve = InfectedModel.coat(strain);
        skin = InfectedModel.skin(strain);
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
        var eye = camera.getPosition();
        var pose = new PoseStack();
        pose.translate(Mth.lerp(partial,xo,x)-eye.x, Mth.lerp(partial,yo,y)-eye.y+(fragment==null?.13:.06), Mth.lerp(partial,zo,z)-eye.z);
        pose.mulPose(Axis.YP.rotationDegrees(heading));
        pose.mulPose(Axis.XP.rotationDegrees(onGround ? 90 : (age+partial)*24));
        float scale = Math.min(1, (lifetime-age)/16F);
        pose.scale(scale,scale,scale);
        var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        var buffer = buffers.getBuffer(MAT);
        int light = getLightColor(partial);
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
                segment(pose,buffer,light,0xae1d2e,0,size,size*1.85F);
            } else {
                pose.mulPose(surface.getRotation());
                pose.mulPose(Axis.YP.rotationDegrees(angle));
                pose.scale(size,1,size);
                segment(pose,buffer,light,age<55?0x97132a:0x5f1021,0,2.65F,.058F);
                pose.translate(.099,.001,.062);
                segment(pose,buffer,light,0x781120,0,1.49F,.068F);
                pose.translate(-.265,.001,-.18);
                segment(pose,buffer,light,0x5c1022,0,.79F,.063F);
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
