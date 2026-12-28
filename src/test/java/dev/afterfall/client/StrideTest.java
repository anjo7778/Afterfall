package dev.afterfall.client;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Regression cover for foot planting, blending, terrain and individual infected motion. */
class StrideTest {
    private static Motion.Input go(float forward,float side,int tick){
        return new Motion.Input(forward,side,0,0,0,0,true,false,forward>.25f,false,false,false,tick);
    }
    private static Motion moving(float forward,float side,int ticks){
        var m=new Motion();
        for(int i=0;i<ticks;i++)m.step(go(forward,side,i));
        m.partial=1;
        return m;
    }
    // Ankle in model space, following the same chain as the renderer.
    private static Vector3f ankle(RoxyModel<?> m,int side){
        var leg=side<0?m.rightLeg:m.leftLeg;
        var t=new Matrix4f().translate(leg.x,leg.y,leg.z).rotateZYX(leg.zRot,leg.yRot,leg.xRot)
                .translate(0,Stride.THIGH,0).rotateX(leg.getChild("knee").xRot);
        return t.transformPosition(new Vector3f(0,Stride.SHIN,0));
    }

    @Test void theSolverReachesEveryTargetWithoutBendingTheKneeBackwards(){
        var m=new RoxyModel<>(false);
        for(float x=-3;x<=3;x+=1.5f)for(float y=8;y<=13;y++)for(float z=-6;z<=6;z+=1.5f)for(float yaw:new float[]{-.4f,0,.4f}){
            if(Math.sqrt(x*x+y*y+z*z)>Stride.THIGH+Stride.SHIN-.1)continue;
            m.leftLeg.setPos(2,12,0);
            Stride.solve(m.leftLeg,x,y,z,yaw,0,m.feet[1]);
            var a=ankle(m,1);
            assertEquals(2+x,a.x,.01f);assertEquals(12+y,a.y,.01f);assertEquals(z,a.z,.01f);
            assertTrue(m.leftLeg.getChild("knee").xRot>=0);
        }
    }

