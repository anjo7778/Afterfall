package dev.afterfall.client;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.afterfall.client.SurvivorMotion.*;

class SurvivorMotionTest {
    @Test void freeHandTracksABowOnEitherSide(){
        var rig=new RoxyModel<>(false);
        for(int sign:new int[]{-1,1}){
            var lead=sign<0?rig.rightArm:rig.leftArm;
            var support=sign<0?rig.leftArm:rig.rightArm;
            lead.setPos(5*sign,1.47f,-2.03f);
            lead.setRotation(-1.53f,sign*.16f,-sign*.06f);
            var elbow=lead.getChild("elbow");
            elbow.setRotation(-.08f,0,0);
            elbow.getChild("wrist").setRotation(0,-sign*Grip.Kind.BOW.turn,0);
            support.setPos(-5*sign,2,0);
            float last=-20;
            for(int i=0;i<=10;i++){
                float pull=i/10f;
                Grip.drawString(lead,support,sign,pull);
                var grip=ViewTest.wrist(support).transformPosition(new org.joml.Vector3f(0,2.42f,0));
                var string=ViewTest.wrist(lead).transformPosition(new org.joml.Vector3f(0,-3.46f-2.38f*pull,Grip.Kind.BOW.z));
                assertTrue(grip.z>=last && grip.z< -3f,"hand should pull back in front of the chest");
                assertTrue(grip.distance(string)<1.5f,grip+" "+string);
                last=grip.z;
            }
        }
    }

    @Test void standaloneMeshesUseAdultScale(){
        assertFalse(new RoxyModel<>(false).young);
        assertFalse(new RoxyModel<>(true).young);
    }

    @Test void useProgressLiftsAndLowersWithoutOvershooting(){
        assertEquals(0,Grip.useLift(0,30));
        assertEquals(.5f,Grip.useLift(2.5f,29.5f));
        assertEquals(1,Grip.useLift(16,16));
        assertEquals(.5f,Grip.useLift(30.5f,1.5f));
        assertEquals(0,Grip.useLift(32,0));
    }

    @Test void theBlockSitsOnTopOfThePalmInBothHands(){
        var rig=new RoxyModel<>(false);
        var k=Grip.Kind.BLOCK;
        for(int sign:new int[]{-1,1}){
            var arm=sign<0?rig.rightArm:rig.leftArm;
            var side=sign<0?net.minecraft.world.entity.HumanoidArm.RIGHT:net.minecraft.world.entity.HumanoidArm.LEFT;
            var hand=arm.getChild("elbow").getChild("wrist");
            hand.yRot=-sign*k.turn;
            FirstPersonHands.rigPosition(arm,sign,6.29f,3.46f,14.95f,-1.65f,-sign*.46f,0);
            var stack=new com.mojang.blaze3d.vertex.PoseStack();
            stack.scale(-1,-1,1);
            rig.toWrist(side,stack);
            var origin=stack.last().pose().getTranslation(new org.joml.Vector3f());
            Grip.orient(stack,k,side);
            var block=stack.last().pose().getTranslation(new org.joml.Vector3f());
            assertEquals(-3.46f/16,origin.y,.0001f);
            assertTrue(block.y>origin.y && Math.abs(block.x)>.20f,origin+" "+block);
        }
    }

    @Test void oppositeLegsReachTheSamePointHalfACycleApart(){
        var m=new RoxyModel<>(false);
        for(int i=0;i<64;i++){
            float phase=i*.1f;
            leg(m.leftLeg,1,phase,1,1,0,1,0,0);
            leg(m.rightLeg,-1,phase+(float)Math.PI,1,1,0,1,0,0);
            assertEquals(m.leftLeg.y,m.rightLeg.y,.002f);
            assertEquals(m.leftLeg.xRot,m.rightLeg.xRot,.002f);
            assertEquals(m.leftLeg.getChild("knee").xRot,m.rightLeg.getChild("knee").xRot,.002f);
            assertTrue(m.leftLeg.y>=10.46f && m.leftLeg.y<=13.74f);
        }
    }

    @Test void bendAndLiftChangeWithTravel(){
        var m=new RoxyModel<>(false);
        var thigh=m.leftLeg;
        var knee=thigh.getChild("knee");
        leg(thigh,1,0,1,0,0,1,0,0);
        float forward=thigh.xRot;
        leg(thigh,1,0,1,0,0,-1,0,0);
        assertTrue(forward>0 && thigh.xRot<0);
        leg(thigh,1,0,1,0,1,0,0,0);
        assertTrue(thigh.zRot>.3f);
        leg(thigh,1,0,0,0,0,0,1,0);
        assertTrue(knee.xRot>.8f);
        leg(m.rightLeg,-1,0,1,1,0,1,0,1);
        assertTrue(m.rightLeg.xRot<-.7f);
    }

    @Test void slashAffectsOnlyStrikingSideAndEndsAtRest(){
        var m=new RoxyModel<>(false);
        float x=m.rightArm.xRot;
        float off=m.leftArm.xRot;
        strike(m.rightArm,-1,0);
        strike(m.rightArm,-1,1);
        assertEquals(x,m.rightArm.xRot);
        strike(m.rightArm,-1,.6f);
        assertTrue(m.rightArm.xRot<x-1);
        assertEquals(off,m.leftArm.xRot);
    }
}
