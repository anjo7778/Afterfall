package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.model.ZombieModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ArmorItem;
import static dev.afterfall.Strain.*;

/** Reuses the humanoid joint rig so held items and worn armor follow each custom silhouette. */
final class InfectedModel extends ZombieModel<Zombie> {
    private static final int INK = 0x24212a, BONE = 0xe3cd9e, WOUND = 0x982f35,
            RUST = 0xc15a34, GOLD = 0xffbe5a, SAGE = 0x879273, STEEL = 0x546470;
    private final ModelPart cube;
    private Strain type = WALKER;
    private int skull, torso, helmet;
    private float pulse;

    InfectedModel(ModelPart rig) {
        super(rig);
        MeshDefinition mesh = new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("unit", CubeListBuilder.create().texOffs(0, 0)
                .addBox(-.5F, -.5F, -.5F, 1, 1, 1), PartPose.ZERO);
        cube = LayerDefinition.create(mesh, 4, 4).bakeRoot().getChild("unit");
    }

    @Override public void setupAnim(Zombie entity, float swing, float amount, float age, float yaw, float pitch) {
        head.resetPose();
        body.resetPose();
        leftArm.resetPose();
        rightArm.resetPose();
        leftLeg.resetPose();
        rightLeg.resetPose();
        super.setupAnim(entity, swing, amount, age, yaw, pitch);
        Infected mob = (Infected) entity;
        type = mob.strain();
        pulse = Mth.sin(age * .14F);
        skull = Protection.stage(mob.shell(), type.shell).ordinal();
        torso = Protection.stage(mob.plate(), type.shell).ordinal();
        var cap = mob.getItemBySlot(EquipmentSlot.HEAD);
        helmet = cap.getItem() instanceof ArmorItem && cap.isDamageableItem()
                ? Protection.stage(cap.getMaxDamage() - cap.getDamageValue(), cap.getMaxDamage()).ordinal() : 0;
        float step = Mth.sin(swing * .8F) * amount;
        if (type == CRAWLER) {
            // Shoulder, hip and ankle pivots follow the ground. Hands alternate pulling the body.
            body.setPos(0, 18.5F, -5);
            body.xRot = 1.33F;
            head.setPos(0, 18.6F + .45F * step, -7);
            head.xRot *= .4F;
            leftLeg.setPos(2, 21, 6);
            rightLeg.setPos(-2, 21, 6);
            leftLeg.xRot = 1.5F + step * .09F;
            rightLeg.xRot = 1.5F - step * .09F;
            leftArm.setPos(5, 19, -4 + step * 3);
            rightArm.setPos(-5, 19, -4 - step * 3);
            leftArm.xRot = -1.28F + step * .09F;
            rightArm.xRot = -1.28F - step * .09F;
            leftArm.yRot = -.32F;
            rightArm.yRot = .32F;
        } else {
            float lean = switch (type) {
                case STALKER -> .62F;
                case NIGHT_HUNTER -> .48F;
                case BRUTE, OVERGROWN, BULWARK, ELDER -> .31F;
                case WALKER, SPORE_CARRIER -> .21F;
                default -> .07F;
            };
            float shoulder = -12 * Mth.sin(lean);
            float drop = 12 * (1 - Mth.cos(lean));
            body.xRot += lean;
            body.y += drop;
            body.z += shoulder;
            head.y += drop;
            head.z += shoulder - .6F;
            leftArm.z += shoulder;
            rightArm.z += shoulder;
            leftArm.y += drop;
            rightArm.y += drop;
            if (type.heavy()) { leftArm.x += 1.7F; rightArm.x -= 1.7F; }
            if (!entity.isAggressive()) {
                leftArm.xRot = -.33F + .48F * step;
                rightArm.xRot = -.48F - .48F * step;
                if (type == WALKER) { rightArm.xRot = -1.15F; head.zRot = .22F; }
                if (type == LISTENER) head.zRot = .38F * pulse;
                if (type == SCREAMER) head.xRot -= .35F + .08F * pulse;
                if (type == NIGHT_HUNTER) { leftArm.zRot = -.55F; rightArm.zRot = .55F; }
            }
        }
        hat.copyFrom(head);
    }

