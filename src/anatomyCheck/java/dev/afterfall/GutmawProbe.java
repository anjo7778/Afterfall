package dev.afterfall;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.phys.Vec3;
import static dev.afterfall.AnatomyProbe.*;
import static dev.afterfall.GutmawAnatomy.*;

/** A separate, disposable irrigation court. No saved player world or external resource packs. */
final class GutmawProbe {
    private static final int X=1,Z=-25;
    private static int origin=-1,catchTick=-1,escaped=-1;
    private static Gutmaw trap,second;
    private static Survivor medic;
    private static Infected walker,crawler,rescued;
    private static UUID saved;
    private static volatile int finalMask;
    static volatile boolean sneak;
    static volatile boolean sideCamera,showHud;
    private static int pulses;
    private static boolean inside,escapedInside;
    private static Survivor patient;
    static boolean active() { return origin>=0; }

    private static void put(int x,int dy,int z,Block type) {
        var state=type.defaultBlockState();
        if (type instanceof LeavesBlock) state=state.setValue(LeavesBlock.PERSISTENT,true);
        level.setBlock(new BlockPos(X+x,y+dy,Z+z),state,2);
    }
    private static void court() {
        level.setDayTime(8400);
        for(int x=-11;x<=11;x++) for(int z=-10;z<=10;z++) {
            int r=Math.floorMod(x*13+z*17+x*z*5,29);
            boolean inside=x*x+z*z<6;
            put(x,-1,z,inside?(r%3==0?Blocks.ROOTED_DIRT:Blocks.MOSS_BLOCK):
                    Math.abs(x)==4?Blocks.WEATHERED_CUT_COPPER:
                    r<4?Blocks.CRACKED_STONE_BRICKS:r<8?Blocks.ANDESITE:r<13?Blocks.MOSSY_STONE_BRICKS:
                    r<16?Blocks.POLISHED_TUFF:Blocks.STONE_BRICKS);
            if (Math.abs(x)!=10 && Math.abs(z)!=9) continue;
            boolean column=x%4==0 && Math.abs(z)==9 || z%4==0 && Math.abs(x)==10;
            for(int i=0;i<=7;i++) {
                put(x,i,z,column||i==6?Blocks.TUFF_BRICKS:i==0?Blocks.MOSSY_COBBLESTONE:i==1?
                        Blocks.CHISELED_TUFF_BRICKS:i==5?Blocks.OXIDIZED_COPPER:r%3==0?Blocks.IRON_BARS:Blocks.CYAN_STAINED_GLASS);
                if (i<6 && (r+i)%6!=0) put(x+Integer.signum(x),i,z+Integer.signum(z),Blocks.SPRUCE_LEAVES);
            }
        }
        for(int i=-8;i<=8;i++) {
            if (i%4==0) {
                for(int h=0;h<7;h++) put(i,h,7,Blocks.STRIPPED_DARK_OAK_LOG);
                put(i,3,6,Blocks.WEATHERED_CUT_COPPER_SLAB);
                put(i,4,6,Blocks.LANTERN);
            } else {
                put(i,0,7,Blocks.TUFF_BRICKS);
                put(i,1,7,Blocks.AZALEA_LEAVES);
                if (i%2!=0) put(i,2,7,Blocks.FLOWERING_AZALEA_LEAVES);
                for(int h=7;h>4+i%2;h--) put(i,h,7,Blocks.OAK_LEAVES);
            }
            if (i%4==0) for(int k=-8;k<=8;k++) put(i,8,k,Blocks.WEATHERED_COPPER);
            for(int s:new int[]{1,-1}) {
                if (Math.abs(i)<3) continue;
                put(7*s,0,i,Blocks.MOSSY_COBBLESTONE);
                put(7*s,1,i,i%3==0?Blocks.LANTERN:Blocks.AZALEA_LEAVES);
            }
        }
    }
    private static void view(ServerPlayer p,double x,double h,double z,double tx,double th,double tz) {
        PallbearerProbe.view(p,X+x,h,Z+z,X+tx,th,Z+tz);
    }
    private static void wall(boolean up) {
        for(int x=-1;x<=1;x++) for(int h=0;h<3;h++) put(x,h,-3,up?Blocks.STONE_BRICKS:Blocks.AIR);
    }
    private static Gutmaw spawnTrap() { return spawn(Population.GUTMAW.get().create(level),X,Z,false); }
    static void start(int absolute,ServerPlayer p) {
        origin=absolute;
        p.setGameMode(GameType.SPECTATOR);
        view(p,-1.53,2.09,-5.18,0,1.77,0);
        court();
        trap=spawnTrap();
    }
    private static void hit(int part) {
        var arrow=EntityType.ARROW.create(level);
        Vec3 front=Vec3.directionFromRotation(0,trap.yBodyRot);
        Vec3 point=part==TONGUE?tongue(trap.head(0),trap.tip(1),.29):center(trap,part);
        arrow.setPos(world(trap,point).add(front.scale(3)));
        arrow.setDeltaMovement(front.scale(-5));
        trap.invulnerableTime=0;
        trap.hurt(trap.damageSources().arrow(arrow,null),3);
        require(trap.lost(part),"Gutmaw expected "+part+" wounds="+trap.wounds()+" open="+trap.openness(0));
    }
    static void frame(int absolute,ServerPlayer p) {
        int t=absolute-origin;
        if (t==51) shot="95-maw";
        if (t==56) view(p,4.37,2.23,-2.73,0,1.78,0);
        if (t==82) shot="96-side";
        if (t==90) {
            wall(true);
            medic=npc(Survivor.MEDIC,X,Z-4.75,false);
            trap.setNoAi(false);
        }
        if (t==124) {
            require(trap.mode()==Gutmaw.IDLE && medic.getHealth()==20,"attack through cover");
            log("GUTMAW COVER PASS");
            wall(false);
        }
        if (t==142) {
            require(trap.mode()==Gutmaw.WARN,"no warning behind cleared wall");
            medic.moveTo(X+2.2,y,Z-4.5,180,0);
        }
        if (t==170) {
            require(trap.mode()==Gutmaw.REST && medic.getHealth()==20 && trap.captive()==0,"sidestep");
            log("GUTMAW DODGE PASS");
            medic.moveTo(X,y,Z-4.75,180,0);
            view(p,-1.81,2.24,-4.89,0,1.85,0);
        }
        if (t>180 && catchTick<0 && trap.mode()==Gutmaw.WARN) catchTick=t;
        if (t<180 || catchTick<0) { require(t<252,"no second warning");return; }
        int a=t-catchTick;
        if (a==18) shot="97-gape";
        if (a==19) view(p,5.36,1.99,-2.8,0,1.42,-2.19);
        if (a==30) shot="98-lash";
        if (a==35) {
            require(trap.captive()==medic.getId(),"no capture");
            log("GUTMAW GRAB PASS distance="+trap.distanceTo(medic));
        }
        if (a==42) shot="99-reel";
        if (a==46) view(p,4.89,1.87,-2.96,0,1.81,-1.19);
        if (a==62) {
            require(trap.mode()==Gutmaw.GULP && trap.captive()==medic.getId(),"medic lift "+trap.mode());
            shot="100-bite";
        }
        if (a==65) {
            hit(TONGUE);
            require(trap.captive()==0 && medic.isAlive() && trap.reach()<2 && trap.canBite(),"cut did not release");
            log("GUTMAW RESCUE PASS hp="+medic.getHealth()+" reach="+trap.reach());
        }
        if (a==78) shot="101-cut";
        if (a==87) {
            medic.discard();
            view(p,-1.17,2.22,-4.83,0,1.81,-.27);
        }
        if (a==107) shot="102-rupture";
        if (a==114) {
            trap.setNoAi(true);
            saved=trap.getUUID();
            trap.moveTo(X+5.35,y,Z+4.8,180,0);
            trap=spawnTrap();
            p.setGameMode(GameType.SURVIVAL);
            p.connection.teleport(X,y,Z-4.72,0,0);
            p.setHealth(p.getMaxHealth()); p.removeAllEffects();p.onUpdateAbilities();
        }
        if (a==133) trap.setNoAi(false);
        if (a>=133 && escaped<0) {
            if (trap.captive()==p.getId()) sneak=true;
            if (sneak && trap.mode()==Gutmaw.REST) {
                require(p.isShiftKeyDown() && p.getHealth()==p.getMaxHealth(),"escape was not player crouch");
                log("GUTMAW STRUGGLE PASS hp="+p.getHealth());
                sneak=false;escaped=a;
                // Spectators see the translucent death animation of invisible mobs.
                p.setGameMode(GameType.CREATIVE);
                trap.discard();trap=spawnTrap();
                view(p,5.44,1.62,-3.16,0,1.98,-1.57);
            }
            require(a<225,"struggle did not complete mode="+trap.mode()+" sneak="+sneak+" distance="+trap.distanceTo(p));
        }
        if (escaped<0) return;
        int n=a-escaped;
        if (n<564) { people(n,p);return; }
        if (n<760) { crowd(n-564,p);return; }
        n-=760;
        if (n==2) {
            walker=zombie(Strain.WALKER,X,Z-4.22,false);
            walker.setYRot(0);walker.setYBodyRot(0);walker.setYHeadRot(0);
            require(!walker.crawling() && walker.getHealth()==20,"standing walker setup");
            trap.setHealth(26);
        }
        if (n==21) trap.setNoAi(false);
        if (n>=10 && n<=158 && n%2==0) shot="standing-"+(100+n);
        if (n==93) {
            shot="103-feed";
            require(walker.liftingMaw()==trap && !walker.crawling() && !walker.isInvisible()
                    && walker.getY()>y+1 && walker.getHealth()==20,"standing lift failed "+trap.mode()+" y="+walker.getY());
            log("GUTMAW STANDING PASS height="+(walker.getY()-y)+" hp="+walker.getHealth());
        }
        if (n==126) {
            require(trap.mode()==Gutmaw.DIGEST && !walker.isAlive() && trap.captive()==0,"did not eat infected, mode="+trap.mode());
            require(level.getEntitiesOfClass(Remains.class,trap.getBoundingBox().inflate(6),
                    r->r.look().getInt("id")==walker.getId()).isEmpty(),"duplicate meal corpse");
            log("GUTMAW WHOLE PASS no duplicate walker remains");
        }
        if (n==160) {
            p.setGameMode(GameType.SPECTATOR);
            view(p,.89,1.83,-5.08,0,1.74,-.21);
        }
        if (n==178) shot="104-digest";
        if (n==255) {
            require(trap.mode()==Gutmaw.IDLE && trap.getHealth()==30,"meal recovery "+trap.getHealth()+" mode="+trap.mode());
            log("GUTMAW DIGEST PASS hp="+trap.getHealth());
            // The nearby Fresh can be acquired again as soon as digestion ends.
            // Start its independent jaw-rescue check only after verifying recovery.
            trap.setNoAi(true);
            second=spawn(Population.GUTMAW.get().create(level),X-5.1,Z,true);
            rescued=zombie(Strain.FRESH,X-5.1,Z-4.22,false);
        }
        n-=95;
        if (n==230) {
            require(rescued.liftingMaw()==second && rescued.getY()>y+1,"fresh not lifted");
            rescued.setNoAi(false);
            second.injure(1<<LOWER);
            require(second.captive()==0 && rescued.liftingMaw()==null,"jaw failed to release fresh");
        }
        if (n==252) {
            require(rescued.isAlive() && !rescued.isInvisible() && rescued.getY()<y+.3
                    && second.mode()==Gutmaw.REST,"standing drop failed");
            log("GUTMAW FRESH PASS hp="+rescued.getHealth());
            rescued.discard();second.discard();
        }
        n-=32;
        if (n==223) {
            trap.setHealth(26);
            crawler=zombie(Strain.CRAWLER,X,Z-4.22,false);
            crawler.setYRot(0);crawler.setYBodyRot(0);crawler.setYHeadRot(0);
            view(p,-5.64,2.11,-3.26,0,1.84,-1.76);
        }
        if (n<223) return;
        if (n<473) { sequence(n-223);return; }
        n-=250;
        if (n==223) {
            require(trap.mode()==Gutmaw.IDLE && trap.getHealth()==30,"crawler digest "+trap.getHealth());
            trap.setNoAi(true);
            view(p,-2.26,1.13,-3.24,-.36,.89,-.08);
        }
        if (n==241) hit(SAC_L);
        if (n==254) shot="105-gland";
        if (n==260) view(p,2.17,1.51,-3.17,.33,.82,-.23);
        if (n==270) hit(ROOT+5);
        if (n==283) shot="106-root";
        if (n==290) view(p,2.12,2.02,-4.76,0,1.75,-.05);
        if (n==302) hit(LOWER);
        if (n==316) shot="107-jaw";
        if (n==323) view(p,1.18,1.09,-2.96,0,.94,-.47);
        if (n==336) hit(GUT);
        if (n==355) {
            require(trap.biteDamage()==3 && !trap.canBite() && trap.getHealth()==18,"anatomy hp="+trap.getHealth());
            log("GUTMAW WOUNDS PASS mask="+trap.wounds()+" hp="+trap.getHealth());
            shot="108-gut";
        }
        if (n==366) {
            p.setGameMode(GameType.CREATIVE);
            p.connection.teleport(X,y,Z-4.83,0,0);
        }
        if (n==384) {
            shoot(p,trap,.31,0);
            require(trap.lost(HEART) && trap.isDeadOrDying(),"heart shot mask="+trap.wounds()+" hp="+trap.getHealth());
            finalMask=trap.wounds();
            log("GUTMAW HEART PASS mask="+finalMask);
            p.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            p.setGameMode(GameType.SPECTATOR);
            view(p,-1.33,1.51,-3.62,0,.97,-.31);
        }
        if (n==397) shot="109-heart";
        if (n==407) view(p,2.33,3.71,-4.29,0,.52,-.3);
        if (n==438) shot="110-husk";
        if (n==455) {
            p.setGameMode(GameType.CREATIVE);
            p.connection.teleport(12,y,13,0,0);
        }
        if (n==486) stage="leave";
    }
    private static void people(int t,ServerPlayer p) {
        if (t==2) {
            medic=npc(Survivor.MEDIC,X,Z-4.22,false);
            medic.setYRot(0);medic.setYBodyRot(0);medic.setYHeadRot(0);
        }
        if (t==21) trap.setNoAi(false);
        if (t>=10 && t<=166 && t%2==0) shot="medic-"+(100+t);
        if (t==93) require(trap.mode()==Gutmaw.GULP && medic.getY()>y+1 && medic.isAlive(),"medic rising");
        if (t==126) {
            require(trap.mode()==Gutmaw.INSIDE && trap.captive()==medic.getId() && medic.isAlive()
                    && !medic.isInvisible(),"medic inside "+trap.mode());
            log("GUTMAW MEDIC PASS hp="+medic.getHealth());
        }
        if (t==145) {
            hit(GUT);
            require(trap.captive()==0 && !trap.canBite() && medic.isAlive() && !FieldRescue.down(medic)
                    && medic.getHealth()<20,"belly rescue "+medic.getHealth());
            log("GUTMAW RUPTURE PASS hp="+medic.getHealth());
        }
        if (t==160) require(medic.distanceTo(trap)>1.4,"rescued medic still in the roots");
        if (t==170) {
            medic.discard();trap.discard();trap=spawnTrap();
            p.setGameMode(GameType.SURVIVAL);
            p.connection.teleport(X,y,Z-4.22,90,0);
            p.setHealth(p.getMaxHealth());p.removeAllEffects();
            sideCamera=true;
        }
        if (t==191) trap.setNoAi(false);
        if (t>=180 && t<=338 && t%2==0) shot="player-"+(t-70);
        if (t>=191 && !escapedInside) {
            if (trap.mode()==Gutmaw.INSIDE && trap.captive()==p.getId()) {
                if (!inside) log("GUTMAW PLAYER PASS hp="+p.getHealth()+" height="+(p.getY()-y));
                inside=true;
                if (trap.elapsed()>=5) sneak=true;
            }
            if (sneak && trap.mode()==Gutmaw.REST) {
                require(p.isShiftKeyDown() && p.isAlive() && !p.isInvisible() && !FieldRescue.down(p)
                        && trap.captive()==0,"player escape");
                escapedInside=true;sneak=false;
                log("GUTMAW ESCAPE PASS hp="+p.getHealth());
            }
            if (t%10==0) log("player capture t="+t+" mode="+trap.mode()+" pos="+p.position());
        }
        if (t==196) {
            second=spawn(Population.GUTMAW.get().create(level),X-5.1,Z+4.15,true);
            patient=npc(Survivor.MEDIC,X-5.1,Z-.07,false);
            patient.setHealth(1);
        }
        if (t==344) {
            sideCamera=false;
            require(inside && escapedInside,"survival player did not swallow and escape");
            require(FieldRescue.down(patient) && patient.isAlive() && !patient.isInvisible()
                    && second.captive()==0,"rescue downed patient "+second.mode());
            log("GUTMAW DOWN PASS hp="+patient.getHealth());
            trap.discard();second.discard();patient.discard();
            trap=spawnTrap();
            p.connection.teleport(X,y,Z-4.22,0,0);
            p.setHealth(p.getMaxHealth());p.removeAllEffects();
            p.getFoodData().setFoodLevel(16);
            showHud=true;
        }
        if (t==365) trap.setNoAi(false);
        if (t>=400 && t<=538 && t%2==0) shot="belly-"+(t-300);
        if (t>=365 && t<540 && trap.mode()==Gutmaw.INSIDE) {
            if (trap.elapsed()%20==19) pulses++;
        }
        if (t==540) {
            require(pulses==3 && p.isAlive() && !p.isInvisible() && p.getHealth()<p.getMaxHealth()
                    && !FieldRescue.down(p) && trap.mode()==Gutmaw.REST && trap.captive()==0,
                    "timed release hp="+p.getHealth()+" windows="+pulses+" mode="+trap.mode());
            log("GUTMAW TIMED PASS hp="+p.getHealth());
            showHud=false;
            p.setGameMode(GameType.CREATIVE);
            p.setHealth(p.getMaxHealth());p.getFoodData().setFoodLevel(20);
            trap.discard();trap=spawnTrap();
            view(p,5.44,1.62,-3.16,0,1.98,-1.57);
        }
    }
    private static final Survivor[] party=new Survivor[5];
    private static void crowd(int t,ServerPlayer p) {
        if (t==1) {
            view(p,5.59,2.46,-4.64,0,1.92,-1.92);
            party[0]=npc(Survivor.MEDIC,X,Z-3.55,false);
            party[1]=npc(Survivor.MEDIC,X-.84,Z-3.84,false);
            party[2]=npc(Survivor.MEDIC,X+.84,Z-3.84,false);
            party[3]=npc(Survivor.MEDIC,X,Z-4.51,false);
            party[4]=npc(Survivor.MEDIC,X+.78,Z-4.84,false);
            for(var actor:party) { actor.setYRot(0);actor.setYBodyRot(0);actor.setYHeadRot(0); }
        }
        if (t==20) trap.setNoAi(false);
        if (t>=6 && t<=180 && t%2==0) shot="crowd-"+(t+100);
        if (t==62 || t==97 || t==130 || t==149) {
            require(trap.load()==4 && trap.seat(party[4].getId())<0,"capacity at "+t+" count="+trap.load()+" mode="+trap.mode());
            for(int i=0;i<4;i++) require(trap.seat(party[i].getId())>=0,"missing guest "+i);
            if(t==130) {
                require(trap.mode()==Gutmaw.INSIDE,"group not swallowed");
                log("GUTMAW CAPACITY PASS four inside, fifth free");
            }
        }
        if (t==151) {
            hit(GUT);
            require(trap.load()==0 && !trap.canBite() && party[4].getHealth()==20,"release group");
            for(int i=0;i<4;i++) require(party[i].isAlive() && party[i].getHealth()<20
                    && !party[i].isInvisible() && party[i].distanceTo(trap)>1.2,"group rescue "+i+" hp="+party[i].getHealth());
            log("GUTMAW BATCH PASS released four, fifth unharmed");
        }
        if (t==182) {
            for(var actor:party) actor.discard();
            trap.discard();trap=spawnTrap();
            view(p,5.44,1.62,-3.16,0,1.98,-1.57);
        }
    }
    static void camera(net.neoforged.neoforge.client.event.ViewportEvent.ComputeCameraAngles event) {
        if (!sideCamera) return;
        // Frame both the plant and player from the moving third-person camera.
        Vec3 eye=event.getCamera().getPosition();
        double dx=eye.x-X,dz=(Z-eye.z)*.5;
        event.setYaw((float)Math.toDegrees(Math.atan2(dx,dz)));
        event.setPitch((float)Math.toDegrees(Math.atan2(eye.y-y-1.98,Math.hypot(dx,dz))));
    }
    private static void sequence(int t) {
        if (t==18) trap.setNoAi(false);
        if (t>=10 && t<=152 && t%2==0) shot="gulp-"+(100+t);
        if (t==55) {
            require(trap.mode()==Gutmaw.REEL && trap.captive()==crawler.getId()
                    && trap.head(0).pivot().z>.84 && trap.position().distanceToSqr(new Vec3(X,y,Z))<.02,
                    "lunge failed "+trap.mode()+" "+trap.head(0));
            log("GUTMAW LUNGE PASS pivot="+trap.head(0).pivot()+" roots="+trap.position());
        }
        if (t==83) {
            require(trap.mode()==Gutmaw.GULP && crawler.liftingMaw()==trap && crawler.getY()>y+.82
                    && crawler.getHealth()==crawler.getMaxHealth() && !crawler.isInvisible(),
                    "lift failed "+trap.mode()+" height="+(crawler.getY()));
            log("GUTMAW LIFT PASS height="+(crawler.getY()-y)+" hp="+crawler.getHealth());
        }
        if (t==114) {
            require(trap.mode()==Gutmaw.DIGEST && !crawler.isAlive() && trap.captive()==0 &&
                    level.getEntitiesOfClass(Remains.class,trap.getBoundingBox().inflate(6),
                            r->r.look().getInt("id")==crawler.getId()).isEmpty(),"crawler swallow "+trap.mode());
            log("GUTMAW SWALLOW PASS no duplicate remains");
        }
        if (t==154) {
            second=spawn(Population.GUTMAW.get().create(level),X-5.1,Z,true);
            rescued=zombie(Strain.CRAWLER,X-5.1,Z-4.22,false);
        }
        if (t==219) {
            require(rescued.liftingMaw()==second && rescued.getY()>y+.82,"expected second lift");
            rescued.setNoAi(false);
            second.injure(1<<TONGUE);
            require(second.captive()==0 && rescued.liftingMaw()==null,"cut did not release crawler");
        }
        if (t==241) {
            require(rescued.isAlive() && !rescued.isInvisible() && rescued.getY()<y+.3
                    && second.mode()==Gutmaw.REST,"crawler not safely dropped");
            log("GUTMAW DROP PASS hp="+rescued.getHealth());
            rescued.discard();second.discard();
        }
    }
    static void verify() {
        var entity=net.minecraft.client.Minecraft.getInstance().level.getEntity(trap.getId());
        require(entity instanceof Gutmaw g && g.deathTime>28 && g.wounds()==finalMask,"Gutmaw client lost wounds");
        log("GUTMAW HUSK PASS");
    }
    static void reload() {
        require(level.getEntity(saved) instanceof Gutmaw g && g.lost(TONGUE) && g.captive()==0
                && g.reach()<2,"Gutmaw reloaded captive or restored tongue");
        log("GUTMAW RELOAD PASS");
    }
}