    @Test void aLoadedFootMovesAtGroundSpeed(){
        for(float speed:new float[]{.065f,.12f,.216f,.281f}){
            float duty=Motion.duty(speed),du=.002f;
            for(float u=.01f;u<duty-.01f;u+=.02f){
                float moved=Stride.path(u,speed,1).along()-Stride.path(u+du,speed,1).along();
                assertEquals(Motion.cycle(speed)*16*du,moved,.0004f);
                assertEquals(1,Stride.path(u,speed,1).grip());
            }
        }
    }
    @Test void swingAndStanceJoinWithoutAStep(){
        for(float speed:new float[]{.05f,.12f,.216f,.29f}){
            float duty=Motion.duty(speed);
            for(float edge:new float[]{duty,1}){
                var a=Stride.path(edge-1e-5f,speed,1);
                var b=Stride.path(edge>=1?0:edge+1e-5f,speed,1);
                assertEquals(a.along(),b.along(),.02f);
                assertEquals(a.lift(),b.lift(),.02f);
                assertEquals(a.pitch(),b.pitch(),.02f);
                assertEquals(a.grip(),b.grip(),.02f);
            }
        }
    }
    @Test void plantedSolesStayOnTheFloor(){
        var m=new RoxyModel<>(false);
        var hips=new Vector3f();var sole=new Vector3f();
        for(float speed:new float[]{.065f,.13f,.216f}){
            var mo=moving(speed,0,40);
            for(int i=40;i<90;i++){
                mo.step(go(speed,0,i));
                Stride.walk(m,mo,Stride.Walker.even(mo.speed(),0),Stride.FLOOR,i,hips);
                for(int s:new int[]{-1,1}){
                    var f=Stride.path(mo.cyclePosition(s),mo.speed(),1/RoxyModel.SCALE);
                    if(f.grip()<1)continue;
                    Stride.roll(f.pitch(),sole);
                    assertEquals(Stride.FLOOR-sole.y,ankle(m,s).y,.35f,"speed "+speed+" tick "+i);
                }
                assertTrue(hips.y>=12 && hips.y<16.5f,"hips "+hips.y);
            }
        }
    }
    @Test void stoppingAndStartingBlendInsteadOfSnapping(){
        var m=new RoxyModel<>(false);
        var hips=new Vector3f();
        var mo=moving(.216f,0,40);
        float last=-1,move=1;
        for(int i=40;i<60;i++){
            mo.step(go(0,0,i));
            assertTrue(mo.move.value<move,"travel weight must ease out");
            assertTrue(move-mo.move.value<.45f);
            move=mo.move.value;
            Stride.walk(m,mo,Stride.Walker.even(mo.speed(),0),Stride.FLOOR,i,hips);
            if(last>0)assertTrue(Math.abs(hips.y-last)<1.4f);
            last=hips.y;
        }
        assertTrue(move<.01f);
        assertEquals(Stride.FLOOR-Stride.FOOT,ankle(m,1).y,.05f);
    }
    @Test void aHighFootBendsItsOwnKnee(){
        var m=new RoxyModel<>(false);
        var mo=moving(0,0,3);
        var hips=new Vector3f();
        Stride.walk(m,mo,Stride.Walker.even(0,0),Stride.FLOOR,0,hips);
        float flat=m.leftLeg.getChild("knee").xRot;
        mo.height[1].snap(.5f);
        Stride.walk(m,mo,Stride.Walker.even(0,0),Stride.FLOOR,0,hips);
        assertTrue(m.leftLeg.getChild("knee").xRot>flat+.6f);
        assertEquals(Stride.FLOOR-Stride.FOOT-8/RoxyModel.SCALE,ankle(m,1).y,.05f);
        assertEquals(Stride.FLOOR-Stride.FOOT,ankle(m,-1).y,.05f);
    }
    @Test void supportFindsStepsButNotWallsOrPits(){
        var step=List.of(new AABB(-1,-1,-1,0,0,1),new AABB(0,-1,-1,1,.5,1),new AABB(-2,-1,-1,-1.5,2,1));
        assertEquals(0,Motion.support(step,-.5f,0));
        assertEquals(.5f,Motion.support(step,.5f,0));
        assertEquals(0,Motion.support(step,-1.8f,0));
        assertEquals(0,Motion.support(List.of(),0,0));
    }
    @Test void landingLoadsTheLegsInProportionAndRecovers(){
        float[] peak=new float[2];
        for(int k=0;k<2;k++){
            var m=new Motion();
            float drop=k==0?-.3f:-.8f;
            for(int i=0;i<4;i++)m.step(new Motion.Input(0,0,drop,0,0,0,false,false,false,false,false,false,i));
            for(int i=4;i<50;i++){
                m.step(new Motion.Input(0,0,0,0,0,0,true,false,false,false,false,false,i));
                peak[k]=Math.max(peak[k],m.squash.value);
            }
            assertEquals(0,m.squash.value,.01f);
        }
        assertTrue(peak[0]>.2f && peak[1]>peak[0]*1.6f && peak[1]<2.5f);
    }
    @Test void turningOnTheSpotStepsOneFootAtATime(){
        var m=new Motion();
        boolean stepped=false;
        for(int i=0;i<60;i++){
            m.step(new Motion.Input(0,0,0,i*6,i*6,0,true,false,false,false,false,false,i));
            float a=m.lift[0].value,b=m.lift[1].value;
            stepped|=a>.7f||b>.7f;
            assertTrue(Math.min(a,b)<.45f,"both feet off the ground");
            assertTrue(Math.abs(m.pivot[0].value)<1 && Math.abs(m.pivot[1].value)<1);
        }
        assertTrue(stepped);
    }
    @Test void hairTrailsATurnAndComesToRest(){
        var m=new Motion();
        for(int i=0;i<6;i++)m.step(new Motion.Input(0,0,0,0,i*20,0,true,false,false,false,false,false,i));
        assertTrue(m.hairSide.sample(1,1)>.3f);
        assertTrue(m.hairSide.sample(1,1)>m.hairSide.sample(.3f,1));
        for(int i=6;i<120;i++)m.step(new Motion.Input(0,0,0,0,100,0,true,false,false,false,false,false,i));
        assertEquals(0,m.hairSide.sample(1,1),.02f);
    }

