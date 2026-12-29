package dev.afterfall;

import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import static dev.afterfall.AnatomyProbe.*;
import static dev.afterfall.InfectedAnatomy.Part.*;

/** Disposable hosted client only. Build a hospital service yard and observe real AI collection. */
final class PallbearerProbe {
    private static Pallbearer collector,patient;
    private static Remains first,second,fallen;
    private static int carry=-1,arrival=-1,finished=-1;
    private static UUID keeper;
    private static BlockPos den;
    private static int injury;
    static volatile boolean wide;

    private static void block(int x,int h,int z,Block b) {
        var state=b.defaultBlockState();
        if (b instanceof LeavesBlock) state=state.setValue(LeavesBlock.PERSISTENT,true);
        level.setBlock(new BlockPos(x,y+h,z),state,2);
    }

    private static void yard() {
        level.setDayTime(9600);
        for (int x=16;x<=48;x++) for (int z=21;z<=43;z++) {
            int n=Math.floorMod(x*113+z*53+x*z,31);
            block(x,-1,z, z==35 || z==28 && x%5<3?Blocks.YELLOW_TERRACOTTA:
                    n==1?Blocks.CRACKED_DEEPSLATE_BRICKS:n<4?Blocks.GRAVEL:n<9?Blocks.ANDESITE:
                    n<14?Blocks.POLISHED_ANDESITE:Blocks.STONE);
        }
        for (int x=16;x<=48;x++) for (int h=0;h<=8;h++) {
            int n=Math.floorMod(7*x+3*h+x*h,17);
            Block wall=h==0?Blocks.POLISHED_DEEPSLATE:h<=2?Blocks.CYAN_TERRACOTTA:h==3?Blocks.STRIPPED_DARK_OAK_WOOD:
                    n<3?Blocks.LIGHT_GRAY_CONCRETE_POWDER:n<6?Blocks.ANDESITE:Blocks.LIGHT_GRAY_CONCRETE;
            if (h==8) wall=Blocks.DEEPSLATE_TILES;
            if (x%6==0) wall=Blocks.CRACKED_STONE_BRICKS;
            block(x,h,38,wall);
            block(x,h,22,wall);
            if (h>=2 && h<=5 && x%6>=2 && x%6<=4) {
                block(x,h,38,Blocks.BLACK_CONCRETE);
                block(x,h,37,h==2?Blocks.STONE_BRICK_SLAB:Blocks.IRON_BARS);
                block(x,h,22,Blocks.BLACK_CONCRETE);
                block(x,h,23,Blocks.IRON_BARS);
            }
        }
        for(int x=35;x<=41;x++) for (int h=0;h<=7;h++) {
            boolean trim=x==35 || x==41;
            block(x,h,37,trim?Blocks.DEEPSLATE_BRICKS:h<4?Blocks.WEATHERED_COPPER:
                    (x==38 || h==5 && Math.abs(x-38)==1) && h<=6?Blocks.RED_TERRACOTTA:Blocks.SMOOTH_QUARTZ);
            if(h==4) block(x,h,36,Blocks.POLISHED_DEEPSLATE_SLAB);
            if(h==2 && !trim) block(x,h,37,Blocks.GRAY_STAINED_GLASS);
        }
        for (int x:new int[]{21,26,33,42,46}) {
            block(x,0,36,Blocks.BARREL);
            block(x,1,36,Blocks.LANTERN);
            block(x-1,0,37,Blocks.MOSSY_COBBLESTONE);
            block(x-1,1,37,Blocks.OAK_LEAVES);
            for(int k=0;k<3;k++) {
                int z=24+k%2;
                block(x+k,0,z,Blocks.MOSSY_STONE_BRICKS);
                block(x+k,1,z,Blocks.OAK_LEAVES);
                for (int h=8;h>5-((x+k)%4);h--) block(x+k-1,h,36,Blocks.OAK_LEAVES);
            }
        }
        for (int z=22;z<=38;z++) for (int h=0;h<6;h++) {
            Block b=h<=1?Blocks.MOSSY_STONE_BRICKS:z%4==0?Blocks.DEEPSLATE_TILES:Blocks.IRON_BARS;
            block(18,h,z,b);
            block(46,h,z,b);
        }
    }

