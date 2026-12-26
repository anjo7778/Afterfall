package dev.afterfall.client;

import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.client.model.geom.ModelPart;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ViewTest {
    static Matrix4f wrist(ModelPart arm){
        var e=arm.getChild("elbow");
        var m=WorldContact.append(WorldContact.append(new Matrix4f(),arm),e);
        return WorldContact.append(m,e.getChild("wrist"));
    }

    @Test void bothWristsStayOnCameraTargets(){
        var rig=new RoxyModel(false,true);
        for(int side:new int[]{-1,1})for(var kind:Grip.Kind.values()){
            var arm=side<0?rig.rightArm:rig.leftArm;
            var hand=arm.getChild("elbow").getChild("wrist");
            hand.yRot=-side*kind.turn;
            FirstPersonHands.rigPosition(arm,side,4,3,12,-1.91f,side*.5f,.12f);
            var t=wrist(arm);
            assertEquals(side*4,t.m30(),.0001f);
            assertEquals(3,t.m31(),.0001f);
            assertEquals(-12,t.m32(),.0001f);
            var rotation=new Matrix4f().rotateZYX(.12f,side*.5f,-1.91f).rotateY(-side*kind.turn);
            for(var axis:List.of(new Vector3f(1,0,0),new Vector3f(0,1,0),new Vector3f(0,0,1))){
                var dir=rotation.transformDirection(new Vector3f(axis));
                assertEquals(0,dir.distance(t.transformDirection(axis)),.0001f);
            }
        }
    }

    @Test void leftHandPutsTheHandleInsideTheFingers(){
        for(var kind:Grip.Kind.values()){
            var left=new com.mojang.blaze3d.vertex.PoseStack();
            var right=new com.mojang.blaze3d.vertex.PoseStack();
            Grip.orient(left,kind,net.minecraft.world.entity.HumanoidArm.LEFT);
            Grip.orient(right,kind,net.minecraft.world.entity.HumanoidArm.RIGHT);
            var a=left.last().pose();
            var b=right.last().pose();
            assertEquals(-a.m30(),b.m30(),.0001f);
            assertEquals(a.m31(),b.m31(),.0001f);
            assertEquals(kind.z/16,a.m32(),.0001f);
            assertEquals(a.m32(),b.m32(),.0001f);
        }
    }

    @Test void slidingHandsKeepConstantDepth(){
        var rig=new RoxyModel(true);
        var contact=new WorldContact(WorldContact.origin(0,1),1f/16,List.of(new AABB(-1,0,.39,1,2,1)));
        for(int side:new int[]{-1,1})for(float drop:new float[]{-2.1f,0,.9f,2.2f}){
            var arm=side<0?rig.rightArm:rig.leftArm;
            arm.xRot=-1.36f;
            contact.plant(arm,side,drop,false);
            var t=wrist(arm);
            assertEquals(-.39f*16+1.39f,t.m32(),.0001f);
            assertEquals(arm.y+drop,t.m31(),.0001f);
            assertFalse(contact.fit(arm,null,side));
        }
    }

    @Test void freePlayerArmFollowsOnlyTallContact(){
        var rig=new RoxyModel(false,true);
        var arm=rig.leftArm;
        var lintel=new WorldContact(WorldContact.origin(0,1),1f/16,List.of(new AABB(-1,1.8,.4,1,2,1)));
        float start=arm.xRot;
        lintel.plant(arm,1,0,true);
        assertEquals(start,arm.xRot);
        var wall=new WorldContact(WorldContact.origin(0,1),1f/16,List.of(new AABB(-1,0,.4,1,2,1)));
        wall.plant(arm,1,0,true);
        assertNotEquals(start,arm.xRot);
        assertEquals(-.4f*16+1.39f,wrist(arm).m32(),.001f);
    }

    @Test void rimAndShaftCanHitWhileTheGripIsClear(){
        for(int side:new int[]{1,-1}){
            var shaft=new AABB(-side*10.1,.8,-2,-side*9.2,2,2);
            var contact=new WorldContact(new Matrix4f(),1,List.of(shaft));
            assertTrue(contact.itemDepth(Grip.Kind.BLADE,side)>0);
            assertTrue(contact.itemDepth(Grip.Kind.TRIDENT,side)>0);
            assertEquals(0,contact.itemDepth(Grip.Kind.BOTTLE,side));
            contact=new WorldContact(new Matrix4f(),1,List.of(new AABB(5,2,-1,6,4,1)));
            assertTrue(contact.itemDepth(Grip.Kind.SHIELD,side)>0);
            assertEquals(0,contact.itemDepth(Grip.Kind.FLAT,side));
        }
    }

    @Test void cameraClearanceHasSmoothLimits(){
        assertEquals(0,WorldContact.proximity(1.3f,1.3f));
        assertEquals(1,WorldContact.proximity(.22f,1.3f));
        assertEquals(.5f,WorldContact.proximity(.83f,1.3f),.001f);
    }
}
