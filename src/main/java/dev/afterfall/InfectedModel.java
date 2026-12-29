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
import static dev.afterfall.InfectedAnatomy.Part.*;

/** Reuses the humanoid joint rig so held items and worn armor follow each custom silhouette. */
final class InfectedModel extends ZombieModel<Zombie> {
    private static final int INK = 0x24212a, BONE = 0xe3cd9e, WOUND = 0x982f35,
            RUST = 0xc15a34, GOLD = 0xffbe5a, SAGE = 0x879273, STEEL = 0x546470;
    private final ModelPart cube;
    private Strain type = WALKER;
    private int skull, torso, helmet;
    private float pulse;
    private int injuries;
    private boolean details;
    private final org.joml.Quaternionf[] joints=new org.joml.Quaternionf[4];
    void bend(boolean arm,int side,org.joml.Quaternionf angle) { joints[(arm?0:2)+side]=angle; }

    InfectedModel(ModelPart rig) {
        super(rig);
        MeshDefinition mesh = new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("unit", CubeListBuilder.create().texOffs(0, 0)
                .addBox(-.5F, -.5F, -.5F, 1, 1, 1), PartPose.ZERO);
        cube = LayerDefinition.create(mesh, 4, 4).bakeRoot().getChild("unit");
    }

    @Override public void setupAnim(Zombie entity, float swing, float amount, float age, float yaw, float pitch) {
        java.util.Arrays.fill(joints,null);
        head.resetPose();
        body.resetPose();
        leftArm.resetPose();
        rightArm.resetPose();
        leftLeg.resetPose();
        rightLeg.resetPose();
        super.setupAnim(entity, swing, amount, age, yaw, pitch);
        Infected mob = (Infected) entity;
        type = mob.strain();
        injuries = mob.injuries();
        details = injuries != 0 && AfterfallConfig.GORE_DETAILS.get();
        leftArm.visible = !LEFT_ARM.destroyed(injuries);
        rightArm.visible = !RIGHT_ARM.destroyed(injuries);
        leftLeg.visible = !LEFT_LEG.destroyed(injuries);
        rightLeg.visible = !RIGHT_LEG.destroyed(injuries);
        pulse = Mth.sin(age * .14F);
        skull = Protection.stage(mob.shell(), type.shell).ordinal();
        torso = Protection.stage(mob.plate(), type.shell).ordinal();
        var cap = mob.getItemBySlot(EquipmentSlot.HEAD);
        helmet = cap.getItem() instanceof ArmorItem && cap.isDamageableItem()
                ? Protection.stage(cap.getMaxDamage() - cap.getDamageValue(), cap.getMaxDamage()).ordinal() : 0;
        float step = Mth.sin(swing * .8F) * amount;
        if (mob.crawling()) {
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

    static int skin(Strain type) {
        return switch (type) {
            case FRESH -> 0xc3977b;
            case STALKER, NIGHT_HUNTER -> 0x5e6172;
            case LISTENER, THICKSKULL -> 0xc9b69e;
            case SPORE_CARRIER, OVERGROWN -> 0x939849;
            case BRUTE, CRUSTBORN -> 0x996053;
            case ELDER -> 0x536964;
            default -> SAGE;
        };
    }

    static int coat(Strain type) {
        return switch (type) {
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
    }

    @Override public void renderToBuffer(PoseStack pose, VertexConsumer buffer, int light, int overlay, int color) {
        Draw d = new Draw(pose, buffer, light, overlay, color);
        int flesh = skin(type), coat = coat(type);
        int shell = switch (type) {
            case THICKSKULL -> BONE;
            case CRUSTBORN -> RUST;
            case OVERGROWN -> 0x748936;
            case ELDER -> 0x417675;
            default -> STEEL;
        };
        d.start(head);
        boolean brokenJaw = JAW.destroyed(injuries);
        if (brokenJaw) {
            d.box(flesh,0,-1.2F,1.05F,3.6F,4.3F,3.3F);
            if (details) d.box(0x6a2533,0,-1.35F,-.67F,2.5F,3.35F,.5F);
        }
        float bottom = brokenJaw ? -2.7F : -.2F;
        float top = details && BRAIN.hurt(injuries) ? -6F : -7.8F;
        d.box(flesh, 0,(bottom+top)/2,0, 7.6F,bottom-top,7.4F);
        if (details && BRAIN.hurt(injuries)) {
            d.box(BONE,0,-6.1F,0,7.3F,.45F,7.35F);
            if (BRAIN.destroyed(injuries)) {
                d.box(0x401627,0,-6.38F,0,6.7F,.35F,6.8F);
                d.box(flesh,-1.6F,-6.76F,2.42F,4.3F,1.46F,2.52F);
                d.tilt(BONE,.62F,-6.77F,2.46F,1.2F,1.4F,.66F,-.59F);
                d.box(0x892433,2,-6.66F,-.32F,2.2F,.56F,3.4F);
            } else d.box(flesh,0,-6.9F,1.5F,7.5F,1.8F,4.4F);
            d.box(flesh,-2.95F,-6.9F,-2,1.7F,1.8F,3.35F);
            for (int i=0;i<(BRAIN.destroyed(injuries)?2:4);i++)
                d.box(i%2==0 ? 0x9b3945 : 0xdf7a76,-1.3F+1.22F*i,-6.77F,-2,1.17F,1.3F+(i%2)*.4F,2.8F);
        }
        d.box(INK, 0,-3.9F,-3.76F, 6.6F,1.65F,.4F);
        if (!brokenJaw) {
            d.box(WOUND, 0,-1.6F,-3.7F, 4.7F,1.3F,.6F);
            d.box(BONE, -.6F,-1.95F,-4.05F, 2.8F,.55F,.3F);
        } else if (details) {
            d.box(WOUND,0,-2.62F,0,7,.45F,6.8F);
            d.box(BONE,1,-2.44F,-3,2.7F,.7F,.65F);
        }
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
                if (brokenJaw) break;
                d.box(INK, 0,-.6F,-3.8F, 4.8F,4+.6F*pulse,1);
                d.box(WOUND, 0,1.4F+.4F*pulse,-4, 5.2F,1,2);
            }
            case LISTENER -> d.box(0xb46d46, 0,-4,-4, 6,2,1);
            case BRUTE -> { if (!brokenJaw) d.box(flesh, 0,-.4F,-2.8F, 8,2,3.2F); }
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
        boolean chest = details && (LEFT_LUNG.hurt(injuries) || RIGHT_LUNG.hurt(injuries) || HEART.hurt(injuries));
        boolean gut = details && GUT.hurt(injuries);
        boolean spine = details && SPINE.hurt(injuries);
        if (chest || gut || spine) cavity(d, coat, chest, gut, spine);
        else d.box(coat, 0,6,0, type.heavy()?10:8,12,4);
        d.box(INK, 0,10,0, 8.3F,1.5F,4.3F);
        if (!chest) d.tilt(WOUND, -1.5F,4,-2.1F, 1.4F,5,.4F,-.53F);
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
                if (!chest) d.tilt(0x99835a,0,5,-3.5F,2,13,1,-.55F);
                for (int i=-1;i<=1;i++) d.box(coat,i*3,9,-3,2.6F,3,2);
            }
            case RIOT_INFECTED -> { if (!chest) d.box(STEEL,0,5,-3,9,8,2); }
            case SCREAMER -> { if (!chest) d.box(WOUND,0,1,-2,6,4+.7F*pulse,4); }
            case STALKER -> d.box(coat,0,2,2,10,6,4);
            case CRAWLER -> d.box(0xe8ae55,0,6,0,8.2F,1.6F,4.3F);
            case WALKER -> { if (!chest && !gut) d.tilt(0x746450,1,6,-2.3F,1,11,.6F,.38F); }
            default -> {}
        }
        d.end();
        for (int side : new int[]{-1,1}) {
            var arm = side < 0 ? RIGHT_ARM : LEFT_ARM;
            ModelPart joint = side < 0 ? rightArm : leftArm;
            d.start(joint);
            float width = type.heavy() ? 5.8F : type == STALKER ? 3 : 3.9F;
            if (arm.destroyed(injuries)) stump(d, coat, width, -1);
            else arm(d, coat, flesh, shell, width, arm);
            d.end();
            d.start(side < 0 ? rightLeg : leftLeg);
            var leg = side < 0 ? RIGHT_LEG : LEFT_LEG;
            if (leg.destroyed(injuries)) stump(d, 0x353841, 3.85F, 1.25F);
            else {
                d.box(0x353841,0,3,0,3.85F,6,3.9F);
                if (details && leg.hurt(injuries)) d.tilt(WOUND,0,4,-2,3.1F,1,.5F,.32F);
                d.hinge(side<0?2:3,6);
                d.box(0x353841,0,8,0,3.85F,4,3.9F);
                d.box(INK,0,10.5F,-.4F,4,3,4.8F);
                if (type == RIOT_INFECTED || type == FALLEN_SOLDIER)
                    d.box(STEEL,0,6,-2,3.3F,3,1.5F);
            }
            d.end();
        }
    }

