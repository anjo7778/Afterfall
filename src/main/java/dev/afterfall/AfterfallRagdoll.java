package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import static dev.afterfall.InfectedAnatomy.Part.*;

/** Cosmetic death bodies. Client ticks simulate in model pixels, block collisions run in world space. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class AfterfallRagdoll {
    private static final int LIMIT = 12, LIFETIME = 120;
    private static final Map<LivingEntity, AfterfallRagdoll> bodies = new IdentityHashMap<>();
    private final LivingEntity mob;
    private final Vec3 anchor, left, back;
    private final float heading, sx, sy, floor;
    private final Point neck, pelvis, skull;
    private final Point[] hands = new Point[2], feet = new Point[2];
    private final float armSpan, legLength;
    private int age, still;

    @SubscribeEvent public static void replace(RenderLivingEvent.Pre<?, ?> event) {
        LivingEntity actor = event.getEntity();
        if (!(actor instanceof Infected || actor instanceof Survivor) || !actor.isDeadOrDying()
                || actor.isInvisible() || actor.isBaby() || !InfectedAnatomy.enabled()
                || !AfterfallConfig.RAGDOLLS.get()) return;
        if (!bodies.containsKey(actor)) {
            if (bodies.size() >= LIMIT || actor.deathTime > 4 || actor.distanceToSqr(
                    Minecraft.getInstance().gameRenderer.getMainCamera().getPosition()) > 32*32) return;
            bodies.put(actor, new AfterfallRagdoll(actor));
        }
        event.setCanceled(true);
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        bodies.clear();
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.isPaused() || bodies.isEmpty()) return;
        bodies.values().removeIf(body -> body.mob.level() != mc.level || !body.mob.isDeadOrDying()
                || !AfterfallConfig.RAGDOLLS.get() || !InfectedAnatomy.enabled() || ++body.age >= LIFETIME);
        for (var body : bodies.values()) if (body.still < 6) body.step();
    }

    @SubscribeEvent public static void frame(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || bodies.isEmpty()) return;
        var mc = Minecraft.getInstance();
        var dispatcher = mc.getEntityRenderDispatcher();
        var buffers = mc.renderBuffers().bufferSource();
        var eye = event.getCamera().getPosition();
        var pose = event.getPoseStack();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        for (var body : bodies.values()) {
            var actor = body.mob;
            if (actor.level() != mc.level || actor.isInvisible() || eye.distanceToSqr(body.anchor) > 40*40) continue;
            int light = dispatcher.getPackedLightCoords(actor, partial);
            Object renderer = dispatcher.getRenderer(actor);
            pose.pushPose();
            Vec3 origin = body.anchor.subtract(eye);
            pose.translate(origin.x,origin.y,origin.z);
            pose.mulPose(Axis.YP.rotationDegrees(180 - body.heading));
            pose.scale(-body.sx,-body.sy,body.sx);
            pose.translate(0,-body.floor/16,0);
            if (renderer instanceof InfectedRenderer infected)
                infected.corpse(body, (Infected)actor, pose, buffers, light, partial);
            else if (renderer instanceof SurvivorRenderer survivor)
                survivor.corpse(body, (Survivor)actor, pose, buffers, light, partial);
            pose.popPose();
        }
        buffers.endLastBatch();
    }

    private AfterfallRagdoll(LivingEntity actor) {
        mob = actor;
        boolean npc = actor instanceof Survivor;
        boolean heavy = actor instanceof Infected z && z.strain().heavy();
        boolean prone = actor instanceof Infected z && z.crawling();
        int wounds = actor instanceof Infected z ? z.injuries() : 0;
        heading = mob.yBodyRot;
        left = Vec3.directionFromRotation(0, heading - 90);
        back = Vec3.directionFromRotation(0, heading).scale(-1);
        anchor = actor.position();
        sx = npc ? RoxyModel.SCALE : heavy ? 1.32F : 1;
        sy = npc ? RoxyModel.SCALE : heavy ? 1.14F : 1;
        floor = 24 + (npc ? RoxyModel.LEG_EXTRA : 0);
        armSpan = heavy ? 6.7F : 5;
        legLength = floor - 14;
        double side = (actor.getId() % 2 == 0 ? 1 : -1);
        Vec3 velocity = local(actor.getDeltaMovement());
        if (velocity.length() > 5) velocity = velocity.normalize().scale(5);
        Vec3 force = velocity.add(.29*side, -.08, prone ? -.45 : velocity.z < -.3 ? -1.85 : 1.85);
        neck = new Point(prone ? new Vec3(0,19,-5) : new Vec3(0,.2,-1), force, 2.6);
        pelvis = new Point(prone ? new Vec3(0,21,7) : new Vec3(0,12,0), force.scale(.38), 2.35);
        skull = new Point(neck.pos.add(0,prone ? 0 : -4,prone ? -4 : 0), force.scale(1.12), npc ? 4.65 : 4);
        for (int i=0; i<2; i++) {
            int sign = 2*i-1;
            if (!(i==0 ? RIGHT_ARM : LEFT_ARM).destroyed(wounds)) {
                Vec3 wrist = neck.pos.add(sign*(armSpan+2),prone ? 1 : 9,prone ? -8 : -6);
                hands[i] = new Point(wrist, force.scale(.63).add(sign*.76,0,side*sign*.52), 2);
            }
            if (!(i==0 ? RIGHT_LEG : LEFT_LEG).destroyed(wounds))
                feet[i] = new Point(new Vec3(sign*2.3,floor-2,prone ? 17 : sign*.85),
                        velocity.scale(.26).add(sign*.31,0,0),2);
        }
    }

    private Vec3 world(Vec3 p) {
        return left.scale(p.x*sx/16).add(back.scale(p.z*sx/16)).add(0,-p.y*sy/16,0);
    }

    private Vec3 local(Vec3 v) {
        return new Vec3(v.dot(left)*16/sx, -v.y*16/sy, v.dot(back)*16/sx);
    }

    private final class Point {
        Vec3 pos, prev, next;
        final double radius;

        Point(Vec3 pos, Vec3 speed, double radius) {
            this.pos = next = pos;
            prev = pos.subtract(speed);
            this.radius = radius;
        }

        void predict() {
            next = pos.add(pos.subtract(prev).scale(.946)).add(0,.84,0);
        }

        // Clamp a swept box against the actual block shapes, including steps and slabs.
        double commit() {
            Vec3 center = anchor.add(world(pos.add(0,-floor,0)));
            Vec3 move = world(next.subtract(pos));
            AABB box = AABB.ofSize(center, radius*sx/8, radius*sy/8, radius*sx/8);
            Vec3 allowed = Entity.collideBoundingBox(null,move,box,mob.level(),List.of());
            boolean landed = allowed.y > move.y + 1e-6;
            Vec3 delta = local(allowed);
            prev = pos;
            pos = pos.add(delta);
            if (landed) prev = prev.lerp(pos,.58);
            return delta.lengthSqr();
        }

        Vec3 sample(float partial) {
            return age == 0 || still >= 6 ? pos : prev.lerp(pos,partial);
        }
    }

    private static void link(Point a, Point b, Vec3 offset, double length, double weight) {
        if (b == null) return;
        Vec3 delta = b.next.subtract(a.next).subtract(offset);
        double distance = delta.length();
        if (distance < 1e-6) return;
        Vec3 correction = delta.scale((distance-length)/distance);
        a.next = a.next.add(correction.scale(weight));
        b.next = b.next.subtract(correction.scale(1-weight));
    }

    // A minimum neck-to-ankle distance limits the angle between the spine and thigh.
    // Without this unilateral constraint, a planted foot can fold the chest into the knees.
    private void hipLimit(Point foot, Vec3 offset) {
        if (foot == null) return;
        double minSqr = 12*12 + legLength*legLength + 24*legLength*.5; // cos(60 degrees)
        if (foot.next.subtract(neck.next).subtract(offset).lengthSqr() < minSqr)
            link(neck,foot,offset,Math.sqrt(minSqr),.34);
    }

    private void step() {
        neck.predict();
        pelvis.predict();
        skull.predict();
        for (var p : hands) if (p!=null) p.predict();
        for (var p : feet) if (p!=null) p.predict();
        for (int pass=0; pass<6; pass++) {
            link(neck,pelvis,Vec3.ZERO,12,.5);
            Vec3 down = pelvis.next.subtract(neck.next).normalize();
            link(neck,skull,down.scale(-2.9),1.1,.19);
            for (int i=0; i<2; i++) {
                int side = i*2-1;
                link(neck,hands[i],down.scale(2).add(side*armSpan,0,0),9,.17);
                Vec3 hipOffset = new Vec3(side*2,0,0);
                link(pelvis,feet[i],hipOffset,legLength,.19);
                hipLimit(feet[i],hipOffset);
            }
        }
        double motion = neck.commit()+pelvis.commit()+skull.commit();
        for (var p : hands) if (p!=null) motion += p.commit();
        for (var p : feet) if (p!=null) motion += p.commit();
        still = motion < .018 ? still+1 : 0;
    }

    private static void orient(ModelPart part, Vec3 pivot, Vec3 axis) {
        part.setPos((float)pivot.x,(float)pivot.y,(float)pivot.z);
        float pitch = (float)Math.atan2(axis.z,axis.y);
        float roll = (float)-Math.atan2(axis.x,Math.hypot(axis.y,axis.z));
        Vector3f angles = new Quaternionf().rotationX(pitch).rotateZ(roll).getEulerAnglesZYX(new Vector3f());
        part.setRotation(angles.x,angles.y,angles.z);
    }

    // Prepare the same model and armor layers used alive. Never draw held items after the server drops them.
    <T extends LivingEntity, M extends HumanoidModel<T>> void draw(T actor, M model, ResourceLocation texture,
            List<RenderLayer<T,M>> layers, PoseStack pose, MultiBufferSource buffers, int light, float partial) {
        model.attackTime = 0;
        model.riding = model.young = false;
        model.setupAnim(actor,0,0,actor.tickCount,0,0);
        Vec3 n = neck.sample(partial), hip = pelvis.sample(partial);
        Vec3 down = hip.subtract(n).normalize();
        orient(model.body,n,down);
        orient(model.head,n,n.subtract(skull.sample(partial)));
        model.hat.copyFrom(model.head);
        for (int i=0; i<2; i++) {
            int sign = 2*i-1;
            Vec3 shoulder = n.add(down.scale(2)).add(sign*armSpan,0,0);
            Vec3 thigh = hip.add(sign*2,0,0);
            ModelPart arm = i==0 ? model.rightArm : model.leftArm;
            ModelPart leg = i==0 ? model.rightLeg : model.leftLeg;
            orient(arm,shoulder,hands[i]==null ? down : hands[i].sample(partial).subtract(shoulder));
            orient(leg,thigh,feet[i]==null ? down : feet[i].sample(partial).subtract(thigh));
            if (actor instanceof Survivor) {
                arm.getChild("elbow").xRot = -.08F;
                leg.getChild("knee").xRot = .04F;
            }
        }
        if (actor instanceof Survivor) {
            model.head.getChild("eyes").visible = false;
            model.head.getChild("closed").visible = true;
        }
        model.renderToBuffer(pose,buffers.getBuffer(model.renderType(texture)),light,OverlayTexture.NO_OVERLAY,-1);
        for (var layer : layers) if (layer instanceof HumanoidArmorLayer || layer instanceof PlateLayer)
            layer.render(pose,buffers,light,actor,0,0,partial,actor.tickCount,0,0);
    }
}
