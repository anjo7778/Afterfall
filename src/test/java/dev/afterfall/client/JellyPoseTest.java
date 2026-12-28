package dev.afterfall.client;

import org.junit.jupiter.api.Test;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import static org.junit.jupiter.api.Assertions.*;

class JellyPoseTest {
    @Test void onlyInfectedUseDigitsEvenAfterItemChanges(){
        var model=new RoxyModel<>(false);
        for(var arm:new net.minecraft.client.model.geom.ModelPart[]{model.leftArm,model.rightArm}){
            var wrist=arm.getChild("elbow").getChild("wrist");
            RoxyModel.handPose(arm,1,false,true,false,0,0,0,0);
            assertTrue(wrist.getChild("mitten").visible);
            for(var name:FingerContact.DIGITS)assertFalse(wrist.getChild(name).visible);
            RoxyModel.handPose(arm,1,false,false,false,0,0,0,0);
            assertTrue(wrist.getChild("mitten").visible);
            RoxyModel.handPose(arm,1,true,false,false,0,0,0,0);
            assertFalse(wrist.getChild("mitten").visible);
            for(var name:FingerContact.DIGITS)assertTrue(wrist.getChild(name).visible);
        }
    }

    @Test void handsTrackTheSameFrameDuringRecoil(){
        var model=new RoxyModel<>(false);
        for(int s:new int[]{-1,1})for(float pitch=-.6f;pitch<.8f;pitch+=.07f){
            var arm=s<0?model.rightArm:model.leftArm;
            arm.setPos(s*5,2,0);
            var target=new Matrix4f().translate(s*2.8f,1.6f,-5.3f).rotateX(pitch-1.57f).rotateY(-s*1.57f);
            JellyPose.hold(arm,s,target);
            var actual=Grip.palmSpace(arm);
            for(var v:new Vector3f[]{new Vector3f(),new Vector3f(1,0,0),new Vector3f(0,0,1)})
                assertEquals(0,actual.transformPosition(new Vector3f(v)).distance(target.transformPosition(v)),.004f,"basis "+v+" side "+s+" pitch "+pitch+" actual "+actual+" expected "+target);
        }
    }
}
