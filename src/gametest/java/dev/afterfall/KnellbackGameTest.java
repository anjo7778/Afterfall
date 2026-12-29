package dev.afterfall;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import static dev.afterfall.KnellbackAnatomy.*;

@GameTestHolder(Afterfall.MOD_ID)
@PrefixGameTestTemplate(false)
public final class KnellbackGameTest {
    private static void fixture(GameTestHelper h,java.util.function.Consumer<Knellback> test) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer,"disposable test world required");
        var outbreak=AfterfallConfig.ALPHA1_OUTBREAK;
        var anatomy=AfterfallConfig.INFECTED_ANATOMY;
        boolean o=outbreak.get(),a=anatomy.get();
        var beast=h.spawnWithNoFreeWill(Population.KNELLBACK.get(),3,1,3);
        try {
            outbreak.set(true);
            anatomy.set(true);
            test.accept(beast);
        } finally {
            beast.discard();
            anatomy.set(a);
            outbreak.set(o);
        }
        h.succeed();
    }

    @GameTest(template="empty")
    public static void knellbackBodyAxes(GameTestHelper h) {
        fixture(h,k->{
            for (int yaw:new int[]{0,90,180,-90,31}) {
                k.setYBodyRot(yaw);
                var front=Vec3.directionFromRotation(0,yaw);
                var left=Vec3.directionFromRotation(0,yaw-90);
                var p=k.position();
                for (int s:new int[]{-1,1}) {
                    for (int row=-1;row<=1;row++) {
                        var pt=p.add(left.scale(.46*s)).add(front.scale(-row*.44)).add(0,.32,0);
                        h.assertTrue(locate(k,pt)==leg(s,row),"leg side or depth at "+yaw);
                    }
                    h.assertTrue(locate(k,p.add(left.scale(.27*s)).add(0,1.34,0))==fork(s),"fork side");
                }
                h.assertTrue(locate(k,p.add(front.scale(.54)).add(0,.68,0))==JAW,"jaw");
                h.assertTrue(locate(k,p.add(0,.79,0))==HEART,"heart");
                h.assertTrue(locate(k,p.add(front.scale(-.48)).add(0,.77,0))==GUT,"gut");
            }
        });
    }

    @GameTest(template="empty")
    public static void knellbackDisablingHits(GameTestHelper h) {
        fixture(h,k->{
            int slot=leg(1,-1);
            long mask=advance(0,slot,9,false);
            h.assertTrue(stage(mask,slot)==1 && advance(mask,slot,6,false)==mask,"blunt dismemberment");
            mask=advance(mask,slot,3,true);
            double base=k.getAttributeValue(Attributes.MOVEMENT_SPEED);
            k.wounds(mask);
            h.assertTrue(missing(k.wounds())==1 && k.getAttributeValue(Attributes.MOVEMENT_SPEED)<base,"leg effect");
            mask=put(mask,LEFT_FORK,2);
            k.wounds(mask);
            h.assertTrue(k.hearing()==.75,"one fork");
            mask=put(put(put(mask,RIGHT_FORK,2),JAW,2),GUT,2);
            k.wounds(mask);
            k.wounds(mask);
            h.assertTrue(k.hearing()==.5 && Math.abs(k.getAttributeValue(Attributes.ATTACK_DAMAGE)-1.4)<.001,"fork or bite effect");
            for(int i=0;i<4;i++) mask=put(mask,i,2);
            k.wounds(mask);
            h.assertTrue(k.crippled(),"four legs should disable the charge");
            k.wounds(0);
            h.assertTrue(!k.crippled() && k.hearing()==1 && k.getAttributeValue(Attributes.MOVEMENT_SPEED)==base,"modifiers stuck");
        });
    }

    @GameTest(template="empty")
    public static void knellbackOrganTargets(GameTestHelper h) {
        fixture(h,k->{
            for (int yaw:new int[]{0,90,180,-90,31}) {
                k.setYBodyRot(yaw);
                var front=Vec3.directionFromRotation(0,yaw);
                var left=Vec3.directionFromRotation(0,yaw-90);
                var p=k.position();
                for (int s:new int[]{-1,1}) {
                    var ribs=p.add(front.scale(.32)).add(left.scale(s*.62));
                    h.assertTrue(locate(k,ribs.add(0,.74,0))==lung(s),"lung at "+yaw);
                    h.assertTrue(locate(k,ribs.add(0,.96,0))==sac(s),"sac at "+yaw);
                    var belly=p.add(front.scale(-.26)).add(left.scale(s*.62));
                    h.assertTrue(locate(k,belly.add(0,.74,0))==STOMACH,"belly at "+yaw);
                    h.assertTrue(locate(k,belly.add(0,.9,0))==RESERVE,"reserve at "+yaw);
                }
                h.assertTrue(locate(k,p.add(front.scale(.55)).add(0,1.25,0))==NERVE,"nerve at "+yaw);
                h.assertTrue(locate(k,p.add(front.scale(-.35)).add(0,1.5,0))==SPINE,"spine at "+yaw);
            }
        });
    }

    @GameTest(template="empty")
    public static void knellbackOrganEffects(GameTestHelper h) {
        fixture(h,k->{
            double base=k.getAttributeValue(Attributes.MOVEMENT_SPEED);
            k.wounds(advance(0,RIGHT_LUNG,3,false));
            h.assertTrue(k.endurance()==46 && stage(k.wounds(),RIGHT_LUNG)==1,"light wound");
            k.wounds(put(advance(k.wounds(),RIGHT_LUNG,3,false),RIGHT_SAC,2));
            h.assertTrue(k.endurance()==27 && Math.abs(k.hearing()-.7)<.001,"first lung and sac");
            k.wounds(put(put(put(k.wounds(),LEFT_LUNG,2),LEFT_SAC,2),LEFT_FORK,2));
            h.assertTrue(k.endurance()==12 && Math.abs(k.hearing()-.3)<.001,"paired damage");
            k.wounds(put(put(put(k.wounds(),SPINE,2),STOMACH,2),HEART,2));
            h.assertTrue(k.downtime()==150 && Math.abs(k.getAttributeValue(Attributes.MOVEMENT_SPEED)-base*.375)<.001,"belly and cord");
            k.wounds(0);
            h.assertTrue(k.downtime()==100 && k.endurance()==46 && k.hearing()==1
                    && k.getAttributeValue(Attributes.MOVEMENT_SPEED)==base,"reset");
        });
    }

    private static void strike(Knellback k,Vec3 start,Vec3 delta) {
        var arrow=net.minecraft.world.entity.EntityType.ARROW.create(k.level());
        arrow.setPos(k.position().add(start));
        arrow.setDeltaMovement(delta);
        k.invulnerableTime=0;
        k.hurt(k.damageSources().arrow(arrow,null),32);
    }

    @GameTest(template="empty")
    public static void knellbackSecondHeartOnce(GameTestHelper h) {
        fixture(h,k->{
            k.setYBodyRot(180);
            strike(k,new Vec3(0,.68,-2),new Vec3(0,0,3));
            h.assertTrue(k.isAlive() && k.getHealth()==5 && k.state()==Knellback.RECOVER
                    && lost(k.wounds(),RESERVE) && lost(k.wounds(),JAW),"reserve did not save one lethal shot");
            strike(k,new Vec3(0,.57,-2),new Vec3(0,0,3));
            h.assertTrue(!k.isAlive(),"reserve used twice");
        });
    }

    @GameTest(template="empty")
    public static void knellbackHeartDestroyedOnImpact(GameTestHelper h) {
        fixture(h,k->{
            k.setYBodyRot(180);
            strike(k,new Vec3(-2,.93,.27),new Vec3(3,0,0));
            h.assertTrue(!k.isAlive() && lost(k.wounds(),RESERVE) && k.state()!=Knellback.RECOVER,
                    "a destroyed reserve blocked the killing shot");
        });
    }

    @GameTest(template="empty")
    public static void knellbackLegacyWounds(GameTestHelper h) {
        fixture(h,k->{
            var old=new CompoundTag();
            long original=put(put(0,LEFT_FORK,2),GUT,1);
            old.putInt(KEY,(int)original);
            h.assertTrue(KnellbackAnatomy.read(old)==original,"old saves gained new wounds");
            long all=original;
            for (int i=RIGHT_LUNG;i<COUNT;i++) all=put(all,i,1+i%2);
            KnellbackAnatomy.write(old,all);
            h.assertTrue(old.getInt(KEY)==original && KnellbackAnatomy.read(old)==all,"wound bits overlapped");
            k.hurt(k.damageSources().genericKill(),Float.MAX_VALUE);
            h.assertTrue(!k.isAlive() && !lost(k.wounds(),RESERVE),"administrative kill consumed reserve");
        });
    }

    @GameTest(template="empty")
    public static void knellbackSaveAndDisable(GameTestHelper h) {
        fixture(h,k->{
            long mask=put(put(put(0,LEFT_FORK,2),leg(-1,1),2),HEART,1);
            h.assertTrue(clean(put(mask,GUT,3)|0xf0000000L)==mask,"reserved wound bits");
            mask=put(put(mask,RESERVE,2),SPINE,2);
            k.wounds(mask);
            var tag=new CompoundTag();
            k.addAdditionalSaveData(tag);
            var copy=Population.KNELLBACK.get().create(h.getLevel());
            AfterfallConfig.INFECTED_ANATOMY.set(false);
            copy.readAdditionalSaveData(tag);
            h.assertTrue(copy.wounds()==0 && copy.hearing()==1,"disabled injuries applied");
            var dormant=new CompoundTag();
            copy.addAdditionalSaveData(dormant);
            AfterfallConfig.INFECTED_ANATOMY.set(true);
            copy.readAdditionalSaveData(dormant);
            h.assertTrue(copy.wounds()==mask && copy.hearing()==.75,"dormant injuries lost");
        });
    }
}
