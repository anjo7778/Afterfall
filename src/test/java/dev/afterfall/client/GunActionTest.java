package dev.afterfall.client;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GunActionTest {
    @Test void gripClearsAndReturnsWithoutSnapping(){
        float a=GunAction.clearance(0,1,0);
        assertTrue(a>.5f && a<1);
        assertTrue(GunAction.clearance(a,0,1)>a);
        assertTrue(GunAction.clearance(a,0,0)<a);
        assertEquals(0,GunAction.settleStock(0));
        assertEquals(1,GunAction.settleStock(2.9f),.001);
        assertEquals(0,GunAction.settleStock(7));
    }
    @Test void supportHandSettlesAndHeelStrikeRepeats(){
        assertEquals(0,GunAction.present(-1));
        assertEquals(0,GunAction.present(1));
        assertEquals(1,GunAction.present(.5f),.001);
        assertEquals(1,GunAction.heel(.13f),.001);
        assertEquals(0,GunAction.heel(1.7f),.001);
        assertEquals(GunAction.heel(.35f),GunAction.heel(.35f+(float)Math.PI),.001);
    }
    @Test void carryReleasesBeforeTheNextShot(){
        float w=0;
        for(int i=0;i<12;i++)w=GunAction.carry(w,true,false);
        assertEquals(1,w);
        for(int i=0;i<4;i++)w=GunAction.carry(w,true,true);
        assertEquals(0,w);
        assertEquals(0,GunAction.plant(.67f));
        assertEquals(1,GunAction.plant(.81f),.001);
        assertEquals(0,GunAction.plant(1),.001);
    }
    @Test void handoffAndShoulderRecoverySettle(){
        assertEquals(0,GunAction.handoff(0));
        assertEquals(1,GunAction.handoff(.5f));
        assertEquals(0,GunAction.handoff(1),.001);
        assertEquals(0,GunAction.recover(0));
        assertEquals(1,GunAction.recover(3.4f));
        assertEquals(0,GunAction.recover(8));
        assertEquals(0,GunAction.recover(100));
    }

    @Test void supportHandCatchesBeforeDroppingAndStaysUntilReseated(){
        assertEquals(GunAction.Load.REST,GunAction.magazine(0));
        assertEquals(1,GunAction.magazine(.46f).out(),1e-5);
        assertEquals(1,GunAction.magazine(.73f).seat(),1e-5);
        for(int i=0;i<=100;i++){
            var s=GunAction.magazine(i/100f);
            if(s.out()>0 || s.seat()>0)assertEquals(1,s.hand(),.03);
            if(i>0)assertTrue(Math.abs(s.out()-GunAction.magazine((i-1)/100f).out())<.08);
        }
        assertEquals(GunAction.Load.REST,GunAction.magazine(1));
    }

    @Test void shellLoopAndSlideReturnToForeEnd(){
        assertEquals(0,GunAction.shell(0));
        assertEquals(1,GunAction.shell(.46f));
        assertEquals(0,GunAction.shell(1));
        for(int i=1;i<12;i++){
            float step=GunAction.shell(i/12f)-GunAction.shell((i-1)/12f);
            assertTrue(i<=6?step>=0:step<=.001f);
        }
        assertEquals(0,GunAction.pump(2));
        assertEquals(1,GunAction.pump(6));
        assertEquals(0,GunAction.pump(11));
    }

    @Test void kickHasSmallerReturnAndSettles(){
        assertTrue(GunAction.recoil(0)>.4);
        assertTrue(GunAction.recoil(3)<0 && GunAction.recoil(3)>-.35);
        assertEquals(0,GunAction.recoil(-1));
        assertEquals(0,GunAction.recoil(8));
    }

    @Test void observerCanJoinPartWayThroughEitherReload(){
        var mag=new dev.afterfall.ArmedSurvivors.Pose(false,500,36,0);
        assertEquals(1,GunAction.survivor(mag,516,.5f).out(),.001f);
        assertEquals(GunAction.Load.REST,GunAction.survivor(mag,536,0));
        var tube=new dev.afterfall.ArmedSurvivors.Pose(false,700,55,3);
        for(int t=707;t<743;t+=12){
            assertEquals(0,GunAction.survivor(tube,t,0).shell());
            assertEquals(1,GunAction.survivor(tube,t+5,.5f).shell(),.001f);
            assertEquals(1,GunAction.survivor(tube,t+11,.9f).hand());
        }
        assertEquals(.5f,GunAction.survivor(tube,749,0).tilt(),.001f);
        assertEquals(GunAction.Load.REST,GunAction.survivor(tube,755,0));
    }

    @Test void stockRecoversAfterMuzzleRise(){
        assertEquals(0,GunAction.stock(-1));
        assertTrue(GunAction.stock(0)<GunAction.stock(.8f));
        assertEquals(1,GunAction.stock(.8f),.001);
        assertTrue(GunAction.stock(3)>0 && GunAction.recoil(3)<0);
        for(int i=1;i<=7;i++)assertTrue(GunAction.stock(i)>=GunAction.stock(i+1));
        assertEquals(0,GunAction.stock(7));
    }

    @Test void crossingLowersGunQuicklyAndReturnsWithoutSnapping(){
        float low=GunAction.lowReady(0,1);
        assertTrue(low>.5f && low<1);
        float back=GunAction.lowReady(low,0);
        assertTrue(back>low/2 && back<low);
        for(int i=0;i<22;i++)back=GunAction.lowReady(back,0);
        assertTrue(back<.003f);
    }

    @Test void magazineClearsWellBeforeMovingSideways(){
        assertEquals(0,GunAction.belt(.24f));
        assertEquals(1,GunAction.belt(1),.001);
        for(int i=1;i<=100;i++)assertTrue(GunAction.belt(i/100f)>=GunAction.belt((i-1)/100f));
    }

    @Test void handsReturnToWeaponInThreeTicks(){
        float blend=0;
        for(int i=0;i<6;i++)blend=GunAction.taskBlend(blend,true);
        assertEquals(1,blend);
        for(int i=0;i<3;i++)blend=GunAction.taskBlend(blend,false);
        assertEquals(0,blend);
    }
}