    @Override public void renderToBuffer(PoseStack pose, VertexConsumer buffer, int light, int overlay, int color) {
        Draw d = new Draw(pose, buffer, light, overlay, color);
        int flesh = switch (type) {
            case FRESH -> 0xc3977b;
            case STALKER, NIGHT_HUNTER -> 0x5e6172;
            case LISTENER, THICKSKULL -> 0xc9b69e;
            case SPORE_CARRIER, OVERGROWN -> 0x939849;
            case BRUTE, CRUSTBORN -> 0x996053;
            case ELDER -> 0x536964;
            default -> SAGE;
        };
        int coat = switch (type) {
            case FRESH -> 0xc3b293;
            case FALLEN_SOLDIER -> 0x545e40;
            case RIOT_INFECTED, NIGHT_HUNTER -> 0x28364a;
            case STALKER -> 0x473749;
            case CRAWLER -> 0x935333;
            case BRUTE, SCREAMER -> 0x653340;
            case LISTENER -> 0x856d4e;
            case OVERGROWN, SPORE_CARRIER -> 0x455738;
            case ELDER, BULWARK -> 0x28383b;
            default -> 0x425760;
        };
        int shell = switch (type) {
            case THICKSKULL -> BONE;
            case CRUSTBORN -> RUST;
            case OVERGROWN -> 0x748936;
            case ELDER -> 0x417675;
            default -> STEEL;
        };
        d.start(head);
        d.box(flesh, 0,-4,0, 7.6F,7.6F,7.4F);
        d.box(INK, 0,-3.9F,-3.76F, 6.6F,1.65F,.4F);
        d.box(WOUND, 0,-1.6F,-3.7F, 4.7F,1.3F,.6F);
        d.box(BONE, -.6F,-1.95F,-4.05F, 2.8F,.55F,.3F);
        for (int side : new int[]{-1,1}) {
            if (type != LISTENER) d.box(type == NIGHT_HUNTER ? GOLD : 0xf1dfb1,
                    side*1.9F,-4,-4, 1.35F,.68F,.35F);
            if (type == LISTENER) {
                d.tilt(RUST, side*3.2F,-4.7F,-2, 2.3F,6,5, side*.45F);
                d.tilt(BONE, side*4.8F,-5,-2, 1,5,4, side*.51F);
            }
            if (type == NIGHT_HUNTER) d.tilt(INK, side*3.2F,-7,0, 2,5,4, side*.32F);
            if (type == STALKER) d.box(coat, side*3.9F,-4,1, 1,8,7);
            if (type == ELDER && skull > 0) d.tilt(0x87c5aa, side*4,-8,1, 1.5F,6,2, side*.5F);
        }
        switch (type) {
            case STALKER -> d.box(coat, 0,-8,0, 9,1.6F,9);
            case FRESH -> d.box(0x412b28, 0,-7.3F,.3F, 8,2,7.7F);
            case SCREAMER -> {
                d.box(INK, 0,-.6F,-3.8F, 4.8F,4+.6F*pulse,1);
                d.box(WOUND, 0,1.4F+.4F*pulse,-4, 5.2F,1,2);
            }
            case LISTENER -> d.box(0xb46d46, 0,-4,-4, 6,2,1);
            case BRUTE -> d.box(flesh, 0,-.4F,-2.8F, 8,2,3.2F);
            case CRAWLER -> d.tilt(WOUND, -1,-5,-3.9F, 1,5,.5F,-.4F);
            default -> {}
        }
        if (skull > 0) {
            for (int i = 0; i < skull; i++)
                d.tilt(shell, (i-1)*2.8F,-7.2F,-.6F, 2.65F,3.6F,8.4F,(i-1)*.09F);
            if (type == CRUSTBORN) d.tilt(RUST, -3,-3.6F,-4, 3,5,1.8F,-.2F);
        }
        if (helmet > 0) {
            for (int i = 0; i < helmet; i++) d.box(STEEL, (i-1)*3.2F,-8.8F,0, 3,1,9.5F);
            if (helmet < 3) d.tilt(INK, -2,-7,-5.12F, .45F,4,.25F,-.36F);
            if (type == RIOT_INFECTED && helmet > 1) {
                d.box(INK, 0,-3.3F,-5.2F, 9.6F,4,.65F);
                d.box(0x77969a, 0,-4.1F,-5.6F, 8.6F,.85F,.3F);
            }
        }
        d.end();
        d.start(body);
        d.box(coat, 0,6,0, type.heavy()?10:8,12,4);
        d.box(INK, 0,10,0, 8.3F,1.5F,4.3F);
        d.tilt(WOUND, -1.5F,4,-2.1F, 1.4F,5,.4F,-.53F);
        for (int i = 0; i < torso; i++) d.box(shell,0,2+i*3.5F,0, 12-i,3.2F,7-i*.5F);
        switch (type) {
            case SPORE_CARRIER, OVERGROWN -> {
                for (int i = 0; i < 6; i++) {
                    float x = i%2==0 ? -3 : 3;
                    float y = (i/2)*3.5F;
                    d.box(BONE,x,y,3.5F,2,3,3);
                    d.tilt(type == OVERGROWN ? shell : RUST,x,y-1,5,5,2,5,x*.14F);
                    d.box(GOLD,x,y-2,5,2,1,2);
                }
            }
            case FALLEN_SOLDIER -> {
                d.tilt(0x99835a,0,5,-3.5F,2,13,1,-.55F);
                for (int i=-1;i<=1;i++) d.box(coat,i*3,9,-3,2.6F,3,2);
            }
            case RIOT_INFECTED -> d.box(STEEL,0,5,-3,9,8,2);
            case SCREAMER -> d.box(WOUND,0,1,-2,6,4+.7F*pulse,4);
            case STALKER -> d.box(coat,0,2,2,10,6,4);
            case CRAWLER -> d.box(0xe8ae55,0,6,0,8.2F,1.6F,4.3F);
            case WALKER -> d.tilt(0x746450,1,6,-2.3F,1,11,.6F,.38F);
            default -> {}
        }
        d.end();
        for (int side : new int[]{-1,1}) {
            d.start(side < 0 ? rightArm : leftArm);
            float width = type.heavy() ? 5.8F : type == STALKER ? 3 : 3.9F;
            d.box(coat,0,1,0,width,6,width);
            d.box(flesh,0,7,0,width-.3F,6,width-.3F);
            if (type == BRUTE) d.box(flesh,0,8,0,6.6F,6,6.5F);
            if (type == BULWARK && torso > 0) d.box(shell,0,1,0,7,7,7);
            if (type == NIGHT_HUNTER || type == STALKER)
                for (int i=-1;i<=1;i++) d.box(BONE,i*1.1F,11,-1,.6F,3,.75F);
            if (type == FRESH) d.box(WOUND,0,5,0,4,1.3F,4);
            d.end();
            d.start(side < 0 ? rightLeg : leftLeg);
            d.box(0x353841,0,5,0,3.85F,10,3.9F);
            d.box(INK,0,10.5F,-.4F,4,3,4.8F);
            if (type == RIOT_INFECTED || type == FALLEN_SOLDIER)
                d.box(STEEL,0,6,-2,3.3F,3,1.5F);
            d.end();
        }
    }

    private final class Draw {
        final PoseStack pose;
        final VertexConsumer buffer;
        final int light, overlay, color;
        Draw(PoseStack pose, VertexConsumer buffer, int light, int overlay, int color) {
            this.pose = pose;
            this.buffer = buffer;
            this.light = light;
            this.overlay = overlay;
            this.color = color;
        }
        void start(ModelPart joint) { pose.pushPose(); joint.translateAndRotate(pose); }
        void end() { pose.popPose(); }
        void box(int rgb, float x, float y, float z, float w, float h, float depth) {
            tilt(rgb,x,y,z,w,h,depth,0);
        }
        void tilt(int rgb, float x, float y, float z, float w, float h, float depth, float angle) {
            pose.pushPose();
            pose.translate(x/16F,y/16F,z/16F);
            if (angle != 0) pose.mulPose(Axis.ZP.rotation(angle));
            pose.scale(w,h,depth);
            cube.render(pose,buffer,light,overlay,FastColor.ARGB32.multiply(color,0xff000000 | rgb));
            pose.popPose();
        }
    }
}
