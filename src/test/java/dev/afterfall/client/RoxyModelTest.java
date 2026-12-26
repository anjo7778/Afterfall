package dev.afterfall.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class RoxyModelTest {
    @Test void expressionAndLayerReset(){
        for(boolean dead:new boolean[]{false,true}){
            var model=new RoxyModel(dead);
            var eyes=model.head.getChild("eyes");
            var mouth=model.head.getChild("mouth");
            model.expression(48,90,0,false);
            assertEquals(!dead,model.head.getChild("closed").visible);
            assertTrue(dead?eyes.yScale>.8f:eyes.yScale<.1f);
            assertEquals(dead,mouth.visible);
            model.expression(60,-90,1,true);
            assertEquals(1f,eyes.yScale);
            assertTrue(eyes.visible);
            assertFalse(model.head.getChild("closed").visible);
            assertTrue(mouth.visible);
            float height=mouth.yScale;
            model.expression(68,0,0,false);
            assertNotEquals(height,mouth.yScale);
            assertEquals(dead,mouth.visible);
            for(String outfit:new String[]{"hoodie","tank","racing"}){
                model.wear(outfit);
                assertEquals(outfit.equals("hoodie"),model.body.getChild("hoodie").visible);
                assertEquals(outfit.equals("racing"),model.body.getChild("racing").visible);
                assertEquals(outfit.equals("hoodie"),model.leftArm.getChild("elbow").getChild("hoodie").visible);
                assertEquals(outfit.equals("racing"),model.rightArm.getChild("racing").visible);
            }
        }
    }

    @Test void bakeBothAppearances() throws Exception {
        for(boolean dead : new boolean[]{false,true}) {
            var root = RoxyModel.mesh(dead);
            var model = new RoxyModel(dead);
            assertNotNull(model.leftArm);
            assertNotNull(model.rightLeg);
            for (String side : new String[]{"left","right"}) {
                assertNotNull(root.getChild(side+"_arm").getChild("elbow"));
                assertNotNull(root.getChild(side+"_leg").getChild("knee"));
            }
            var head = model.head;
            assertNotNull(head.getChild("eyes"));
            head.xScale=head.yScale=head.zScale=1.085f;
            if(!dead) {
                model.head.zRot = -.055f;
                model.rightArm.zRot = .55f;
                model.rightArm.getChild("elbow").zRot = -1.25f;
                model.rightArm.getChild("elbow").xRot = -.43f;
                model.leftArm.zRot = -.14f;
            } else {
                model.head.zRot = .21f;
                model.head.xRot = .14f;
                model.rightArm.xRot = -.14f;
                model.rightArm.zRot=.15f;
                model.leftArm.xRot = -1.07f;
                model.leftArm.getChild("elbow").xRot = -.51f;
            }
            var vertices = new StringBuilder();
            model.renderToBuffer(new PoseStack(), new VertexConsumer() {
                public VertexConsumer addVertex(float x,float y,float z) {
                    assertTrue(Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z));
                    vertices.append(x).append(' ').append(y).append(' ').append(z).append(' ');
                    return this;
                }
                public VertexConsumer setUv(float u,float v) {
                    assertTrue(u>=0 && u<=1 && v>=0 && v<=1);
                    vertices.append(u).append(' ').append(v).append('\n');
                    return this;
                }
                public VertexConsumer setColor(int r,int g,int b,int a){return this;}
                public VertexConsumer setUv1(int u,int v){return this;}
                public VertexConsumer setUv2(int u,int v){return this;}
                public VertexConsumer setNormal(float x,float y,float z){
                    assertEquals(1f,x*x+y*y+z*z,.003f);
                    return this;
                }
            }, 0, 0, -1);
            assertTrue(vertices.toString().lines().count() > 4800);
            Path output = Files.createDirectories(Path.of("build","roxy"));
            Files.writeString(output.resolve(dead?"turned.txt":"human.txt"),vertices);
        }
    }

    @Test void curvedFabricHasSmoothSymmetricProfile(){
        for(float y=0;y<10;y+=.125f)for(float x=0;x<3.5f;x+=.125f){
            float depth=Tailoring.profile(x,y,true);
            assertTrue(Float.isFinite(depth) && depth>=0 && depth<1.5f);
            assertEquals(depth,Tailoring.profile(-x,y,true),.0001f);
            assertEquals(0f,Tailoring.profile(x,y,false));
            assertTrue(Math.abs(depth-Tailoring.profile(x,y+.125f,true))<.16f);
        }
        assertEquals(0f,Tailoring.profile(0,8,true));
        assertTrue(Tailoring.profile(1.3f,4.1f,true)>Tailoring.profile(0,4.1f,true));
        assertTrue(Tailoring.profile(1.3f,4.1f,true)>Tailoring.profile(2.6f,4.1f,true));
    }

    @Test void fabricLagsAndSettles(){
        var light=new ClothMotion.Chain();
        var heavy=new ClothMotion.Chain();
        light.step(2,.8f);
        heavy.step(2,1.8f);
        assertTrue(light.sample(1,1)>heavy.sample(1,1));
        assertEquals(0f,light.sample(1,0));
        assertEquals(0f,light.sample(0,1));
        for(int i=0;i<240;i++){
            light.step(i%2==0?4:-4,.8f);
            for(int j=1;j<5;j++)assertTrue(Math.abs(light.offset[j]-light.offset[j-1])<.951f);
        }
        for(int i=0;i<100;i++)light.step(0,.8f);
        assertEquals(0f,light.sample(1,1),.001f);
    }

    @Test void fingersCurlAndRelease(){
        for(boolean dead:new boolean[]{false,true}){
            var model=new RoxyModel(dead);
            for(int side:new int[]{-1,1}){
                var arm=side<0?model.rightArm:model.leftArm;
                var wrist=arm.getChild("elbow").getChild("wrist");
                RoxyModel.handPose(arm,side,dead,false,false,0,0,11,0);
                float start=wrist.getChild("index").xRot;
                assertNotNull(wrist.getChild("thumb").getChild("tip"));
                RoxyModel.handPose(arm,side,dead,true,false,0,0,11,0);
                for(String finger:new String[]{"index","middle","ring","little"}){
                    var root=wrist.getChild(finger);
                    var mid=root.getChild("middle");
                    assertTrue(root.xRot>start && mid.xRot>root.xRot);
                    assertTrue(mid.getChild("tip").xRot>0);
                }
                RoxyModel.handPose(arm,side,dead,false,false,0,0,11,0);
                assertEquals(start,wrist.getChild("index").xRot,.0001f);
                assertTrue(side*wrist.getChild("thumb").zRot>0);
            }
        }
    }

    @Test void asymmetricGaitAndReach(){
        var model=new RoxyModel(true);
        float left=0,right=0;
        for(int i=0;i<200;i++){
            UndeadGait.reset(model);
            UndeadGait.pose(model,i*.08f,.45f,i*.08f,false,0,true,true,true);
            left=Math.max(left,model.leftLeg.getChild("knee").xRot);
            right=Math.max(right,model.rightLeg.getChild("knee").xRot);
            assertTrue(model.body.z<0 && Float.isFinite(model.head.y));
        }
        assertTrue(right>left*2);
        UndeadGait.pose(model,0,0,0,false,0,true,true,true);
        float relaxed=model.rightArm.xRot;
        UndeadGait.pose(model,0,0,0,true,.5f,true,true,true);
        assertTrue(model.rightArm.xRot<relaxed-1);
        UndeadGait.reset(model);
        assertEquals(0f,model.head.zRot);
        assertEquals(0f,model.leftArm.z);
        assertEquals(12f,model.rightLeg.y);
    }
}
