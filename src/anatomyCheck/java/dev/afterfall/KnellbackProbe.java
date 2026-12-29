package dev.afterfall;

import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import static dev.afterfall.AnatomyProbe.*;
import static dev.afterfall.KnellbackAnatomy.*;

/** Hosted client only. Exercise damage through the game's projectile pipeline and drag with real use input. */
final class KnellbackProbe {
    private static Knellback beast;
    private static Remains body;
    private static UUID saved;
    private static long remembered;

    private static void hit(boolean side,double x,double height,float power,int part) {
        var start=side?new Vec3(-2,height,x):new Vec3(x,height,-2);
        impact(start,side?new Vec3(3,0,0):new Vec3(0,0,3),power,part);
    }

    private static void impact(Vec3 start,Vec3 delta,float power,int part) {
        var arrow=EntityType.ARROW.create(level);
        arrow.setPos(beast.position().add(start));
        arrow.setDeltaMovement(delta);
        beast.invulnerableTime=0;
        beast.hurt(level.damageSources().arrow(arrow,null),power);
        log("KNELL impact slot="+part+" mask="+beast.wounds()+" hp="+beast.getHealth()+" yaw="+beast.yBodyRot);
        require(lost(beast.wounds(),part),"missing Knellback wound "+part);
    }

    static void frame(int t,ServerPlayer p) {
        if (t==1425) {
            clear();
            p.connection.teleport(-5.31,y,2.65F,-44,14);
            beast=spawn(Population.KNELLBACK.get().create(level),-3,5,false);
        }
        if (t==1453) shot="18-knell";
        if (t==1462) hit(false,-.27,1.36,5.5F,LEFT_FORK);
        if (t==1480) hit(false,-.52,.34,5.5F,leg(1,-1));
        if (t==1485) shot="19-sever";
        if (t==1500) {
            hit(true,0,1.034,6.5F,HEART);
            require(beast.isAlive() && beast.hearing()==.75 && missing(beast.wounds())==1,"living wound combination");
            p.connection.teleport(-5.95,y,4.31,-77,14);
        }
        if (t==1529) shot="20-heart";
        if (t==1534) {
            hit(true,0,1.034,8,HEART);
            require(beast.isAlive() && beast.getHealth()==5 && lost(beast.wounds(),RESERVE)
                    && beast.state()==Knellback.RECOVER
                    && level.getEntitiesOfClass(Remains.class,beast.getBoundingBox().inflate(2)).isEmpty(),
                    "reserve should interrupt death before a body is created");
            log("KNELL RESERVE PASS first lethal hit, health="+beast.getHealth());
        }
        if (t==1541) p.connection.teleport(-4.84,y,2.41,-35,17);
        if (t==1555) {
            hit(false,0,.57,8,JAW);
            require(!beast.isAlive(),"fatal jaw shot");
            body=level.getEntitiesOfClass(Remains.class,beast.getBoundingBox().inflate(2),
                    r->r.look().getUUID("source").equals(beast.getUUID())).getFirst();
            require(KnellbackAnatomy.read(body.look())==beast.wounds(),"death snapshot dropped injury");
        }
        if (t==1559) shot="21-collapse";
        if (t==1607) {
            require(beast.isRemoved() && !body.isRemoved(),"remains not independent of source");
            shot="22-rest";
        }
        if (t==1609) p.connection.teleport(-3,y,3,0,33);
        if (t==1614) p.connection.teleport(-3,y,3,0,26);
        if (t==1633) {
            log("KNELL grip="+body.grip()+" helper="+p.getId()+" body="+body.position());
            require(Remains.holding(p) && body.grip()==p.getId(),"Knellback drag input");
        }
        if (t==1656) p.connection.teleport(p.getX(),y,p.getZ(),89,28);
        if (t==1662) shot="23-haul";
        if (t==1668) p.connection.teleport(p.getX(),y,p.getZ(),0,31);
        if (t==1692) {
            log("KNELL drag z="+body.getZ()+" helper="+p.getZ());
            require(body.getZ()<3 && Remains.holding(p),"corpse grip or distance");
        }
        if (t==1708) {
            require(!Remains.holding(p) && body.grip()==0 && !body.isRemoved(),"dropped remains");
            p.connection.teleport(body.getX()-2.4,y,body.getZ()-1.67,-49,22);
        }
        if (t==1720) shot="24-blood";
        if (t==1740) {
            p.connection.teleport(0,y,0,0,10);
            beast=spawn(Population.KNELLBACK.get().create(level),0,13.5,true);
            beast.wounds(put(0,LEFT_FORK,2));
        }
        if (t==1750) {
            p.gameEvent(GameEvent.PROJECTILE_SHOOT);
            require(beast.state()==Knellback.REST,"damaged fork heard a distant shot");
            p.connection.teleport(0,y,5,0,10);
        }
        if (t==1762) {
            p.gameEvent(GameEvent.PROJECTILE_SHOOT);
            require(beast.state()==Knellback.WARN,"failed to hear nearby shot");
        }
        if (t==1795) {
            require(body.isRemoved(),"expired Knellback");
            require(beast.state()==Knellback.RUSH,"failed to rush");
            long mask=beast.wounds();
            for (int slot:new int[]{0,1,3,4}) mask=put(mask,slot,2);
            beast.wounds(mask);
            require(beast.state()==Knellback.RECOVER && beast.crippled(),"rush not interrupted");
            log("KNELL hearing and interrupted rush PASS");
            beast.setNoAi(true);
            beast.moveTo(-3,y,6,180,0);
            beast.setYBodyRot(180);
            beast.setYHeadRot(180);
            p.connection.teleport(-5.9,y,6.8,-105,19);
        }
        if (t==1807) {
            hit(true,.41,.821,7,GUT);
        }
        if (t==1821) {
            hit(true,.27,.70,7,RESERVE);
            saved=beast.getUUID();
            remembered=beast.wounds();
        }
        if (t==1836) shot="25-gut";
        if (t==1850) {
            require(beast.isAlive(),"persistence fixture died");
            log("KNELL DRAG PASS");
            mobs.remove(beast); // Keep the wounded creature in the save while staging the next cases.
            clear();
            beast=spawn(Population.KNELLBACK.get().create(level),3,10,false);
            p.connection.teleport(.98,y,9.42,-74,19);
        }
        if (t==1864) hit(true,-.32,.76,6.1F,LEFT_LUNG);
        if (t==1876) {
            hit(true,-.28,.968,6.1F,LEFT_SAC);
            require(beast.endurance()==27 && Math.abs(beast.hearing()-.7)<.001,"one lung and sac");
        }
        if (t==1895) shot="26-air";
        if (t==1904) impact(new Vec3(2,.74,-.29),new Vec3(-3,0,0),6.1F,RIGHT_LUNG);
        if (t==1916) {
            impact(new Vec3(2,.95,-.28),new Vec3(-3,0,0),6.1F,RIGHT_SAC);
            require(beast.isAlive() && beast.endurance()==12 && Math.abs(beast.hearing()-.4)<.001
                    && lost(beast.wounds(),RESERVE),"paired breathing and resonance injuries");
            p.setGameMode(GameType.SPECTATOR);
            p.connection.teleport(1.63,y+1.45,11.44,-136,47);
        }
        if (t==1938) shot="27-reserve";
        if (t==1949) {
            clear();
            beast=spawn(Population.KNELLBACK.get().create(level),7,7,false);
            p.connection.teleport(8.21,y+1.96,5.84,52,55);
        }
        if (t==1961) hit(false,0,1.32,7,NERVE);
        if (t==1979) shot="28-nerve";
        if (t==1985) {
            impact(new Vec3(0,2,.36),new Vec3(0,-3,0),7,SPINE);
            p.connection.teleport(8.18,y+1.42,8.91,148,46);
        }
        if (t==2007) shot="29-spine";
        if (t==2020) {
            clear();
            beast=spawn(Population.KNELLBACK.get().create(level),1,14,false);
            p.connection.teleport(3.04,y-.62,14.89,114,10);
        }
        if (t==2035) {
            impact(new Vec3(2,.73,.26),new Vec3(-3,0,0),7,STOMACH);
            require(beast.downtime()==150,"stomach recovery");
        }
        if (t==2040) shot="30-spill";
        if (t==2060) shot="31-stomach";
        if (t==2074) {
            clear();
            p.setGameMode(GameType.CREATIVE);
            p.connection.teleport(0,y,4,0,0);
            log("KNELL ORGAN PASS");
            // Continue with the scavenger scenes before saving the world.
        }
    }

