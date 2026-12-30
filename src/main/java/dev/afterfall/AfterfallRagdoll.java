package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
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

/** World collision is evaluated in blocks. Skeletal constraints use each model's pixel lengths. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class AfterfallRagdoll {
    private static final int LIMIT=12, LIFETIME=120;
    private static final Map<LivingEntity,AfterfallRagdoll> bodies=new IdentityHashMap<>();
    private final LivingEntity mob;
    private Remains remains;
    private final boolean casualty;
    private final KnellbackRig knell;
    private final HoundRig hound;
    private Vec3 anchor,left,back,trail;
    private float heading,lastHeading,lift;
    private final float sx,sy,floor,armSpan,legLength;
    private final Point neck,pelvis,skull;
    private final Point[] hands=new Point[2],feet=new Point[2],elbows=new Point[2],knees=new Point[2];
    private int age,still;
    private boolean pinned,pooled;

    @SubscribeEvent public static void replace(RenderLivingEvent.Pre<?,?> event) {
        LivingEntity actor=event.getEntity();
        if (actor.isInvisible() || actor.isBaby()) return;
        if (Gutmaw.person(actor) && actor.isAlive() && !FieldRescue.down(actor) && GutmawLift.render(actor,event)) {
            event.setCanceled(true);
            return;
        }
        if (actor instanceof AbstractClientPlayer player && player.isAlive() && !FieldRescue.down(player)
                && player.isShiftKeyDown() && player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty()) {
            var target=gripped(player);
            if (target!=null) {
                CasualtyPlayerModel.of(player).rescue(player,target,event.getPoseStack(),event.getMultiBufferSource(),
                        event.getPartialTick(),event.getPackedLight());
                event.setCanceled(true);
                return;
            }
        }
        if (actor.isAlive() && FieldRescue.down(actor) && AfterfallConfig.RAGDOLLS.get()) {
            if (actor.distanceToSqr(Minecraft.getInstance().gameRenderer.getMainCamera().getPosition())>40*40) return;
            var old=bodies.get(actor);
            if (old==null || !old.casualty) bodies.put(actor,new AfterfallRagdoll(actor,true));
            event.setCanceled(true);
            return;
        }
        if (!actor.isDeadOrDying()) return;
        for (var b:bodies.values()) if (b.remains!=null && b.remains.look().getInt("id")==actor.getId()
                && b.mob.getUUID().equals(actor.getUUID())) {
            event.setCanceled(true);
            return;
        }
        if (!(actor instanceof Infected || actor instanceof Survivor || actor instanceof Pallbearer || actor instanceof CarrionHound || actor instanceof Knellback)
                || !InfectedAnatomy.enabled() || !AfterfallConfig.RAGDOLLS.get()) return;
        var old=bodies.get(actor);
        if (old==null || old.casualty) {
            if (bodies.size()>=LIMIT || actor.deathTime>4 || actor.distanceToSqr(
                    Minecraft.getInstance().gameRenderer.getMainCamera().getPosition())>32*32) return;
            bodies.put(actor,new AfterfallRagdoll(actor,false));
        }
        event.setCanceled(true);
    }

    static Entity gripped(LivingEntity helper) {
        if (!AfterfallConfig.RAGDOLLS.get() || !helper.isAlive() || helper.getId()==0) return null;
        int id=helper.getId();
        var local=Minecraft.getInstance().player;
        if (local!=null && FieldRescue.down(local) && local.getPersistentData().getInt(RescueSync.GRIP)==id)
            return local;
        for (var b:bodies.values()) {
            if (b.remains!=null && !b.remains.isRemoved() && b.remains.grip()==id) return b.remains;
            if (b.casualty && FieldRescue.down(b.mob) && b.mob.getPersistentData().getInt(RescueSync.GRIP)==id)
                return b.mob;
        }
        return null;
    }

    static float facing(Entity helper,Entity target,float partial) {
        var gap=target.getPosition(partial).subtract(helper.getPosition(partial));
        return (float)Math.toDegrees(Math.atan2(-gap.x,gap.z));
    }

    static void brace(HumanoidModel<?> model,boolean medic) {
        float reach=medic?5.3F:3.6F;
        model.body.setPos(0,medic?5.6F:3.65F,-reach);
        model.body.setRotation(medic?.83F:.68F,0,0);
        model.head.setPos(0,medic?5.9F:4.15F,-reach-.45F);
        model.head.setRotation(.53F,0,0);
        model.hat.copyFrom(model.head);
        for (int sign:new int[]{-1,1}) {
            var arm=sign<0?model.rightArm:model.leftArm;
            var leg=sign<0?model.rightLeg:model.leftLeg;
            arm.setPos(sign*5,medic?7.16F:5.52F,-reach+.5F);
            arm.setRotation(medic?-.49F:-.81F,0,-sign*.055F);
            arm.getChild("elbow").setRotation(-.26F,0,0);
            leg.setPos(sign*2,12.6F,3.5F);
            leg.xRot=leg.xRot*.55F-.25F;
            leg.getChild("knee").setRotation(.47F,0,0);
        }
    }

    static void track(Remains r) {
        if (r.distanceToSqr(Minecraft.getInstance().gameRenderer.getMainCamera().getPosition())>40*40) return;
        for (var b:bodies.values()) if (b.remains==r) return;
        var tag=r.look();
        Entity source=r.level().getEntity(tag.getInt("id"));
        if (!(source instanceof net.minecraft.world.entity.player.Player) && source instanceof LivingEntity actor
                && actor.getUUID().equals(tag.getUUID("source")) && actor.isDeadOrDying()) {
            var old=bodies.get(actor);
            if (old!=null && !old.casualty && old.remains==null) {
                old.remains=r;
                return;
            }
        }
        LivingEntity display=RemainsRenderer.mirror(r);
        if (source!=null && source.getUUID().equals(display.getUUID())) display.setDeltaMovement(source.getDeltaMovement());
        var b=new AfterfallRagdoll(display,false);
        b.remains=r;
        if (r.level().getGameTime()-tag.getLong("born")>12 || !AfterfallConfig.RAGDOLLS.get()) b.rest();
        bodies.put(display,b);
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { bodies.clear(); }

    private boolean expired(Minecraft mc) {
        if (mob.level()!=mc.level) return true;
        if (casualty) return !mob.isAlive() || mob.isRemoved() || !FieldRescue.down(mob) || !AfterfallConfig.RAGDOLLS.get()
                || mob.distanceToSqr(mc.gameRenderer.getMainCamera().getPosition())>42*42;
        if (remains!=null) return remains.isRemoved() || remains.distanceToSqr(mc.gameRenderer.getMainCamera().getPosition())>42*42;
        return !mob.isDeadOrDying() || age>=LIFETIME || !AfterfallConfig.RAGDOLLS.get() || !InfectedAnatomy.enabled();
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        var mc=Minecraft.getInstance();
        if (mc.isPaused() || bodies.isEmpty()) return;
        bodies.values().removeIf(body->body.expired(mc));
        for (var b:bodies.values()) {
            b.age++;
            if (b.hound!=null || b.knell!=null || b.casualty || b.remains!=null && (b.pinned || b.age>=15 || b.remains.grip()!=0)) b.follow();
            else if (b.still<6) b.step();
        }
    }

    @SubscribeEvent public static void frame(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || bodies.isEmpty()) return;
        var mc=Minecraft.getInstance();
        var dispatcher=mc.getEntityRenderDispatcher();
        var buffers=mc.renderBuffers().bufferSource();
        var eye=event.getCamera().getPosition();
        var pose=event.getPoseStack();
        float partial=event.getPartialTick().getGameTimeDeltaPartialTick(false);
        for (var b:bodies.values()) {
            var actor=b.mob;
            if (b.expired(mc) || actor.isInvisible() || eye.distanceToSqr(b.anchor)>40*40
                    || actor==event.getCamera().getEntity() && !event.getCamera().isDetached()) continue;
            var root=b.remains==null ? actor : b.remains;
            int light=dispatcher.getPackedLightCoords(root,partial);
            Object renderer=dispatcher.getRenderer(actor);
            pose.pushPose();
            Vec3 origin=(b.pinned?root.getPosition(partial):b.anchor).subtract(eye);
            pose.translate(origin.x,origin.y,origin.z);
            pose.mulPose(Axis.YP.rotationDegrees(180-Mth.rotLerp(partial,b.lastHeading,b.heading)));
            pose.scale(-b.sx,-b.sy,b.sx);
            pose.translate(0,-b.floor/16,0);
            if (renderer instanceof PallbearerRenderer bearer)
                bearer.corpse(b,(Pallbearer)actor,pose,buffers,light,partial);
            else if (renderer instanceof CarrionHoundRenderer dog)
                dog.corpse(b.hound,(CarrionHound)actor,pose,buffers,light,partial);
            else if (renderer instanceof KnellbackRenderer monster)
                monster.corpse(b.knell,(Knellback)actor,pose,buffers,light,partial);
            else if (renderer instanceof InfectedRenderer infected)
                infected.corpse(b,(Infected)actor,pose,buffers,light,partial);
            else if (renderer instanceof SurvivorRenderer survivor)
                survivor.corpse(b,(Survivor)actor,pose,buffers,light,partial);
            else if (actor instanceof AbstractClientPlayer player) {
                var model=CasualtyPlayerModel.of(player);
                b.draw(player,model,model.getTextureLocation(player),model.layers,pose,buffers,light,partial);
            }
            pose.popPose();
        }
        buffers.endLastBatch();
    }

    private void axes(float yaw) {
        heading=yaw;
        left=Vec3.directionFromRotation(0,yaw-90);
        back=Vec3.directionFromRotation(0,yaw).scale(-1);
    }

    private AfterfallRagdoll(LivingEntity actor,boolean living) {
        mob=actor;
        casualty=living;
        boolean npc=actor instanceof Survivor, pall=actor instanceof Pallbearer;
        boolean heavy=actor instanceof Infected z && z.strain().heavy();
        boolean prone=actor instanceof Infected z && z.crawling();
        int wounds=actor instanceof Infected z ? z.injuries() : actor instanceof Pallbearer p?p.wounds():0;
        axes(actor.yBodyRot);
        lastHeading=heading;
        anchor=actor.position();
        sx=npc?RoxyModel.SCALE:heavy?1.32F:1;
        sy=npc?RoxyModel.SCALE:heavy?1.14F:1;
        floor=24+(npc?RoxyModel.LEG_EXTRA:0);
        armSpan=pall?9:heavy?6.7F:5;
        legLength=pall?17:floor-14;
        if (actor instanceof CarrionHound dog) {
            neck=pelvis=skull=null;
            pinned=true;
            knell=null;
            hound=new HoundRig(this,dog.wounds());
            return;
        }
        hound=null;
        if (actor instanceof Knellback beast) {
            neck=pelvis=skull=null;
            pinned=true;
            knell=new KnellbackRig(this,beast.wounds());
            return;
        }
        knell=null;
        double side=actor.getId()%2==0?1:-1;
        Vec3 velocity=local(actor.getDeltaMovement());
        if (velocity.length()>5) velocity=velocity.normalize().scale(5);
        Vec3 force=velocity.add(.29*side,-.08,prone?-.45:velocity.z<-.3?-1.85:1.85);
        neck=new Point(prone?new Vec3(0,19,-5):new Vec3(0,.2,-1),force,2.6);
        pelvis=new Point(prone?new Vec3(0,21,7):new Vec3(0,12,0),force.scale(.38),2.35);
        skull=new Point(neck.pos.add(0,prone?0:-4,prone?-4:0),force.scale(1.12),npc?4.65:4);
        for (int i=0;i<2;i++) {
            int sign=2*i-1;
            if (!(i==0?RIGHT_ARM:LEFT_ARM).destroyed(wounds)) {
                Vec3 wrist=neck.pos.add(sign*(armSpan+2),prone?1:9,prone?-8:-6);
                hands[i]=new Point(wrist,force.scale(.63).add(sign*.76,0,side*sign*.52),2);
                elbows[i]=new Point(neck.pos.add(sign*armSpan,2,0).lerp(wrist,.45),force.scale(.8),1.8);
            }
            if (!(i==0?RIGHT_LEG:LEFT_LEG).destroyed(wounds)) {
                feet[i]=new Point(new Vec3(sign*2.3,floor-2,prone?17:sign*.85),velocity.scale(.26).add(sign*.31,0,0),2);
                knees[i]=new Point(pelvis.pos.lerp(feet[i].pos,.55).add(sign,0,-1.5),force.scale(.3),1.9);
            }
        }
        if (pall) {
            neck.place(new Vec3(0,-11,-2));
            neck.prev=neck.pos.subtract(force);
            pelvis.place(new Vec3(0,4,1));
            skull.place(new Vec3(0,-12,-10));
            for (int i=0;i<2;i++) {
                int s=i*2-1;
                if (hands[i]!=null) {
                    elbows[i].place(new Vec3(s*12,4,1));
                    hands[i].place(new Vec3(s*11,16,-6));
                }
                if (knees[i]!=null) knees[i].place(new Vec3(s*4,12,-3));
            }
        }
        if (living) rest();
    }

    private void rest() {
        pinned=true;
        if (hound!=null) { hound.rest(); return; }
        if (knell!=null) { knell.rest(); return; }
        boolean pall=mob instanceof Pallbearer;
        neck.place(pall?new Vec3(0,floor-6.3,8):new Vec3(0,floor-2.8,6));
        pelvis.place(pall?new Vec3(0,floor-3.5,-7):new Vec3(0,floor-2.4,-6));
        skull.place(pall?new Vec3(0,floor-5,14):new Vec3(0,floor-skull.radius,9.7));
        for (int i=0;i<2;i++) {
            int sign=2*i-1;
            if (hands[i]!=null) {
                if (pall) {
                    elbows[i].place(new Vec3(sign*16,floor-3,-4));
                    hands[i].place(new Vec3(sign*12,floor-2,-16));
                } else {
                    elbows[i].place(new Vec3(sign*(armSpan+2.6),floor-2,1));
                    hands[i].place(new Vec3(sign*(armSpan+3.5),floor-2,-3.7));
                }
            }
            if (feet[i]!=null) {
                knees[i].place(new Vec3(sign*3,floor-3,-6-legLength*.54));
                feet[i].place(new Vec3(sign*3.8,floor-2,-5.7-legLength));
            }
        }
    }

    private Vec3 world(Vec3 p) {
        return left.scale(p.x*sx/16).add(back.scale(p.z*sx/16)).add(0,-p.y*sy/16,0);
    }
    private Vec3 local(Vec3 v) { return new Vec3(v.dot(left)*16/sx,-v.y*16/sy,v.dot(back)*16/sx); }
    private Vec3 shift=Vec3.ZERO;
    private float turn;

    final class Point {
        Vec3 pos,prev,next;
        final double radius;
        Point(Vec3 p,Vec3 speed,double radius) {
            place(p);
            prev=pos.subtract(speed);
            this.radius=radius;
        }
        void place(Vec3 p) { prev=pos=next=p; }
        void predict() {
            next=pos.add(pos.subtract(prev).scale(pinned?.7:.946)).add(0,.84,0);
            if (pinned) next=next.add(pos.yRot(turn).subtract(pos).subtract(shift).scale(.48));
        }
        void spring(Vec3 target,double strength) { next=next.lerp(target,strength); }
        double commit() {
            // Sweep from the previous world location, including displacement of the whole body.
            Vec3 start=pinned?pos.yRot(turn).subtract(shift):pos;
            Vec3 center=anchor.add(world(start.add(0,-floor,0)));
            Vec3 move=world(next.subtract(start));
            AABB box=AABB.ofSize(center,radius*sx/8,radius*sy/8,radius*sx/8);
            Vec3 allowed=Entity.collideBoundingBox(null,move,box,mob.level(),List.of());
            prev=pos;
            pos=start.add(local(allowed));
            if (pinned && pos.y>floor-radius) pos=new Vec3(pos.x,floor-radius,pos.z);
            double motion=pos.distanceToSqr(prev);
            if (allowed.y>move.y+1e-6) prev=prev.lerp(pos,.58);
            return motion;
        }
        Vec3 sample(float partial) { return age==0 || still>=6?pos:prev.lerp(pos,partial); }
    }

    private void follow() {
        var root=remains==null?mob:remains;
        int id=remains==null?mob.getPersistentData().getInt(RescueSync.GRIP):remains.grip();
        var helper=id==0?null:mob.level().getEntity(id);
        lastHeading=heading;
        if (!pinned) {
            // A forward fall can leave the head at the opposite end. Preserve that orientation.
            if (neck.pos.z<pelvis.pos.z) {
                axes(heading+180);
                lastHeading=heading;
                for (var p:List.of(neck,pelvis,skull)) p.place(p.pos.multiply(-1,1,-1));
                for (var chain:List.of(elbows,knees,hands,feet)) for (Point p:chain)
                    if (p!=null) p.place(p.pos.multiply(-1,1,-1));
            }
            pinned=true;
            still=0;
        }
        Vec3 delta=root.position().subtract(anchor);
        anchor=root.position();
        if (delta.lengthSqr()>4) { rest(); delta=Vec3.ZERO; }
        if (!AfterfallConfig.RAGDOLLS.get()) return;
        if (helper!=null) {
            Vec3 v=helper.position().subtract(anchor);
            if (v.horizontalDistanceSqr()>.05)
                axes(Mth.approachDegrees(heading,(float)Math.toDegrees(Math.atan2(v.x,-v.z))+(knell==null && hound==null?0:180),14));
        }
        turn=(heading-lastHeading)*Mth.DEG_TO_RAD;
        shift=local(delta);
        boolean bleeding=mob instanceof Infected z && z.injuries()!=0 || mob instanceof Knellback k && k.wounds()!=0
                || mob instanceof Pallbearer p && p.wounds()!=0 || mob instanceof CarrionHound h && h.wounds()!=0;
        if (!pooled && bleeding && age>=23
                && remains!=null && remains.level().getGameTime()-remains.look().getLong("born")<60) {
            pooled=true;
            Vec3 point=mob instanceof Infected infected ?
                    (BRAIN.destroyed(infected.injuries())?skull.pos:neck.pos.lerp(pelvis.pos,.48)) : Vec3.ZERO;
            var ground=anchor.add(world(new Vec3(point.x,0,point.z)));
            InfectedDebris.pool((net.minecraft.client.multiplayer.ClientLevel)mob.level(),ground);
        }
        if (helper==null && lift<.005 && shift.lengthSqr()<.0001 && still>=6) return;
        lift=Mth.lerp(.32F,lift,helper==null?0:1);
        if (helper!=null || shift.lengthSqr()>.0001) still=0;
        if (remains!=null && bleeding && helper!=null && (remains.onGround() || !remains.level().noCollision(remains,remains.getBoundingBox().move(0,-.06,0)))
                && (trail==null || trail.distanceToSqr(anchor)>.115)) {
            InfectedDebris.smear((net.minecraft.client.multiplayer.ClientLevel)mob.level(),anchor,heading);
            trail=anchor;
        }
        if (hound!=null) still=hound.tick(lift)<.018?still+1:0;
        else if (knell==null) step();
        else still=knell.tick(lift)<.018?still+1:0;
    }

    static void link(Point a,Point b,Vec3 offset,double length,double weight) {
        Vec3 delta=b.next.subtract(a.next).subtract(offset);
        double distance=delta.length();
        if (distance<1e-6) return;
        Vec3 correction=delta.scale((distance-length)/distance);
        a.next=a.next.add(correction.scale(weight));
        b.next=b.next.subtract(correction.scale(1-weight));
    }

    // Project two distance constraints and limit folding at the elbow or knee.
    private void chain(Point root,Vec3 offset,Point mid,Point end,double upper,double lower,boolean arm,int side) {
        if (end==null) return;
        Vec3 start=root.next.add(offset);
        Vec3 axis=end.next.subtract(start);
        double span=upper+lower;
        double min=span*(arm?.53:.78);
        if (axis.length()<min) link(root,end,offset,min,.06);
        if (axis.length()>span*.996) link(root,end,offset,span*.996,.06);
        Vec3 pole=arm?new Vec3(side,0,0):new Vec3(side*.3,-1,0);
        if (pinned) {
            // Keep knees above the shins and the elbows clear of the rib cage.
            var center=start.lerp(end.next,upper/span);
            double bend=mid.next.subtract(center).dot(pole);
            if (bend<.35) mid.next=mid.next.add(pole.scale(.35-bend));
        }
        link(root,mid,offset,upper,.045);
        link(mid,end,Vec3.ZERO,lower,.42);
    }

    private void step() {
        neck.predict(); pelvis.predict(); skull.predict();
        for (var row:List.of(hands,feet,elbows,knees)) for (var p:row) if (p!=null) p.predict();
        boolean pall=mob instanceof Pallbearer;
        if (pinned && pall) {
            neck.spring(new Vec3(0,floor-7-lift*4,8+lift),.79);
            pelvis.spring(new Vec3(0,floor-3.6,-7+lift*2),.46);
            skull.spring(new Vec3(0,floor-5.4-lift*4,14+lift),.58);
            for (int i=0;i<2;i++) {
                int s=i*2-1;
                if (hands[i]!=null) {
                    elbows[i].spring(new Vec3(s*17,floor-3-lift,-4),.28);
                    hands[i].spring(new Vec3(s*13,floor-2,-16),.14);
                }
                if (feet[i]!=null) {
                    knees[i].spring(new Vec3(s*5,floor-5,-15),.25);
                    feet[i].spring(new Vec3(s*6,floor-2,-23),.14);
                }
            }
        } else if (pinned) {
            double chest=floor-2.75-lift*5.6;
            neck.spring(new Vec3(0,chest,6+lift*1.35),.68);
            pelvis.spring(new Vec3(0,floor-2.45,-6+lift*2.55),.4);
            skull.spring(new Vec3(0,Math.min(floor-skull.radius,chest+.2),10+lift),.4);
            for (int i=0;i<2;i++) {
                int side=2*i-1;
                if (hands[i]!=null) {
                    elbows[i].spring(new Vec3(side*(armSpan+2.75),floor-2-lift*2,.8),.3);
                    hands[i].spring(new Vec3(side*(armSpan+3.25),floor-2,-3.3+i*.5),.16);
                }
                if (feet[i]!=null) {
                    knees[i].spring(new Vec3(side*3,floor-3.9,-5.5-legLength*.54),.28);
                    feet[i].spring(new Vec3(side*(3.8+i*.6),floor-2,-5.7-legLength),.13);
                }
            }
        }
        boolean npc=mob instanceof Survivor;
        for (int pass=0;pass<7;pass++) {
            link(neck,pelvis,Vec3.ZERO,pall?15.5:12,.5);
            Vec3 down=pelvis.next.subtract(neck.next).normalize();
            link(neck,skull,down.scale(pall?-4.5:-2.9),pall?2.4:1.1,.19);
            for (int i=0;i<2;i++) {
                int side=i*2-1;
                chain(neck,down.scale(2).add(side*armSpan,0,0),elbows[i],hands[i],pall?13:npc?3.66:4,pall?14:npc?4.8:5.4,true,side);
                if (feet[i]==null) continue;
                Vec3 hipOffset=new Vec3(side*(pall?3:2),0,0);
                double upper=pall?8.5:npc?8.43:6;
                chain(pelvis,hipOffset,knees[i],feet[i],upper,legLength-upper,false,side);
                double minSqr=144+legLength*legLength+12*legLength;
                if (feet[i].next.subtract(neck.next).subtract(hipOffset).lengthSqr()<minSqr)
                    link(neck,feet[i],hipOffset,Math.sqrt(minSqr),.34);
            }
        }
        double motion=neck.commit()+pelvis.commit()+skull.commit();
        for (var row:List.of(hands,feet,elbows,knees)) for (var p:row) if (p!=null) motion+=p.commit();
        still=motion<.018?still+1:0;
    }

    // The custom mesh reads the same constrained joints that collide with the world.
    Vec3 pallNeck(float t) { return neck.sample(t); }
    Vec3 pallHead(float t) { return skull.sample(t); }
    Vec3 pallHips(float t) { return pelvis.sample(t); }
    Vec3 pallJoint(int side,boolean arm,boolean distal,float t) {
        Point joint=(arm?(distal?hands:elbows):(distal?feet:knees))[side>0?1:0];
        return joint==null?null:joint.sample(t);
    }

    private static Quaternionf rotation(Vec3 axis) {
        float pitch=(float)Math.atan2(axis.z,axis.y);
        float roll=(float)-Math.atan2(axis.x,Math.hypot(axis.y,axis.z));
        return new Quaternionf().rotationX(pitch).rotateZ(roll);
    }
    private static void rotate(ModelPart part,Quaternionf q) {
        Vector3f angles=q.getEulerAnglesZYX(new Vector3f());
        part.setRotation(angles.x,angles.y,angles.z);
    }
    private static Quaternionf orient(ModelPart part,Vec3 pivot,Vec3 axis) {
        part.setPos((float)pivot.x,(float)pivot.y,(float)pivot.z);
        var q=rotation(axis);
        rotate(part,q);
        return q;
    }

    private void bend(HumanoidModel<?> model,ModelPart part,Vec3 pivot,Point mid,Point end,
                      Vec3 down,float partial,boolean arm,int side) {
        if (end==null) { orient(part,pivot,down); return; }
        Vec3 joint=mid.sample(partial);
        Quaternionf parent=orient(part,pivot,joint.subtract(pivot));
        Quaternionf hinge=parent.conjugate().mul(rotation(end.sample(partial).subtract(joint)));
        if (model instanceof InfectedModel infected) infected.bend(arm,side,hinge);
        else {
            var child=part.getChild(arm?"elbow":"knee");
            rotate(child,hinge);
            if (arm && mob instanceof Survivor)
                child.getChild("wrist").setRotation(-.12F-lift*.24F,0,(2*side-1)*.09F);
        }
    }

    <T extends LivingEntity,M extends HumanoidModel<T>> void draw(T actor,M model,ResourceLocation texture,
            List<RenderLayer<T,M>> layers,PoseStack pose,MultiBufferSource buffers,int light,float partial) {
        model.attackTime=0;
        model.riding=model.young=false;
        model.setupAnim(actor,0,0,actor.tickCount,0,0);
        Vec3 n=neck.sample(partial),hip=pelvis.sample(partial);
        Vec3 down=hip.subtract(n).normalize();
        orient(model.body,n,down);
        orient(model.head,n,n.subtract(skull.sample(partial)));
        model.hat.copyFrom(model.head);
        for (int i=0;i<2;i++) {
            int sign=2*i-1;
            bend(model,i==0?model.rightArm:model.leftArm,n.add(down.scale(2)).add(sign*armSpan,0,0),
                    elbows[i],hands[i],down,partial,true,i);
            bend(model,i==0?model.rightLeg:model.leftLeg,hip.add(sign*2,0,0),
                    knees[i],feet[i],down,partial,false,i);
        }
        if (actor instanceof Survivor) {
            model.head.getChild("eyes").visible=false;
            model.head.getChild("closed").visible=true;
        }
        if (actor instanceof AbstractClientPlayer player && model instanceof CasualtyPlayerModel skin) skin.dress(player);
        model.renderToBuffer(pose,buffers.getBuffer(model.renderType(texture)),light,OverlayTexture.NO_OVERLAY,-1);
        for (var layer:layers) if (layer instanceof HumanoidArmorLayer || layer instanceof PlateLayer)
            layer.render(pose,buffers,light,actor,0,0,partial,actor.tickCount,0,0);
    }
}