    static void view(ServerPlayer p,double x,double h,double z,double tx,double th,double tz) {
        double dx=tx-x,dz=tz-z;
        p.connection.teleport(x,y+h-1.62,z,(float)Math.toDegrees(Math.atan2(-dx,dz)),
                (float)Math.toDegrees(Math.atan2(h-th,Math.hypot(dx,dz))));
    }
    static Remains corpse(double x,double z,Strain type) {
        var dead=zombie(type,x,z,false);
        dead.injuries(HEART.set(LEFT_ARM.set(0,1),2));
        dead.hurt(dead.damageSources().genericKill(),100);
        return level.getEntitiesOfClass(Remains.class,dead.getBoundingBox().inflate(2),
                r->r.look().getUUID("source").equals(dead.getUUID())).getFirst();
    }
    private static void hit(double x,double h,float strength,InfectedAnatomy.Part target) {
        var arrow=EntityType.ARROW.create(level);
        arrow.setPos(patient.position().add(x,h,-2));
        arrow.setDeltaMovement(0,0,3);
        patient.invulnerableTime=0;
        patient.hurt(patient.damageSources().arrow(arrow,null),strength);
        require(target.destroyed(patient.wounds()),"pallbearer "+target+" "+patient.wounds());
    }
    static void frame(int t,ServerPlayer p) {
        if (HoundProbe.active()) { HoundProbe.frame(t,p); return; }
        if (t==0) {
            AfterfallConfig.CORPSE_SECONDS.set(60);
            p.setGameMode(GameType.SPECTATOR);
            view(p,33.91,1.47,28.11,36,1.39,32);
            yard();
            collector=spawn(Population.PALLBEARER.get().create(level),36,32,false);
        }
        if (t==55) shot="32-pallbearer";
        if (t==64) view(p,36.89,2.14,29.09,36,2.01,31.63);
        if (t==85) shot="33-mask";
        if (t==94) view(p,38.98,1.87,35.62,36,1.41,32);
        if (t==119) shot="34-mantle";
        if (t==127) {
            first=corpse(26,32,Strain.WALKER);
            collector.setNoAi(false);
            view(p,30.43,1.41,28.69,32.7,1.32,33);
        }
        if (t<128) return;
        if (t%40==0 && finished<0) log("PALL route "+t+" state="+collector.state()+" pos="+collector.position()+" body="+first.position()+" grip="+first.grip());
        if (collector.state()==Pallbearer.SEEK && collector.getX()<33 && carry<0 && arrival<0 && !walking) {
            walking=true; shot="35-walk";
        }
        if (collector.state()==Pallbearer.STOOP && carry<0 && arrival<0 && stoop<0) {
            stoop=t;
            view(p,25.27,1.43,27.71,27.07,1.15,32);
        }
        if (stoop>=0 && t==stoop+10) shot="36-reach";
        if (first.carriedBy(collector) && carry<0) {
            carry=t;
            view(p,31.93,1.48,26.82,29.99,1.33,32);
            log("PALL GRIP t="+t+" id="+first.grip()+" x="+first.getX());
        }
        if (carry>=0 && arrival<0 && !hauling && collector.getX()>30.3) {
            require(first.carriedBy(collector) && first.grip()==collector.getId() && first.getX()>27.5,"grip while moving");
            hauling=true; shot="37-haul"; side=t+5;
        }
        if (t==side) view(p,33.61,1.61,36.23,30.85,1.24,32.5);
        if (side>0 && t==side+14) shot="38-trail";
        if (first.deposited() && arrival<0) {
            arrival=t;
            require(hauling && first.getX()>32.5 && first.grip()==0,"first deposit");
            log("PALL DELIVERED t="+t+" x="+first.getX());
            view(p,37.35,2.16,26.85,35,1.16,32);
        }
        if (arrival<0) { require(t<570,"first delivery timeout"); return; }
        if (t==arrival+18) shot="39-nest";
        if (t==arrival+28) second=corpse(35,26,Strain.FRESH);
        if (second!=null && second.deposited() && finished<0) {
            finished=t;
            require(first.deposited() && second.grip()==0 && second.getZ()>29,"second deposit");
            require(first.distanceToSqr(second)<4,"bodies scattered outside pile");
            log("PALL COLLECT PASS tick="+t+" first="+first.position()+" second="+second.position());
            view(p,33.25,3.07,29.53,36.46,1.03,32.27);
        }
        if (finished<0) { require(t<arrival+355,"second delivery timeout"); return; }
        int n=t-finished;
        if (n==24) shot="40-pile";
        if (n==34) wide=true;
        if (n==38) {
            p.setGameMode(GameType.SURVIVAL);
            p.connection.teleport(collector.getX(),y,collector.getZ()-2.71,0,3);
            p.gameEvent(GameEvent.PROJECTILE_SHOOT);
        }
        if (n==61) {
            log("PALL warning pos="+collector.position()+" player="+p.position()+" state="+collector.state());
            require(collector.state()==Pallbearer.WARN && collector.getTarget()==null,"defense warning");
            require(Vec3.directionFromRotation(0,collector.yBodyRot).z<-.9,"warning faced away");
            shot="41-warning";
        }
        if (n==69) { wide=false; p.connection.teleport(36,y,25.5,0,3); }
        if (n==84) {
            require(collector.state()!=Pallbearer.WARN && collector.getTarget()==null && collector.getZ()>30,"pursued retreating player");
            p.setGameMode(GameType.SPECTATOR);
            collector.setNoAi(true);
            keeper=collector.getUUID(); den=collector.home();
            injury=LEFT_LUNG.set(0,1); collector.wounds(injury);
            patient=spawn(Population.PALLBEARER.get().create(level),27,32,false);
            view(p,28.1,1.56,27.91,27,1.31,32);
            log("PALL RETREAT PASS");
        }
        if (n==103) hit(.56,1.72,6,RIGHT_ARM);
        if (n==111) hit(.04,1.21,7,GUT);
        if (n==124) hit(-.26,1.73,7,LEFT_LUNG);
        if (n==144) shot="42-injury";
        if (n==157) {
            hit(0,2.3,20,BRAIN);
            fallen=level.getEntitiesOfClass(Remains.class,patient.getBoundingBox().inflate(3),
                    r->r.look().getUUID("source").equals(patient.getUUID())).getFirst();
            require(fallen.look().getInt(Pallbearer.WOUNDS_KEY)==patient.wounds(),"corpse wound snapshot");
            view(p,29.4,3.23,34.81,27,.42,32);
        }
        if (n==223) {
            require(patient.isRemoved() && !fallen.isRemoved(),"independent Pallbearer remains");
            shot="43-fallen";
        }
        if (n==245) {
            log("PALL ANATOMY PASS mask="+patient.wounds());
            p.setGameMode(GameType.CREATIVE);
            p.connection.teleport(12,y,13,0,0);
            HoundProbe.start(t,p);
        }
    }
    private static boolean walking,hauling;
    private static int stoop=-1,side=-1;
    static void reload() {
        require(level.getEntity(keeper) instanceof Pallbearer p && den.equals(p.home()) && p.wounds()==injury
                && p.state()==Pallbearer.IDLE,"Pallbearer persistence");
        log("PALL RELOAD PASS");
    }
    static void verify(String name) {
        try {
            for (var e:((Map<?,?>)read(null,"bodies")).entrySet()) {
                var b=e.getValue();
                if (name.equals("37-haul") && e.getKey() instanceof Infected && read(b,"remains") instanceof Remains r
                        && r.level().getEntity(r.grip()) instanceof Pallbearer) {
                    require((float)read(b,"lift")>.5F && read(b,"trail")!=null,"lift and trail");
                    log("PALL HAUL PASS grip="+r.grip());
                    return;
                }
                if (name.equals("43-fallen") && e.getKey() instanceof Pallbearer p) {
                    var body=(AfterfallRagdoll)b;
                    require(body.pallJoint(-1,true,true,1)==null && body.pallJoint(1,true,true,1)!=null
                            && GUT.destroyed(p.wounds()) && LEFT_LUNG.destroyed(p.wounds()),"lost wound or restored limb");
                    log("PALL RIG PASS");
                    return;
                }
            }
            require(false,"missing client rig "+name);
        } catch (ReflectiveOperationException e) {throw new IllegalStateException(e);}
    }
}