    private void arm(Draw d, int coat, int flesh, int shell, float width, InfectedAnatomy.Part arm) {
        d.box(coat,0,1,0,width,6,width);
        if (type == BULWARK && torso > 0) d.box(shell,0,1,0,7,7,7);
        d.hinge(arm==RIGHT_ARM?0:1,4);
        d.box(flesh,0,7,0,width-.3F,6,width-.3F);
        if (type == BRUTE) d.box(flesh,0,8,0,6.6F,6,6.5F);
        if (type == NIGHT_HUNTER || type == STALKER)
            for (int i=-1;i<=1;i++) d.box(BONE,i*1.1F,11,-1,.6F,3,.75F);
        if (type == FRESH) d.box(WOUND,0,5,0,4,1.3F,4);
        if (details && arm.hurt(injuries)) d.tilt(WOUND,0,4,-width/2,3,1,.55F,-.32F);
    }

    private void stump(Draw d, int cloth, float width, float y) {
        d.box(cloth,0,y,0,width,2.5F,width);
        if (!details) return;
        d.box(0x5c202c,0,y+1.48F,0,width-.24F,.55F,width-.24F);
        d.box(0xb24139,.35F,y+1.93F,-.5F,width*.62F,.6F,width*.54F);
        d.box(BONE,-.55F,y+2.3F,.2F,1.05F,1.6F,1.1F);
    }

