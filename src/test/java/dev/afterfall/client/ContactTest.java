package dev.afterfall.client;
import java.util.List;
import net.minecraft.world.phys.AABB;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ContactTest {
    @Test void halfBlockAndRotatedWearer(){
        var slab=List.of(new AABB(-.5,0,0,.5,.5,1));
        assertEquals(0,WorldContact.depth(slab,.1f,.6f,.2f,.04f));
        assertEquals(.06f,WorldContact.depth(slab,.1f,.48f,.2f,.04f),.0001f);
        var p=WorldContact.origin(90,1).transformPosition(new Vector3f(0,0,-16));
        assertEquals(-1,p.x,.0001f);
        assertEquals(0,p.z,.0001f);
    }
    @Test void wallStopsReach(){
        var model=new RoxyModel(true);
        var arm=model.leftArm;
        arm.xRot=-1.47f;
        var wall=List.of(new AABB(-1,0,.44,1,2,1.4));
        var solver=new WorldContact(WorldContact.origin(0,1),1f/16,wall);
        assertTrue(solver.fit(arm,null,1));
        assertFalse(solver.fit(arm,null,1));
        assertFalse(new WorldContact(WorldContact.origin(0,1),1f/16,List.of()).fit(arm,null,1));
    }
    @Test void shoulderAndHeadFollowContact(){
        var model=new RoxyModel(true);
        var wall=List.of(new AABB(-1,0,.38,1,2,1.4));
        var solver=new WorldContact(WorldContact.origin(0,1),1f/16,wall);
        assertEquals(.38f*16,solver.forwardLimit(0,-3,13),.001f);
        model.body.z=model.head.z=-4;
        solver.brace(model);
        assertTrue(model.head.z>-1 && model.leftArm.z>0 && model.rightArm.z>0);
        assertEquals(model.head.z,model.body.z,.001f);
    }
    @Test void bracedPalmStaysOnNearSide(){
        var model=new RoxyModel(true);
        var arm=model.leftArm;
        arm.xRot=-1.44f;
        var wall=List.of(new AABB(-1,0,.49,1,2,1.4));
        var solver=new WorldContact(WorldContact.origin(0,1),1f/16,wall);
        solver.plant(arm,1);
        var elbow=arm.getChild("elbow");
        var wrist=elbow.getChild("wrist");
        assertEquals(-(float)Math.PI,arm.xRot+elbow.xRot+wrist.xRot,.001f);
        var t=WorldContact.origin(0,1);
        WorldContact.append(WorldContact.append(WorldContact.append(t,arm),elbow),wrist);
        assertEquals(.49f-1.39f/16,t.m32(),.0001f);
        assertFalse(solver.fit(arm,null,1));
    }

    @Test void lowSlabLeavesHeadFree(){
        var slab=List.of(new AABB(-1,0,.3,1,.5,1.4));
        var solver=new WorldContact(WorldContact.origin(0,1),1f/16,slab);
        assertEquals(13f,solver.forwardLimit(0,-3,13));
        assertEquals(4.8f,solver.forwardLimit(0,18,13),.001f);
    }
}
