package dev.afterfall.client;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GripTest {
    @Test void separateFingerContact(){
        for(var kind:Grip.Kind.values()){
            var object=List.of(Grip.envelope(kind));
            var pose=Grip.solve(kind,object);
            var obstacles=new ArrayList<>(object);
            int contacts=0;
            for(int d=0;d<5;d++){
                if(pose.contact[d])contacts++;
                for(var part:pose.segments(d))for(var b:obstacles)
                    assertFalse(part.overlaps(b),kind+" digit "+d+" part "+obstacles.indexOf(b));
                obstacles.addAll(pose.segments(d));
            }
            assertTrue(contacts>=3,kind+" missing contacts");
        }
    }
    @Test void widerObjectStopsFingerEarlier(){
        var narrow=Grip.solve(Grip.Kind.TOOL,List.of(Grip.envelope(Grip.Kind.TOOL)));
        var wide=Grip.solve(Grip.Kind.TOOL,List.of(Grip.envelope(Grip.Kind.BLOCK)));
        assertTrue(narrow.angle[1][1]>.3f);
        assertTrue(wide.angle[1][0]<narrow.angle[1][0]);
        assertNotEquals(narrow.angle[1][0],narrow.angle[3][0]);
    }
    @Test void bothHandsMirrorAndReset(){
        var model=new RoxyModel(true);
        var right=model.rightArm.getChild("elbow").getChild("wrist");
        var left=model.leftArm.getChild("elbow").getChild("wrist");
        for(var kind:Grip.Kind.values()){
            var grip=Grip.solve(kind,List.of(Grip.envelope(kind)));
            assertTrue(grip.clear);
            grip.apply(right,-1);
            grip.apply(left,1);
            for(String id:FingerContact.DIGITS){
                assertEquals(right.getChild(id).xRot,left.getChild(id).xRot,.0001f);
                assertEquals(-right.getChild(id).zRot,left.getChild(id).zRot,.0001f);
            }
        }
        RoxyModel.handPose(model.rightArm,-1,true,false,false,0,0,1,0);
        assertTrue(right.getChild("index").zRot<0);
    }
    @Test void partialObstacleChangesOnlyTheAffectedDigits(){
        var local=new org.joml.Matrix4f();
        var edge=new FingerContact.Box(local,1.03f,2.4f,1.06f,.44f,1.3f,.61f);
        var flat=Grip.solve(Grip.Kind.BLOCK,List.of(edge));
        var free=Grip.solve(Grip.Kind.BLOCK,List.of());
        assertTrue(flat.clear && flat.contact[0]);
        assertNotEquals(free.angle[0][0],flat.angle[0][0]);
        assertArrayEquals(free.angle[3],flat.angle[3],.0001f);
    }
    @Test void bowArrowFollowsTheExtendedWrist(){
        // In the generated bow model the nock-to-point direction is up and left.
        var arrow=Grip.Kind.BOW.local().transformDirection(new org.joml.Vector3f(-1,1,0)).normalize();
        assertEquals(1f,arrow.y,.0001f);
        assertEquals(0f,arrow.x,.0001f);
        assertEquals(0f,arrow.z,.0001f);
    }
    @Test void attackReturnsToRest(){
        assertEquals(0,UndeadGait.lunge(0));
        assertEquals(1,UndeadGait.lunge(.39f),.00001f);
        assertEquals(0,UndeadGait.lunge(1));
    }
}
