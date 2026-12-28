package dev.afterfall.client;

import java.util.List;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FirstPersonPoseTest {
    @Test void aWristCanAdoptAnyFrameFromEitherSide(){
        var rig=new RoxyModel<>(false);
        for(int sign:new int[]{-1,1}){
            var lead=sign<0?rig.leftArm:rig.rightArm;
            var arm=sign<0?rig.rightArm:rig.leftArm;
            for(float pitch=-2.4f;pitch<-1;pitch+=.3f){
                lead.getChild("elbow").getChild("wrist").yRot=sign*1.37f;
                FirstPersonHands.rigPosition(lead,-sign,5.7f,4,14.2f,pitch,sign*.86f,.1f);
                var target=Grip.palmSpace(lead).translate(-sign*Grip.SUPPORT,0,0);
                FirstPersonHands.onto(arm,sign,target);
                var got=Grip.palmSpace(arm);
                for(var p:List.of(new Vector3f(),new Vector3f(1,0,0),new Vector3f(0,2,0),new Vector3f(0,0,3)))
                    assertEquals(0,target.transformPosition(new Vector3f(p)).distance(got.transformPosition(new Vector3f(p))),.002f);
            }
        }
    }
    @Test void aReachedHandMeetsItsTarget(){
        var rig=new RoxyModel<>(false);
        for(int sign:new int[]{-1,1}){
            var arm=sign<0?rig.rightArm:rig.leftArm;
            arm.setPos(5*sign,2,0);
            Grip.reach(arm,sign,sign*1.2f,4,-6,1);
            var palm=arm.getChild("elbow").getChild("wrist");
            palm.setRotation(0,0,0);
            assertTrue(Grip.palmSpace(arm).transformPosition(new Vector3f(0,2.42f,0)).distance(new Vector3f(sign*1.2f,4,-6))<1.2f);
        }
    }

    @Test void movingBowAndStockCarryTheSupportFingersFromEitherSide(){
        var rig=new RoxyModel<>(false);
        for(int sign:new int[]{-1,1})for(boolean bow:new boolean[]{true,false}){
            var lead=sign<0?rig.leftArm:rig.rightArm;
            var arm=sign<0?rig.rightArm:rig.leftArm;
            var kind=bow?Grip.Kind.BOW:Grip.Kind.CROSSBOW;
            for(int frame=0;frame<=20;frame++){
                float pull=frame/20f;
                lead.getChild("elbow").getChild("wrist").yRot=sign*kind.turn;
                FirstPersonHands.rigPosition(lead,-sign,6-pull,4+pull,14+pull,-1.7f,sign*.64f,.3f*pull);
                var palm=Grip.palmSpace(lead);
                var target=FirstPersonHands.supportFrame(palm,sign,bow,pull,1);
                FirstPersonHands.onto(arm,sign,target);
                var contact=Grip.palmSpace(arm).transformPosition(new Vector3f(0,2.13f,1.02f));
                var expected=palm.transformPosition(new Vector3f(bow?0:sign*.41f,bow?-3.46f-2.38f*pull:6.32f,bow?kind.z:kind.z+.99f));
                assertEquals(0,contact.distance(expected),.002f);
            }
        }
    }

    @Test void miningCooldownCannotHideThePickaxe(){
        var swap=new FirstPersonHands.Swap();
        assertEquals(0,swap.amount(20,false,1));
        assertEquals(.65f,swap.amount(21,true,.65f));
        assertEquals(.99f,swap.amount(22,false,.99f));
        assertEquals(0,swap.amount(25,false,0));
        assertEquals(0,swap.amount(26,false,1));
        assertEquals(.8f,swap.amount(28,true,.8f));
        assertEquals(0,swap.amount(33,false,.8f));
    }
}
