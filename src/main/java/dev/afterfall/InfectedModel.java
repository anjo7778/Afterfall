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
            RUST = 0xc15a34, GOLD = 0xffbe5a, STEEL = 0x546470;
    private final ModelPart cube;
    private Strain type = WALKER;
    private int skull, torso, helmet;
    private float pulse, gape;
    private boolean close, near, gore;
    private int decay;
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
        gore = AfterfallConfig.GORE_DETAILS.get();
        details = injuries != 0 && gore;
        var viewer = net.minecraft.client.Minecraft.getInstance().getCameraEntity();
        close = viewer == null || viewer.distanceToSqr(entity) < 18*18;
        near = viewer == null || viewer.distanceToSqr(entity) < 9*9;
        decay = entity.getUUID().hashCode() & 3;
        leftArm.visible = !LEFT_ARM.destroyed(injuries);
        rightArm.visible = !RIGHT_ARM.destroyed(injuries);
        leftLeg.visible = !LEFT_LEG.destroyed(injuries);
        rightLeg.visible = !RIGHT_LEG.destroyed(injuries);
        float clock = age + (entity.getId() & 31) * 7;
        pulse = Mth.sin(clock * .14F);
        float twitch = Math.max(0, Mth.sin(clock * .27F) - .82F) * Math.max(0, Mth.cos(clock * .07F));
        gape = .38F + .21F*pulse + 1.5F*twitch + (entity.isAggressive() ? .68F : 0);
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
            var grip=mob.liftingMaw();
            if (grip!=null) {
                float t=grip.elapsed()+age-mob.tickCount;
                float curl=GutmawAnatomy.ease((t-13)/15), kick=Mth.sin(t*.82F)*(1-curl);
                head.z+=3*curl;
                head.xRot+=.32F*curl;
                body.z+=2*curl;
                for(int side=0;side<2;side++) {
                    var arm=side==0?rightArm:leftArm;
                    var leg=side==0?rightLeg:leftLeg;
                    float w=(side==0?1:-1)*kick;
                    arm.xRot+=1.34F*curl+.3F*w;
                    arm.z+=4*curl;
                    leg.z-=5*curl;
                    leg.xRot+=.48F*curl+.34F*w;
                    bend(false,side,new org.joml.Quaternionf().rotationX(-2.37F*curl-.48F*w));
                    bend(true,side,new org.joml.Quaternionf().rotationX(1.67F*curl+.32F*w));
                }
            }
        } else {
            float lean = switch (type) {
                case STALKER -> .62F;
                case NIGHT_HUNTER -> .48F;
                case BRUTE, OVERGROWN, BULWARK, ELDER -> .31F;
                case WALKER, SPORE_CARRIER -> .29F;
                default -> .15F;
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
        if (entity.isAlive() && !mob.crawling()) {
            float side = (decay & 1) == 0 ? 1 : -1;
            head.zRot += side * (.11F + .05F*pulse + 1.8F*twitch);
            if (type==STALKER || type==SCREAMER) head.zRot += side*.29F;
            head.xRot += .06F*Mth.cos(clock*.11F) - .74F*twitch;
            if (!entity.isAggressive()) {
                leftArm.zRot -= .14F + .055F*pulse;
                rightArm.zRot += .11F - .065F*pulse;
                leftArm.y += .66F + .23F*pulse;
                if (type==STALKER) {
                    leftArm.xRot = -.94F + .32F*step;
                    leftArm.zRot -= .39F;
                    rightArm.zRot += .43F;
                }
                rightArm.xRot -= twitch*1.9F;
            }
        }
        if (!mob.crawling()) {
            var grip=mob.liftingMaw();
            if (grip!=null) {
                float t=grip.elapsed()+age-mob.tickCount;
                if (t>=Gutmaw.UPRIGHT_TICKS-6) mob.lastClientTuck=mob.tickCount;
                liftedStanding(t);
            } else if (mob.tickCount-mob.lastClientTuck<=3) {
                liftedStanding(Gutmaw.UPRIGHT_TICKS);
            }
        }
        hat.copyFrom(head);
    }

    // Pivot the full-sized rig around the tongue at the waist. The shoulders enter first,
    // then the legs swing up behind them. Keep the existing limb masks and armor pivots.
    private void liftedStanding(float t) {
        liftedStanding(this,t,type==WALKER?.29F:.15F);
    }
    static void liftedStanding(net.minecraft.client.model.HumanoidModel<?> rig,float t,float start) {
        var head=rig.head;
        var body=rig.body;
        float tip=GutmawAnatomy.ease(t/19);
        float tuck=GutmawAnatomy.ease((t-21)/15);
        float kick=Mth.sin(t*.74F)*(1-tuck);
        float lean=Mth.lerp(tip,start,1.49F);
        float hipY=12-4.85F*tip, hipZ=3.7F*tuck;
        float shoulderY=hipY-12*Mth.cos(lean), shoulderZ=hipZ-12*Mth.sin(lean);
        body.setPos(0,shoulderY,shoulderZ);
        body.xRot=lean;
        body.yRot=body.zRot=0;
        head.setPos(0,shoulderY+.7F*tuck,shoulderZ-.6F);
        head.yRot*=1-tip;
        head.xRot=1.15F*tip+.3F*tuck;
        head.zRot=.15F*kick;
        for(int i=0;i<2;i++) {
            int side=i==0?-1:1;
            var arm=i==0?rig.rightArm:rig.leftArm;
            var leg=i==0?rig.rightLeg:rig.leftLeg;
            float swing=side*kick;
            arm.setPos(side*(5-.78F*tuck),shoulderY+1.7F*Mth.cos(lean),shoulderZ+1.7F*Mth.sin(lean));
            arm.xRot=-.92F+1.69F*tip+.68F*tuck+.34F*swing;
            arm.yRot=0;
            arm.zRot=-side*(.2F+.47F*tip)*(1-tuck);
            leg.setPos(side*2,hipY,hipZ);
            // Bring each knee toward the chest, with the shin folded behind it.
            // Finish the fold before the lower jaw starts to close.
            leg.xRot=.42F*tip+.38F*swing-2.27F*tuck;
            leg.yRot=leg.zRot=0;
            float elbow=-.65F*tip-.34F*swing-1.34F*tuck;
            float knee=.6F*tip-.53F*swing+1.92F*tuck;
            if (rig instanceof InfectedModel infected) {
                infected.bend(true,i,new org.joml.Quaternionf().rotationX(elbow));
                infected.bend(false,i,new org.joml.Quaternionf().rotationX(knee));
            } else {
                arm.getChild("elbow").setRotation(elbow,0,0);
                leg.getChild("knee").setRotation(knee,0,0);
            }
        }
    }

    static int skin(Strain type) {
        return switch (type) {
            case FRESH -> 0xae8777;
            case STALKER, NIGHT_HUNTER -> 0x686676;
            case LISTENER, THICKSKULL -> 0xc9b69e;
            case SPORE_CARRIER, OVERGROWN -> 0x939849;
            case BRUTE, CRUSTBORN -> 0x996053;
            case ELDER -> 0x536964;
            default -> 0xa3a090;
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
        boolean split=details && BRAIN.destroyed(injuries);
        if (split) {
            // Leave a broken maxilla and a single intact orbit on a lethal cranial hit.
            if (bottom>-3) d.box(flesh,0,(bottom-3)/2,0,7.6F,bottom+3,7.4F);
            d.box(flesh,-1.98F,-4.5F,0,3.64F,3,7.4F);
            d.box(0x4b101d,1.8F,-4.5F,.48F,3.9F,3,6.16F);
            d.box(BONE,.3F,-4.38F,-2.9F,.72F,2.84F,.84F);
            d.tilt(0xba3740,2.48F,-4.7F,-2.9F,2.21F,1.77F,1.21F,-.33F);
            d.tilt(0xda7777,1.76F,-5.32F,-3.17F,1.35F,1.47F,1.23F,.31F);
            d.tilt(BONE,3,-3.24F,-3.26F,1.42F,.57F,1.11F,-.47F);
            d.box(0x701124,1.5F,-2.47F,-3.86F,1.64F,2.6F,.52F);
            d.tilt(0x9c222c,2.2F,-.87F,-4.04F,.49F,3.85F,.47F,-.16F);
        } else d.box(flesh,0,(bottom+top)/2,0,7.6F,bottom-top,7.4F);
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
        face(d, flesh, split, brokenJaw);
        if (!brokenJaw) {
            maw(d, flesh);
        } else if (details) {
            d.box(WOUND,0,-2.62F,0,7,.45F,6.8F);
            for (int i=0;i<5;i++) d.box(BONE,-2.5F+i*1.21F,-2.25F,-3.41F,.77F,i%2==0?.94F:.61F,.72F);
            d.tilt(0x681327,-.33F,-1.31F,-2.2F,2.46F,2.81F,1.6F,-.18F);
            d.tilt(0xb94a59,-.18F,.54F,-2.98F,1.69F,2.68F,1.06F,.21F+pulse*.08F);
            d.tilt(0x951d30,-2.81F,-1.32F,-2.8F,.7F,3.73F,.7F,.28F);
        }
        for (int side : new int[]{-1,1}) {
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
            case LISTENER -> d.box(0xb46d46, 0,-4,-4, 6,2,1);
            case CRAWLER -> d.tilt(gore ? WOUND : INK, -1,-5,-4.12F, .6F,5,.5F,-.4F);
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
        if (!gut || !GUT.destroyed(injuries)) d.box(INK,0,10,0,8.3F,1.5F,4.3F);
        else for (int s:new int[]{-1,1}) d.tilt(INK,s*3.56F,10,0,1.48F,1.46F,4.3F,s*.43F);
        if (details) {
            for (int s:new int[]{-1,1}) {
                if ((s<0?RIGHT_ARM:LEFT_ARM).destroyed(injuries)) {
                    d.tilt(0x58121e,s*3.07F,1.91F,-2.09F,2.33F,4.05F,.55F,s*.25F);
                    d.tilt(0x9d1c31,s*2.65F,3.36F,-2.4F,.67F,5.82F,.28F,s*-.27F);
                    d.box(0xad3037,s*3.43F,4.47F,-2.26F,.52F,4.08F,.48F);
                    d.box(0x79172b,s*2.73F,7.42F,-2.16F,.58F,.84F,.37F);
                }
                if ((s<0?RIGHT_LEG:LEFT_LEG).destroyed(injuries))
                    d.tilt(0x731329,s*2.15F,11.25F,-2.13F,3.31F,1.78F,.55F,s*.21F);
            }
        }
        if (!chest && torso==0 && type!=SCREAMER && type!=RIOT_INFECTED) {
            d.tilt(INK, -1.15F,3.25F,-2.09F, 3.4F,5.4F,.37F,-.42F);
            if (close) {
                d.tilt(gore ? 0x612633 : flesh,-1.13F,3.1F,-2.26F, 2.6F,4.8F,.32F,-.42F);
                for (int i=0;i<3;i++) d.tilt(gore ? BONE : coat,-1.86F+i*.56F,1.95F+i*1.17F,
                        -2.5F,2.17F-i*.31F,.43F,.41F,-.29F);
                d.tilt(coat,2.74F,1,-2.36F,1.77F,3.67F,.77F,.72F);
                d.box(0x343240,1.9F,10,-2.28F,2,1.74F,.53F);
            }
        }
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
            case SCREAMER -> {
                if (!chest) {
                    d.box(gore ? 0x54172a : INK,0,1,-2,6,4+.7F*pulse,4);
                    if (close && !brokenJaw) for (int i=-2;i<=2;i++)
                        d.tilt(gore ? (i%2==0 ? 0x8b2033 : 0x3f1726) : INK,
                                i*1.1F,2.74F,-3.48F,.65F,5.8F-Math.abs(i)+pulse*.46F,1.12F,i*.14F);
                }
            }
            case STALKER -> d.box(coat,0,2,2,10,6,4);
            case CRAWLER -> d.box(0xe8ae55,0,6,0,8.2F,1.6F,4.3F);
            case WALKER -> { if (!chest && !gut) d.tilt(0x746450,1,6,-2.3F,1,11,.6F,.38F); }
            default -> {}
        }
        if (near && !chest && !gut && torso==0 && type!=RIOT_INFECTED && type!=FALLEN_SOLDIER) {
            int stain = gore ? 0x4c1c26 : INK;
            d.tilt(stain,-.52F,6.28F,-2.28F,1.82F,4.85F,.43F,-.27F);
            for (int i=0;i<4;i++) {
                float length=2.6F+(i+decay)%3;
                d.tilt(i==1 && gore ? 0x92252b : stain,-1.28F+i*.65F,5.52F+length/2,
                        -2.61F,.25F,length,.24F,i*.035F-.07F);
            }
            for (int i=0;i<3;i++)
                d.tilt(INK,2.5F,4.2F+i*.81F,-2.23F,2.37F-i*.24F,.29F,.36F,-.51F);
            d.tilt(coat,-3.17F,11.73F,-2.16F,1.21F,3.98F,.77F,.17F);
            d.tilt(coat,2.79F,11.9F,-2.11F,1.69F,2.6F,.72F,-.23F);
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
                else if (close && side == ((decay&1)==0 ? 1 : -1)) {
                    d.tilt(INK,0,6.7F,-1.98F,3.1F,2.3F,.35F,.16F);
                    d.box(flesh,-.3F,6.64F,-2.16F,2.2F,1.3F,.4F);
                }
            }
            d.end();
        }
    }

    private void face(Draw d, int flesh, boolean split, boolean brokenJaw) {
        if (type == LISTENER) return;
        for (int s=-1;s<=1;s+=2) {
            if (s>0 && split) continue;
            boolean hollow = type!=NIGHT_HUNTER && type!=STALKER && s==((decay&1)==0 ? -1 : 1);
            float x=s*1.83F, y=-4.35F+(s>0?.29F:0);
            d.tilt(0x342337,x,y,-3.79F,2.87F,2.36F,.48F,s*.22F);
            d.tilt(0x090812,x,y,-4.07F,2.46F,hollow?1.97F:1.72F,.28F,s*.09F);
            if (!hollow) d.eye(type==NIGHT_HUNTER ? GOLD : 0xe6ecda,x-s*.16F,y+.08F,
                    type==FRESH ? .84F : type==STALKER ? .28F : .44F);
            if (!close) continue;
            d.tilt(0x685956,x,y-1.14F,-4.09F,2.57F,.47F,.62F,s*.11F);
            d.tilt(0x514049,x+s*.47F,-3.05F,-3.95F,1.52F,.52F,.4F,-s*.41F);
            if (near && !split && !BRAIN.hurt(injuries)) {
                int hair=type==STALKER ? 0x241d29 : 0x372d30;
                float len=hollow ? 3.46F : 1.89F;
                if (helmet==0 && skull==0 && type!=FRESH) {
                    d.tilt(hair,s*2.48F,-7.58F,-.15F,2.93F,1.48F,7.79F,s*.11F);
                    d.box(hair,s*3.78F,-6.27F,.54F,.81F,3.92F,6.71F);
                    d.tilt(hair,s*3.29F,-7.35F+len*.5F,-4.29F,.71F,len+.42F,.48F,s*.08F);
                    d.tilt(0x51413c,s*2.62F,-6.85F,-4.13F,.41F,2.47F,.46F,-s*.16F);
                }
                d.tilt(0x635555,s*1.13F,-6.42F,-3.89F,.18F,2.78F,.29F,s*.38F);
                d.tilt(0x49353f,s*1.55F,-6.78F,-3.86F,.87F,.26F,.33F,-s*.47F);
                if (!brokenJaw) {
                    d.tilt(gore ? 0x431124 : INK,x+s*.31F,-2.93F,-4.43F,.35F,2.38F,.26F,-s*.14F);
                    d.tilt(gore ? 0x78202b : INK,x+s*.89F,-2.09F,-4.31F,.24F,len,.26F,-s*.18F);
                }
            }
            if (!brokenJaw && (s>0 || decay==2))
                d.tilt(gore ? 0x592030 : INK,x+s*.78F,-2.07F,-3.98F,.49F,2.23F,.39F,-s*.18F);
            if (!split && !BRAIN.hurt(injuries) && s==((decay&2)==0 ? -1 : 1)) {
                d.tilt(0x584c50,x,-6.32F,-3.78F,1.03F,1.81F,.42F,.62F);
                d.tilt(gore ? 0x662939 : INK,x+.27F,-5.95F,-4,.45F,1.87F,.33F,.54F);
                d.box(0x504349,s*3.78F,-5.4F,-1.47F,.4F,2.8F,1.56F);
            }
        }
        if (!split && close) {
            d.box(flesh,0,-4.12F,-4,.82F,1.44F,.89F);
            d.box(INK,0,-3.25F,-4.23F,1.03F,.75F,.55F);
        }
    }

    private void maw(Draw d, int flesh) {
        boolean scream = type==SCREAMER;
        float width = type==BRUTE ? 6.45F : scream ? 5.35F : type==STALKER ? 5.88F : 4.14F;
        float opening = scream ? 4.86F+gape : type==STALKER ? 1.35F+gape : 2.28F+gape;
        float jaw = -2.58F+opening;
        d.box(gore ? 0x602134 : INK,0,jaw-opening/2,-3.86F,width+.56F,opening+.42F,.68F);
        d.box(0x180f1a,0,jaw-opening/2,-4.25F,width,opening,.48F);
        d.tilt(flesh,.16F,jaw+.21F,-3.54F,width+.81F,.88F,2.06F,.17F);
        if (!close) {
            d.box(BONE,-.37F,-2.32F,-4.58F,width*.69F,.48F,.25F);
            return;
        }
        if (gore) d.tilt(0x942e42,0,jaw-.47F,-4.56F,width*.75F,.87F,.27F,.17F);
        for (int i=-4;i<=4;i++) {
            float x = i*width*.106F;
            float len = (i%2==0 ? .65F : 1.02F) + (scream ? .54F : 0);
            if (i!=decay-2) d.tilt(BONE,x,-2.74F+len/2,-4.66F,width*.076F,
                    len,.51F,i*.068F);
            if (i!=0 && i!=1-decay) d.tilt(0xc5ad86,x,jaw-.26F+x*.16F,-4.74F,width*.071F,
                    i==2?1.22F:.71F,.48F,-i*.07F);
        }
        if (near && gore) {
            for (int s=-1;s<=1;s+=2) {
                d.tilt(0x791f31,s*width*.46F,jaw-opening/2,-4.78F,.34F,opening+.74F,.33F,-s*.14F);
                d.tilt(0xb84445,s*width*.39F,jaw-opening/2,-4.89F,.14F,opening,.18F,s*.11F);
            }
            d.tilt(0x752436,-1.41F,jaw+.53F,-4.71F,.46F,2.63F,.33F,.09F);
            d.tilt(0x55121e,.6F,jaw+.81F,-4.72F,.28F,2.16F,.36F,-.08F);
            if (scream) {
                d.tilt(0x591927,.15F,jaw-1.27F,-4.66F,1.65F,2.18F,.73F,-.24F);
                d.tilt(0x972c38,-.49F,jaw+.25F,-5.22F,1.28F,2.56F,.66F,.46F);
                d.tilt(0x772533,-1.22F,jaw+2,-5.39F,.87F,1.65F,.58F,.16F);
            }
        }
    }

    private void arm(Draw d, int coat, int flesh, int shell, float width, InfectedAnatomy.Part arm) {
        d.box(coat,0,1,0,width,6,width);
        if (type == BULWARK && torso > 0) d.box(shell,0,1,0,7,7,7);
        d.hinge(arm==RIGHT_ARM?0:1,4);
        d.box(flesh,0,7,0,width-.3F,6,width-.3F);
        if (type == BRUTE) d.box(flesh,0,8,0,6.6F,6,6.5F);
        if (type == NIGHT_HUNTER || type == STALKER)
            for (int i=-1;i<=1;i++) {
                d.tilt(BONE,i*1.1F,11,-1,.53F,3.24F,.75F,-i*.15F);
                d.tilt(INK,i*1.39F,13.11F,-1.12F,.36F,1.41F,.54F,i*.19F);
            }
        else if (close) {
            for (int i=-1;i<=1;i++) d.tilt(flesh,i*width*.257F,10.55F,-.68F,
                    width*.201F,i==0?2.26F:1.72F,1.36F,-i*.14F);
        }
        if (close) {
            d.tilt(coat,.09F,4.19F,0,width+.13F,1.33F,width+.12F,arm==RIGHT_ARM?.19F:-.23F);
            d.box(0x514349,0,8.85F,0,width-.17F,.66F,width-.17F);
            if (near) {
                d.tilt(0x58474c,-.49F,7,-width*.47F,.49F,4.24F,.42F,-.38F);
                d.tilt(coat,width*.26F,4.67F,-width*.49F,.94F,3.7F,.63F,.18F);
                d.tilt(gore ? 0x612231 : INK,-.42F,6.02F,-width*.52F,2.45F,.58F,.4F,-.45F);
                d.tilt(gore ? 0x782333 : INK,-.22F,6.89F,-width*.52F,2.25F,.38F,.4F,-.48F);
            }
        }
        if (type == FRESH && gore) d.box(WOUND,0,5,0,4,1.3F,4);
        if (details && arm.hurt(injuries)) d.tilt(WOUND,0,4,-width/2,3,1,.55F,-.32F);
    }

    private void stump(Draw d, int cloth, float width, float y) {
        d.box(cloth,0,y,0,width,2.5F,width);
        if (!details) return;
        d.box(0x5c202c,0,y+1.48F,0,width-.24F,.55F,width-.24F);
        d.box(0xb24139,.35F,y+1.93F,-.5F,width*.62F,.6F,width*.54F);
        d.tilt(BONE,-.55F,y+2.86F,.2F,1.12F,2.74F,1.15F,.16F);
        d.box(0xb99a76,-.79F,y+4.08F,.2F,.78F,.62F,.85F);
        for (int i=0;i<5;i++) {
            float angle=i*1.257F, x=Mth.sin(angle)*width*.34F, z=Mth.cos(angle)*width*.34F;
            float len=1.48F+(i%3)*.78F;
            d.tilt(i%2==0?0x71142a:0x9b2933,x,y+1.19F+len*.47F,z,.96F,len,1.1F,x*.16F);
            if (i==2 || i==4) d.tilt(0xb73d43,x,y+1.88F+len,z,.4F,2.32F,.5F,-x*.15F);
        }
        d.box(0x671227,.67F,y+.19F,-width*.51F,1.38F,2.21F,.28F);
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
            for (int s:new int[]{-1,1}) {
                d.tilt(0x631027,s*3.04F,3.28F,-2.08F,.79F,5.57F,.55F,s*-.09F);
                d.tilt(0xaf3037,s*3.17F,6.04F,-2.23F,.52F,2.34F,.34F,s*.23F);
                if (!(s<0?RIGHT_LUNG:LEFT_LUNG).destroyed(injuries)) continue;
                d.tilt(0x942239,s*1.82F,4.61F,-2.57F,1.53F,2.58F,1.36F,s*.36F);
                d.tilt(BONE,s*2.5F,3.4F,-2.76F,2.12F,.45F,.62F,s*.36F);
                d.box(0x741227,s*1.33F,6.68F,-2.8F,.58F,3.43F,.7F);
            }
        }
        if (!gut) d.box(coat,0,9,-1.25F,width-1.92F,6,1.5F);
        else {
            d.box(0x4b1b26,0,9,-.8F,width-1.9F,6,.75F);
            if (GUT.destroyed(injuries)) {
                for (int i=0;i<3;i++) {
                    float x=-2.25F+1.64F*i, length=i==1?6.15F:3.62F+i*.47F, z=-2.63F-.51F*i;
                    d.box(0x65111e,x+.41F,9.62F,-2.3F,1.76F,4.27F,1.3F);
                    d.tilt(0x781125,x+.38F,13.55F,-2.46F,.58F,i==1?6.73F:3.61F,.49F,-.09F);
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
        void eye(int rgb,float x,float y,float size) {
            pose.pushPose();
            pose.translate(x/16,y/16,-4.33F/16);
            pose.scale(size,size*1.26F,.24F);
            cube.render(pose,buffer,0xf000f0,overlay,FastColor.ARGB32.multiply(color,0xff000000 | rgb));
            pose.popPose();
        }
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
