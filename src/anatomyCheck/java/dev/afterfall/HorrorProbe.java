package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gameevent.GameEvent;
import static dev.afterfall.AnatomyProbe.*;

final class HorrorProbe {
    private static Knellback beast;
    private static float hp;

    static void frame(int t, ServerPlayer p, MinecraftServer server) {
        if (t==1) {
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false,server);
            level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,server);
            level.getGameRules().getRule(GameRules.RULE_NATURAL_REGENERATION).set(false,server);
            level.setDayTime(15000);
            y=-59;
            for (int x=-10;x<=10;x++) for (int z=-7;z<=10;z++) {
                level.setBlockAndUpdate(new BlockPos(x,y-1,z), (Math.floorMod(3*x+z,7)==0 ?
                        Blocks.CRACKED_STONE_BRICKS : Blocks.STONE_BRICKS).defaultBlockState());
                if (z!=9 && Math.abs(x)!=7) continue;
                for (int h=0;h<10;h++) {
                    var wall = h==2 ? Blocks.NETHER_BRICKS : Math.floorMod(x+z,5)==0 ?
                            Blocks.POLISHED_DEEPSLATE : Blocks.DEEPSLATE_TILES;
                    level.setBlockAndUpdate(new BlockPos(x,y+h,z),wall.defaultBlockState());
                }
            }
            // Raking light in a dark passage, with a clear path for the charge.
            for (int x : new int[]{-2,1}) {
                level.setBlockAndUpdate(new BlockPos(x,y+2,0),Blocks.LIGHT.defaultBlockState());
                level.setBlockAndUpdate(new BlockPos(x,y,7),Blocks.REDSTONE_TORCH.defaultBlockState());
            }
            level.setBlockAndUpdate(new BlockPos(-1,y,2),Blocks.LIGHT.defaultBlockState());
            level.setBlockAndUpdate(new BlockPos(2,y+3,4),Blocks.LIGHT.defaultBlockState());
            p.connection.teleport(0,y,0,0,14);
        }
        if (t==25) zombie(Strain.WALKER,0,2.2,false);
        if (t==60) shot="walker";
        if (t==78) { clear(); zombie(Strain.SCREAMER,0,1.98,false); }
        if (t==108) shot="screamer";
        if (t==128) { clear(); zombie(Strain.STALKER,0,2.3,false); }
        if (t==158) shot="stalker";
        if (t==178) {
            clear();
            beast=spawn(Population.KNELLBACK.get().create(level),0,3,true);
            beast.setYRot(146); beast.setYHeadRot(146); beast.setYBodyRot(146);
        }
        if (t==213) shot="hunter";
        if (t==234) {
            p.setGameMode(GameType.SURVIVAL);
            hp=p.getHealth();
            p.gameEvent(GameEvent.STEP);
            p.gameEvent(GameEvent.BLOCK_DESTROY);
            require(beast.state()==Knellback.REST,"quiet work drew the Knellback");
            p.gameEvent(GameEvent.PROJECTILE_SHOOT);
            require(beast.state()==Knellback.WARN && beast.getTarget()==null,"warning without sight tracking");
        }
        if (t==250) {
            require(beast.state()==Knellback.WARN && hp==p.getHealth(),"early hit");
            shot="warning";
        }
        if (t>=264 && t<=302 && t%5==0)
            log("charge "+t+" state="+beast.state()+" pos="+beast.position()+" player="+p.position()+" hp="+p.getHealth());
        if (t==302) {
            require(beast.state()==Knellback.RECOVER && p.getHealth()<hp,"charge missed at "+beast.position()+" hp="+p.getHealth());
            hp=p.getHealth();
            p.gameEvent(GameEvent.PROJECTILE_SHOOT);
        }
        if (t==337) {
            require(beast.state()==Knellback.RECOVER && hp==p.getHealth(),"second strike during recovery");
            log("KNELLBACK PASS quiet work, warning, contact hit and recovery");
            clear();
            p.setGameMode(GameType.CREATIVE);
            p.connection.teleport(0,y,0,0,10);
            zombie(Strain.WALKER,.84,3.35,false);
            spawn(Population.KNELLBACK.get().create(level),-.66,3.4,false);
        }
        if (t==375) shot="pair";
        if (t==405) {
            clear();
            beast=spawn(Population.KNELLBACK.get().create(level),0,5,true);
            p.gameEvent(GameEvent.PROJECTILE_SHOOT);
            require(beast.state()==Knellback.REST,"creative player woke hunter");
            p.setGameMode(GameType.SURVIVAL);
            hp=p.getHealth();
            for (int x=-1;x<=0;x++) for (int h=0;h<3;h++)
                level.setBlockAndUpdate(new BlockPos(x,y+h,2),Blocks.STONE.defaultBlockState());
            p.gameEvent(GameEvent.PROJECTILE_SHOOT);
            require(beast.state()==Knellback.REST,"heard through wall");
            for (int x=-1;x<=0;x++) for (int h=0;h<3;h++)
                level.setBlockAndUpdate(new BlockPos(x,y+h,2),Blocks.AIR.defaultBlockState());
        }
        if (t==411) {
            p.setSprinting(true);
            p.gameEvent(GameEvent.STEP);
            p.setSprinting(false);
            require(beast.state()==Knellback.WARN,"missed sprint");
            p.connection.teleport(4,y,0,0,10);
            p.gameEvent(GameEvent.PROJECTILE_SHOOT);
        }
        if (t==495) {
            require(beast.state()==Knellback.RECOVER && hp==p.getHealth()
                    && beast.distanceToSqr(0,y,0)<4 && beast.getTarget()==null,"tracked a sidestep");
            log("DODGE PASS creative immunity, wall, sprint, fixed destination, recovery on miss");
        }
        if (t==595) {
            require(beast.state()==Knellback.REST,"did not settle");
            stage="end";
        }
    }
}
