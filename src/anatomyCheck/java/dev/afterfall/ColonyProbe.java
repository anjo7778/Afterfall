package dev.afterfall;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import static dev.afterfall.AnatomyProbe.*;
import static dev.afterfall.BloomProbe.view;
import static dev.afterfall.PlantAnatomy.*;

/** All captures are real client frames. The first three projectiles are fired by the plant AI. */
final class ColonyProbe {
    private static final int X=28,Z=-24;
    private static int origin=-1, wind=-1, heal=-1;
    private static ColonyPlant pod,sun,keeper;
    private static Survivor target;
    private static UUID keepId;
    private static int stored;
    private static float startHP;
    private static volatile int podMask,sunMask;
    static boolean active() { return origin>=0; }
    static void start(int absolute,ServerPlayer player,Bloom old) {
        // This test greenhouse hosted a carbine fight immediately before this scene.
        for (var orb:level.getEntitiesOfClass(net.minecraft.world.entity.ExperienceOrb.class,
                old.getBoundingBox().inflate(5))) orb.discard();
        old.discard();
        origin=absolute;
        player.setGameMode(GameType.SPECTATOR);
        level.setDayTime(7200);
        pod=spawn(Population.RATTLEPOD.get().create(level),X,Z,false);
        sun=spawn(Population.SUNVEIL.get().create(level),X+2.96,Z+1.27,false);
        view(player,.86,1.47,-5.19,1.33,1.36,.21);
    }
    private static void hit(ColonyPlant p,int part) {
        var front=net.minecraft.world.phys.Vec3.directionFromRotation(0,p.yBodyRot);
        var arrow=EntityType.ARROW.create(level);
        arrow.setPos(world(p,center(p,part)).add(front.scale(3)));
        arrow.setDeltaMovement(front.scale(-5));
        p.invulnerableTime=0;
        p.hurt(p.damageSources().arrow(arrow,null),2);
        require(p.lost(part),"wanted part "+part+" actual "+p.wounds()+" health "+p.getHealth());
    }
    private static void wall(boolean place) {
        for(int i=-1;i<=1;i++) for(int j=0;j<3;j++)
            level.setBlock(new BlockPos(X+i,y+j,Z-4),(place?Blocks.MOSSY_STONE_BRICKS:Blocks.AIR).defaultBlockState(),2);
    }
    static void frame(int absolute,ServerPlayer player) {
        if (GutmawProbe.active()) { GutmawProbe.frame(absolute,player); return; }
        int t=absolute-origin;
        if (t==38) shot="77-pair";
        if (t==45) view(player,-1.35,1.35,-3.14,0,.99,0);
        if (t==72) shot="78-rattle";
        if (t==79) view(player,2.74,1.48,-2.15,0,1.03,0);
        if (t==100) shot="78-angle";
        if (t==106) view(player,3.72,1.75,-2.84,2.94,1.46,1.27);
        if (t==130) shot="79-sunveil";
        if (t==138) {
            view(player,6.33,1.46,-3.68,0,1.04,-3.23);
            target=npc(Survivor.MEDIC,X,Z-6.6,false);
            startHP=target.getHealth();
            pod.setNoAi(false);
        }
        if (t<138) return;
        if (wind<0 && pod.elapsed()>=0) wind=t;
        if (wind<0) { require(t<156,"no seed warning"); return; }
        int a=t-wind;
        if (a==8) {
            require(pod.elapsed()<ColonyPlant.WINDUP && target.getHealth()==startHP,"early shot");
            shot="80-windup";
        }
        if (a==14) {
            var flying=level.getEntitiesOfClass(SeedPod.class,pod.getBoundingBox().inflate(4));
            require(flying.size()==1 && Math.abs(flying.getFirst().getX()-X)<.03,"one centered pea");
        }
        if (a==18) {
            var pods=level.getEntitiesOfClass(SeedPod.class,pod.getBoundingBox().inflate(6));
            require(pods.size()==1 && pods.getFirst().getZ()<Z-2.4,"seed flight");
            shot="81-launch";
        }
        if (a==25) {
            require(target.getHealth()==startHP-2,"pea damage "+target.getHealth()+" from "+startHP);
            log("COLONY SHOT PASS hp="+target.getHealth()+" from="+startHP);
            view(player,-2.58,1.63,-1.96,0,1.26,-.27);
        }
        if (a==40) shot="81-load";
        if (a==44) {
            var flying=level.getEntitiesOfClass(SeedPod.class,pod.getBoundingBox().inflate(4));
            require(flying.size()==1 && Math.abs(flying.getFirst().getX()-X)<.03,"second centered pea at 30 ticks");
            target.moveTo(X+2.7,y,Z-6.6,180,0);
            shot="81-kick";
        }
        if (a==56) {
            require(target.getHealth()==startHP-2,"sidestep failed");
            target.moveTo(X,y,Z-6.6,180,0);
            log("COLONY DODGE PASS");
        }
        if (a==74) {
            require(level.getEntitiesOfClass(SeedPod.class,pod.getBoundingBox().inflate(4)).size()==1,"third shot cadence");
            wall(true);
        }
        if (a==85) {
            require(target.getHealth()==startHP-2,"cover failed");
            log("COLONY COVER PASS");
            wall(false);
            view(player,1.27,1.28,-3.18,0,1.04,0);
        }
        if (a==97) {
            require(pod.elapsed()>=0 && pod.elapsed()<ColonyPlant.WINDUP,"fourth shot did not start");
            hit(pod,LAUNCHER);
            require(!pod.functional() && pod.elapsed()<0,"broken launcher did not interrupt");
        }
        if (a==110) shot="81-burst";
        if (a==141) shot="81-empty";
        if (a==254) {
            require(!pod.functional() && target.getHealth()==startHP-2,"shot after chamber destruction");
            log("COLONY INTERRUPT PASS held=157 ticks");
        }
        if (a==267) shot="81-regrown";
        if (a==285) {
            require(pod.functional() && target.getHealth()==startHP-4,"no shot after chamber regrowth");
            log("COLONY REARM PASS hp="+target.getHealth());
            pod.setNoAi(true);
            target.discard();
            // Reset health for the original two-wound Sunveil comparison.
            pod.setHealth(pod.getMaxHealth());
            view(player,-1.15,1.21,-3.22,0,.98,0);
        }
        a-=174;
        if (a==136) hit(pod,1);
        if (a==149) {
            require(pod.functional() && pod.getHealth()==10 && pod.interval()==40,"reserve pod did not slow firing");
            shot="82-split";
        }
        if (a==155) view(player,1.76,1.41,-2.94,.23,1.02,0);
        if (a==161) hit(pod,ROOT+5);
        if (a==175) shot="83-root";
        if (a==181) {
            view(player,1.27,1.58,-4.42,1.37,1.31,.31);
            sun.setNoAi(false);
        }
        if (a<181) return;
        if (heal<0 && sun.elapsed()>=0) heal=a;
        if (heal<0) { require(a<195,"no Sunveil heal");return; }
        int n=a-heal;
        if (n==4) {
            require(pod.getHealth()==10 && pod.lost(1) && pod.lost(ROOT+5),"healed organs or wrong healing amount");
            log("COLONY HEAL PASS hp=8->"+pod.getHealth()+" light="+sun.charge());
        }
        if (n==28) shot="84-heal";
        if (n==49) view(player,.25,1.92,-3.82,1.25,1.35,.58);
        if (n==76) require(pod.getHealth()==10,"healing cooldown");
        if (n==85) {
            require(pod.getHealth()==12 && pod.lost(1),"second healing pulse");
            log("COLONY PULSE PASS hp="+pod.getHealth());
        }
        if (n==106) shot="85-pulse";
        if (n==115) {
            sun.setNoAi(true);
            sun.moveTo(X+3.66,y,Z+2.58,180,0);
            sun.setYHeadRot(180);sun.setYBodyRot(180);
            view(player,1.36,1.16,-3.08,0,.97,0);
        }
        if (n==126) {
            require(!pod.lost(1) && pod.lost(ROOT+5),"regrown pod or restored root");
            log("COLONY BUD PASS");
            hit(pod,STEM);
            require(!pod.functional(),"stalk still firing");
        }
        if (n==139) shot="86-stump";
        if (n==147) {
            pod.moveTo(X-3.63,y,Z+1.41,180,0);
            sun.moveTo(X,y,Z,180,0);
            sun.setYHeadRot(180); sun.setYBodyRot(180);
            view(player,.58,2.14,-2.85,0,1.99,0);
        }
        if (n==172) shot="87-nectar";
        if (n==179) hit(sun,1);
        if (n==194) hit(sun,2);
        if (n==208) shot="88-petals";
        if (n==214) {
            require(sun.petals()==10,"lost petals");
            view(player,-1.84,1.87,-3.38,0,1.55,0);
        }
        if (n==231) hit(sun,DISK);
        if (n==242) {
            sun.setNoAi(false);
            require(!sun.functional(),"burst disk kept healing");
            shot="89-gold";
        }
        if (n==253) view(player,-.56,1.89,-2.61,0,1.87,-.1);
        if (n==277) shot="90-rupture";
        if (n==287) view(player,1.92,2.15,-4.13,0,1.16,-.27);
        if (n==332) {
            require(pod.getHealth()==10 && pod.functional() && pod.lost(ROOT+5),"stem regrowth or disk restored");
            log("COLONY STEM PASS hp="+pod.getHealth()+" petals="+sun.petals());
            hit(sun,STEM);
        }
        if (n==342) shot="91-sever";
        if (n==351) view(player,-2.46,3.56,-3.43,.1,.58,-.48);
        if (n==373) shot="92-fallen";
        if (n==377) {
            hit(sun,BULB);
            require(sun.isDeadOrDying(),"root kill");
            sunMask=sun.wounds();
            pod.moveTo(X-2.08,y,Z+.06,180,0);pod.setYHeadRot(180);pod.setYBodyRot(180);
            view(player,-2.41,1.15,-3.13,-1.98,.94,0);
        }
        if (n==403) hit(pod,2);
        if (n==408) {
            player.setGameMode(GameType.CREATIVE);
            player.connection.teleport(pod.getX(),y,Z-4.44,0,0);
        }
        if (n==426) {
            shoot(player,pod,.27,0);
            require(pod.isDeadOrDying() && pod.lost(BULB),"carbine missed root heart "+pod.wounds());
            player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,net.minecraft.world.item.ItemStack.EMPTY);
            player.setGameMode(GameType.SPECTATOR);
            view(player,-3.17,1.31,-3.23,-2.08,.74,-.21);
            podMask=pod.wounds();
            log("COLONY HEART PASS sun="+sunMask+" pod="+podMask);
        }
        if (n==439) shot="93-heart";
        if (n==448) view(player,-2.12,3.97,-4.52,-.94,.21,-.56);
        if (n==471) {
            require(sun.deathTime>24 && pod.deathTime>24,"death animation");
            shot="94-remains";
        }
        if (n==488) {
            player.setGameMode(GameType.CREATIVE);
            player.connection.teleport(12,y,13,0,0);
            priority();
        }
        if (n==522) GutmawProbe.start(absolute,player);
    }
    private static void priority() {
        keeper=spawn(Population.SUNVEIL.get().create(level),X,Z+3,false);
        var other=spawn(Population.SUNVEIL.get().create(level),X,Z+5,false);
        other.setHealth(1);
        var row=new ColonyPlant[4];
        for (int i=0;i<4;i++) {
            row[i]=spawn(Population.RATTLEPOD.get().create(level),X-3+i*2,Z-3,false);
            row[i].setHealth(8-2*i);
        }
        int reserve=keeper.charge();
        require(keeper.healColony()==3 && keeper.charge()==reserve-12,"night reserve");
        require(row[0].getHealth()==8 && row[1].getHealth()==8 && row[2].getHealth()==6
                && row[3].getHealth()==4 && other.getHealth()==1,"healer targets");
        log("COLONY PRIORITY PASS count=3 reserve="+keeper.charge());
        hit(keeper,0);
        hit(keeper,DISK);
        keepId=keeper.getUUID();
        stored=keeper.charge();
    }
    static void verify() {
        var client=net.minecraft.client.Minecraft.getInstance().level;
        require(client.getEntity(pod.getId()) instanceof ColonyPlant r && r.wounds()==podMask && r.deathTime>24
                && client.getEntity(sun.getId()) instanceof ColonyPlant s && s.wounds()==sunMask && s.deathTime>24,
                "client lost injuries");
        log("COLONY REMAINS PASS");
    }
    static void reload() {
        require(level.getEntity(keepId) instanceof ColonyPlant p && p.lost(0) && p.lost(DISK)
                && !p.functional() && p.charge()==stored,"Sunveil disk or daylight after reload");
        log("COLONY RELOAD PASS");
    }
}
