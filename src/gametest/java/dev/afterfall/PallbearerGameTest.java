package dev.afterfall;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import static dev.afterfall.InfectedAnatomy.Part.*;

@GameTestHolder(Afterfall.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PallbearerGameTest {
    private static void fixture(GameTestHelper h,java.util.function.Consumer<Pallbearer> test) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer,"test world required");
        var outbreak=AfterfallConfig.ALPHA1_OUTBREAK;
        var rescue=AfterfallConfig.FIELD_RESCUE;
        var anatomy=AfterfallConfig.INFECTED_ANATOMY;
        boolean o=outbreak.get(),r=rescue.get(),a=anatomy.get();
        var p=h.spawnWithNoFreeWill(Population.PALLBEARER.get(),3,1,3);
        try {
            outbreak.set(true); rescue.set(true); anatomy.set(true);
            p.setNoAi(false);
            test.accept(p);
        } finally {
            p.discard();
            outbreak.set(o); rescue.set(r); anatomy.set(a);
        }
        h.succeed();
    }

    @GameTest(template="empty")
    public static void onlyInfectedBodies(GameTestHelper h) {
        fixture(h,p->{
            var body=new Remains(Population.REMAINS.get(),h.getLevel());
            body.moveTo(p.position().add(.2,0,0));
            body.tickCount=50;
            h.assertTrue(!body.availableTo(p),"unmarked survivor");
            body.look().putString("player","tester");
            h.assertTrue(!body.availableTo(p),"player");
            body.look().remove("player");
            body.look().putInt(Pallbearer.WOUNDS_KEY,0);
            h.assertTrue(!body.availableTo(p),"other pallbearer");
            body.look().remove(Pallbearer.WOUNDS_KEY);
            body.look().putString("strain","walker");
            body.tickCount=1;
            h.assertTrue(!body.availableTo(p),"grab during collapse");
            body.tickCount=50;
            h.assertTrue(body.availableTo(p) && body.collect(p),"infected remains");
            h.assertTrue(!body.collect(p) && body.grip()==p.getId(),"double grip");
            body.putDown(p,false);
            h.assertTrue(body.grip()==0 && body.availableTo(p),"interrupted grip");
            h.assertTrue(body.collect(p),"second grip");
            body.putDown(p,true);
            h.assertTrue(body.deposited() && !body.availableTo(p),"repeated delivery");
        });
    }

    @GameTest(template="empty")
    public static void pallbearerBodyAxes(GameTestHelper h) {
        fixture(h,p->{
            for (int yaw:new int[]{0,90,180,-90,47}) {
                p.setYBodyRot(yaw);
                Vec3 front=Vec3.directionFromRotation(0,yaw), left=Vec3.directionFromRotation(0,yaw-90);
                Vec3 face=p.position().add(front.scale(.6));
                h.assertTrue(Pallbearer.zone(p,face.add(0,2.33,0))==BRAIN,"forehead");
                h.assertTrue(Pallbearer.zone(p,face.add(0,2.05,0))==JAW,"jaw");
                h.assertTrue(Pallbearer.zone(p,face.add(0,1.64,0))==HEART,"chest");
                h.assertTrue(Pallbearer.zone(p,face.add(0,1.18,0))==GUT,"abdomen");
                h.assertTrue(Pallbearer.zone(p,p.position().subtract(front.scale(.63)).add(0,1.91,0))==SPINE,"back");
                for (int s:new int[]{1,-1}) {
                    h.assertTrue(Pallbearer.zone(p,face.add(left.scale(s*.28)).add(0,1.81,0))==(s>0?LEFT_LUNG:RIGHT_LUNG),"lungs");
                    h.assertTrue(Pallbearer.zone(p,face.add(left.scale(s*.53)).add(0,1.51,0))==(s>0?LEFT_ARM:RIGHT_ARM),"arms");
                    h.assertTrue(Pallbearer.zone(p,face.add(left.scale(s*.33)).add(0,.65,0))==(s>0?LEFT_LEG:RIGHT_LEG),"legs");
                }
            }
        });
    }

    @GameTest(template="empty")
    public static void pallbearerLosesGrip(GameTestHelper h) {
        fixture(h,p->{
            p.setYBodyRot(180);
            for (int s:new int[]{1,-1}) {
                var arrow=EntityType.ARROW.create(h.getLevel());
                arrow.setPos(p.position().add(.52*s,1.68,-2));
                arrow.setDeltaMovement(0,0,3);
                p.invulnerableTime=0;
                p.hurt(p.damageSources().arrow(arrow,null),5);
                h.assertTrue((s>0?RIGHT_ARM:LEFT_ARM).destroyed(p.wounds()),"severed arm");
                h.assertTrue(p.canCarry()==(s>0),"needs at least one arm");
            }
            p.wounds(SPINE.set(0,2));
            h.assertTrue(!p.canCarry(),"broken spine");
        });
    }

    @GameTest(template="empty")
    public static void pallbearerSavedTrauma(GameTestHelper h) {
        fixture(h,p->{
            int mask=LEFT_ARM.set(GUT.set(LEFT_LUNG.set(0,1),2),2);
            p.wounds(mask);
            var first=new CompoundTag();
            p.addAdditionalSaveData(first);
            var copy=Population.PALLBEARER.get().create(h.getLevel());
            AfterfallConfig.INFECTED_ANATOMY.set(false);
            copy.readAdditionalSaveData(first);
            h.assertTrue(copy.wounds()==0,"disabled injuries active");
            var dormant=new CompoundTag();
            copy.addAdditionalSaveData(dormant);
            AfterfallConfig.INFECTED_ANATOMY.set(true);
            copy.readAdditionalSaveData(dormant);
            h.assertTrue(copy.wounds()==mask && copy.canCarry(),"lost saved injuries");
        });
    }
}