    @Test void infectedBodiesAreRepeatableAndDistinct(){
        var seen=new ArrayList<Motion.Wreck>();
        int left=0;
        for(int i=0;i<64;i++){
            var id=new UUID(i*7919L,i*104729L);
            var w=Motion.Wreck.of(id);
            assertEquals(w,Motion.Wreck.of(id));
            assertFalse(seen.contains(w));
            assertTrue(w.limp()>=.28f && w.limp()<=1 && w.pace()>.8f && w.pace()<1.2f && w.carriage()>=0 && w.carriage()<4);
            seen.add(w);
            if(w.weak()>0)left++;
        }
        assertTrue(left>16 && left<48);
    }
    @Test void aLimpShortensContactOnTheInjuredSideOnly(){
        var w=new Motion.Wreck(-1,.9f,1,0,0,0,0,1);
        var g=UndeadGait.limp(w,.105f,0);
        assertTrue(g.duty()[0]<g.duty()[1]*.7f);
        assertTrue(g.clearance()[0]<.1f && g.clearance()[1]>1);
        var o=UndeadGait.limp(new Motion.Wreck(1,.9f,1,0,0,0,0,1),.105f,0);
        assertEquals(g.duty()[0],o.duty()[1]);
    }
    @Test void mirroringTwiceRestoresThePose(){
        var m=new RoxyModel<>(true);
        UndeadGait.pose(m,3,.4f,9,true,.3f,true,true,true);
        float x=m.leftArm.xRot,z=m.rightArm.zRot,y=m.body.yRot,k=m.rightLeg.getChild("knee").xRot;
        UndeadGait.mirror(m,true);
        assertEquals(k,m.leftLeg.getChild("knee").xRot);
        assertEquals(-y,m.body.yRot);
        UndeadGait.mirror(m,true);
        assertEquals(x,m.leftArm.xRot);assertEquals(z,m.rightArm.zRot);assertEquals(y,m.body.yRot);
    }
    @Test void aHordeFallsOutOfStep(){
        var a=new Motion();var b=new Motion();
        a.wreck=Motion.Wreck.of(new UUID(1,2));b.wreck=Motion.Wreck.of(new UUID(3,4));
        float gap=0;
        for(int i=0;i<200;i++){
            a.step(go(.1f,0,i));b.step(go(.1f,0,i));
            gap=Math.max(gap,Math.abs(a.cyclePosition(1,1)-b.cyclePosition(1,1)));
        }
        assertTrue(gap>.2f);
    }
    @Test void alarmBuildsAndFadesAndTheGrabEnds(){
        var m=new Motion();
        for(int i=0;i<4;i++)m.step(new Motion.Input(0,0,0,0,0,0,true,false,false,i>1,false,false,i));
        assertTrue(m.alert.value>0 && m.alert.value<.3f);
        for(int i=4;i<24;i++)m.step(new Motion.Input(0,0,0,0,0,0,true,false,false,true,false,i==20,i));
        assertEquals(1,m.alert.value);
        m.partial=1;
        assertTrue(m.bite()>=0);
        for(int i=24;i<80;i++)m.step(new Motion.Input(0,0,0,0,0,0,true,false,false,false,false,false,i));
        assertEquals(0,m.alert.value);
        assertTrue(m.bite()<0);
    }

    @Test void terrainFollowsTheRestingStaggerAndSidestepWidth(){
        var gait=Stride.Walker.even(.18f,0);
        var right=Stride.placement(gait,0,0,0,1,0,0,0);
        assertEquals(-2.95f,right.x(),.001f);
        assertEquals(-.72f,right.z(),.001f);
        for(int i=0;i<2;i++){
            var step=Stride.placement(gait,i,.41f*Motion.duty(.18f),.18f,0,1,1,0);
            assertEquals(i==0?-4.75f:4.75f,step.x(),.001f);
            assertEquals(0,step.z(),.001f);
        }
    }
}
