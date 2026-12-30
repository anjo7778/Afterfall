package dev.afterfall;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import static dev.afterfall.GutmawAnatomy.*;

@GameTestHolder(Afterfall.MOD_ID)
@PrefixGameTestTemplate(false)
public final class GutmawGameTest {
    private static Gutmaw plant(GameTestHelper h) {
        var g=h.spawnWithNoFreeWill(Population.GUTMAW.get(),3,1,3);
        g.setYRot(180);g.setYHeadRot(180);g.setYBodyRot(180);
        return g;
    }
    private static void hit(Gutmaw g,int part) {
        var arrow=EntityType.ARROW.create(g.level());
        var front=Vec3.directionFromRotation(0,g.yBodyRot);
        arrow.setPos(world(g,center(g,part)).add(front.scale(3)));
        arrow.setDeltaMovement(front.scale(-5));
        g.invulnerableTime=0;
        g.hurt(g.damageSources().arrow(arrow,null),2);
    }
    @GameTest(template="empty")
    public static void acidGlands(GameTestHelper h) {
        var g=plant(h);
        hit(g,SAC_L);
        h.assertTrue(g.lost(SAC_L) && g.biteDamage()==3 && g.canBite(),"first gland");
        hit(g,SAC_R);
        h.assertTrue(g.lost(SAC_R) && g.biteDamage()==2,"second gland");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void jawBreak(GameTestHelper h) {
        var g=plant(h);
        hit(g,UPPER);
        h.assertTrue(!g.canBite() && g.wounds()==1,"upper jaw");
        hit(g,LOWER);
        h.assertTrue(g.wounds()==3 && g.isAlive(),"lower jaw");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void hingedBite(GameTestHelper h) {
        var g=plant(h);
        g.setYBodyRot(90);
        Vec3 front=Vec3.directionFromRotation(0,g.yBodyRot);
        for (int id:new int[]{UPPER,TONGUE,LOWER}) {
            var from=world(g,center(g,id)).add(front.scale(3));
            h.assertTrue(trace(g,from,front.scale(-5))==id,"rotated mouth "+id);
        }
        for (int t:new int[]{16,36,56}) {
            float ready=Gutmaw.biteGap(t-4), shut=Gutmaw.biteGap(t);
            h.assertTrue(ready>.99 && shut<.1,"snap timing "+t);
            h.assertTrue(center(UPPER,ready).y>center(UPPER,shut).y
                    && center(LOWER,ready).y<center(LOWER,shut).y,"opposing hinges");
        }
        h.succeed();
    }
    @GameTest(template="empty")
    public static void feedingSize(GameTestHelper h) {
        var z=h.spawnWithNoFreeWill(Population.ZOMBIE.get(),3,1,3);
        z.configure(Strain.WALKER);
        h.assertTrue(Gutmaw.gripFor(z)==Gutmaw.UPRIGHT,"standing walker");
        z.configure(Strain.FRESH);
        h.assertTrue(Gutmaw.gripFor(z)==Gutmaw.UPRIGHT,"fresh infected");
        z.configure(Strain.SCREAMER);
        h.assertTrue(Gutmaw.gripFor(z)==Gutmaw.CHEW_ONLY,"standing special");
        z.configure(Strain.CRAWLER);
        h.assertTrue(Gutmaw.gripFor(z)==Gutmaw.LOW,"crawler fits");
        z.configure(Strain.BRUTE);
        h.assertTrue(Gutmaw.gripFor(z)==Gutmaw.CHEW_ONLY && Gutmaw.gripFor(plant(h))==Gutmaw.CHEW_ONLY,"large bodies");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void rescueEligibility(GameTestHelper h) {
        var medic=h.spawnWithNoFreeWill(Population.HUMAN.get(),3,1,3);
        h.assertTrue(Gutmaw.gripFor(medic)==Gutmaw.UPRIGHT,"survivor lift");
        medic.getPersistentData().putLong(FieldRescue.DEADLINE,h.getLevel().getGameTime()+80);
        h.assertTrue(!ColonyPlant.prey(medic) && Gutmaw.gripFor(medic)==Gutmaw.CHEW_ONLY,"downed patient is protected");
        medic.getPersistentData().remove(FieldRescue.DEADLINE);
        h.succeed();
    }
    @GameTest(template="empty")
    public static void standingPath(GameTestHelper h) {
        Vec3 previous=new Vec3(0,1.053,2);
        for (int t=0;t<=Gutmaw.UPRIGHT_TICKS;t++) {
            var neck=stroke(Gutmaw.GULP,t,4,1.053,Gutmaw.UPRIGHT);
            var belt=neck.move(gripPoint(Gutmaw.UPRIGHT,t));
            h.assertTrue(belt.distanceTo(previous)<.2,"standing lift jumped at "+t);
            previous=belt;
        }
        h.assertTrue(previous.y>2.9 && previous.z<.7,"hips not drawn into mouth");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void strikingHead(GameTestHelper h) {
        var idle=stroke(Gutmaw.IDLE,0,4,.44,Gutmaw.LOW);
        var peak=stroke(Gutmaw.LASH,Gutmaw.STRIKE,4,.44,Gutmaw.LOW);
        var catchPoint=stroke(Gutmaw.REEL,0,4,.44,Gutmaw.LOW);
        var lift=stroke(Gutmaw.GULP,24,4,.44,Gutmaw.LOW);
        h.assertTrue(idle.pivot().y>2.65 && peak.pivot().z-idle.pivot().z>1.3,"stalk extension");
        h.assertTrue(peak.pivot().distanceTo(catchPoint.pivot())<.001 && lift.pivot().y>peak.pivot().y+1.4,"continuous lunge and lift");
        Vec3 tip=new Vec3(0,.44,4);
        h.assertTrue(tongue(peak,tip,0).distanceTo(peak.move(THROAT))<.001 &&
                tongue(peak,tip,1).distanceTo(tip)<.001,"tongue anchors");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void shortBite(GameTestHelper h) {
        var g=plant(h);
        hit(g,TONGUE);
        h.assertTrue(g.canBite() && g.reach()<2 && g.lost(TONGUE),"tongue cut");
        hit(g,GUT);
        h.assertTrue(!g.canBite() && g.lost(GUT),"ruptured stomach");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void rotatedHeart(GameTestHelper h) {
        var g=plant(h);
        g.setYBodyRot(90);
        hit(g,ROOT);
        h.assertTrue(g.lost(ROOT) && g.isAlive(),"outer root");
        hit(g,HEART);
        h.assertTrue(g.lost(HEART) && g.isDeadOrDying(),"heart");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void colonyAndSave(GameTestHelper h) {
        var g=plant(h);
        hit(g,SAC_R);
        hit(g,TONGUE);
        var saved=new CompoundTag();
        g.addAdditionalSaveData(saved);
        var copy=Population.GUTMAW.get().create(h.getLevel());
        copy.readAdditionalSaveData(saved);
        h.assertTrue(!ColonyPlant.prey(g) && copy.wounds()==g.wounds() && copy.biteDamage()==3
                && copy.captive()==0 && copy.reach()<2,"colony and save");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void rootedAnatomy(GameTestHelper h) {
        var g=plant(h);
        for(int i=ROOT;i<COUNT;i++) {
            var point=world(g,center(i,0));
            var dir=point.subtract(g.position()).multiply(1,0,1).normalize();
            h.assertTrue(trace(g,point.add(dir.scale(2)),dir.scale(-4))==i,"root "+i);
        }
        h.succeed();
    }
}