    // Build recessed tissue in the moving torso, opening only the injured face.
    private void cavity(Draw d, int coat, boolean chest, boolean gut, boolean spine) {
        float width = type.heavy() ? 10 : 8;
        d.box(coat,0,6,0,width,12,1);
        d.box(coat,0,6,1.25F,width,12,1.5F);
        if (spine) {
            d.box(0x4c1721,0,5.5F,2.04F,2.7F,9,.35F);
            for (int i=0;i<7;i++) {
                if (i==3 && SPINE.destroyed(injuries)) continue;
                d.box(BONE,.17F*(i%2),2+i*1.15F,2.4F,1.45F,.86F,.6F);
            }
        }
        for (int side : new int[]{-1,1})
            d.box(coat,side*(width/2-.48F),6,-1.25F,.96F,12,1.5F);
        if (!chest) d.box(coat,0,3,-1.25F,width-1.92F,6,1.5F);
        else {
            d.box(0x401b28,0,3,-.69F,width-1.9F,6,.45F);
            d.box(coat,0,.5F,-1.45F,width,1,1.35F);
            for (int side : new int[]{-1,1}) {
                var lung = side > 0 ? LEFT_LUNG : RIGHT_LUNG;
                int shade = lung.destroyed(injuries) ? 0x702331 : 0xbc5b63;
                float h = lung.destroyed(injuries) ? 2.3F : 4.1F + pulse*.16F;
                d.box(shade,side*1.58F,3.45F,-1.2F,2.35F,h,.84F);
                d.tilt(0x722535,side*1.63F,3.55F,-1.66F,.34F,h*.76F,.22F,side*.34F);
                if (lung.destroyed(injuries)) {
                    d.tilt(BONE,side*2.84F,4.4F,-2.14F,1.3F,.41F,.62F,side*.76F);
                    d.tilt(0x691925,side*1.27F,4.18F,-1.64F,.75F,2.24F,.61F,side*-.26F);
                }
                int ribs = lung.hurt(injuries) ? 2 : 3;
                for (int i=0;i<ribs;i++)
                    d.tilt(BONE,side*2.37F,1.8F+i*1.48F,-1.89F,1.95F,.45F,.49F,side*.13F);
            }
            d.tilt(HEART.destroyed(injuries) ? 0x65182b : 0xaa2635,.28F,4.53F,-1.93F,1.95F,2.42F,1,.32F);
            if (HEART.destroyed(injuries)) {
                d.tilt(0x351321,.35F,4.48F,-2.49F,1.37F,1.23F,.28F,-.31F);
                d.tilt(0xa03641,-.3F,5.2F,-2.55F,.53F,2.16F,.44F,.27F);
            } else d.box(0xe15c53,.51F,3.43F,-2.05F,.65F,1.17F,.62F);
            d.box(BONE,0,1.71F,-1.8F,.74F,1.56F,.63F);
        }
        if (!gut) d.box(coat,0,9,-1.25F,width-1.92F,6,1.5F);
        else {
            d.box(0x4b1b26,0,9,-.8F,width-1.9F,6,.75F);
            if (GUT.destroyed(injuries)) {
                for (int i=0;i<3;i++) {
                    float x=-1.8F+1.48F*i, length=i==1?4.36F:2.8F, z=-2.32F-.43F*i;
                    d.tilt(0x912e3e,x,9.4F+length/2,z,.73F,length,.86F,.09F);
                    d.tilt(0xc65d59,x+1.2F,9.4F+length/2,z,.81F,length,.91F,-.12F);
                    d.box(0xb84e58,x+.6F,9.4F+length,z,2.1F,.84F,.9F);
                }
            }
            for (int i=0;i<4;i++) {
                float side = i%2 == 0 ? 1 : -1;
                d.tilt(i%2==0 ? 0xbe7168 : 0x9d4552,side*.26F,6.53F+i*.86F,-1.54F,4.5F,.72F,.91F,side*.08F);
                d.box(0xaf5551,side*2.34F,6.98F+i*.86F,-1.55F,.91F,1.27F,.88F);
            }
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
        void hinge(int index,int pivot) {
            if (joints[index]==null) return;
            pose.translate(0,pivot/16F,0);
            pose.mulPose(joints[index]);
            pose.translate(0,-pivot/16F,0);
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