    static void reload() {
        require(level.getEntity(saved) instanceof Knellback k && k.wounds()==remembered
                && k.crippled() && lost(k.wounds(),RESERVE) && k.hearing()==.75,"Knellback save/rejoin");
        log("KNELL RELOAD PASS mask="+remembered);
    }

    static void verify(String name) {
        try {
            for (var entry:((Map<?,?>)read(null,"bodies")).entrySet()) {
                if (!(entry.getKey() instanceof Knellback k)) continue;
                var b=entry.getValue();
                var rig=(KnellbackRig)read(b,"knell");
                if (name.equals("22-rest")) {
                    var mirror=RemainsRenderer.mirror((Remains)read(b,"remains"));
                    require(mirror instanceof Knellback late && late.wounds()==k.wounds()
                            && late.getUUID().equals(k.getUUID()) && !late.isAddedToLevel(),"late observer appearance");
                }
                require(rig!=null && rig.legs[leg(1,-1)]==null && lost(k.wounds(),LEFT_FORK)
                        && lost(k.wounds(),RESERVE) && lost(k.wounds(),JAW) && lost(k.wounds(),HEART),"restored amputated joint");
                float lift=(float)read(b,"lift");
                boolean held=name.equals("23-haul");
                require(held?lift>.75:lift<.12,"incorrect grip at "+name);
                int legs=0;
                double error=0;
                for (var l:rig.legs) if (l!=null) {
                    legs++;
                    error=Math.max(error,Math.abs(l.root.pos.distanceTo(l.knee.pos)-l.upper));
                    error=Math.max(error,Math.abs(l.knee.pos.distanceTo(l.ankle.pos)-l.lower));
                    error=Math.max(error,Math.abs(l.ankle.pos.distanceTo(l.claw.pos)-l.tip));
                    require(l.claw.pos.y<=23.01 && l.knee.pos.y<=22.01,"floor penetration");
                }
                log("KNELL rig "+name+" legs="+legs+" lift="+lift+" maxError="+error+" px");
                require(legs==5 && error<1.4,"unconstrained limb");
                if (held) require(read(b,"trail")!=null && rig.pitch(1)<-.2F,"no lift or smear");
                return;
            }
            require(false,"no visible Knellback body at "+name);
        } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
    }
}
