package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import static dev.afterfall.Backcountry.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

/** Matched moving cameras and a populated clearing in the same disposable hosted client. */
final class TrailProfile {
    private enum Phase { MENU, LOADING, WARMUP, READY, PROFILE, SETTLE, LEAVE, REOPEN, CHECK, ARRIVE, SETUP, CROWD_READY, CROWD, COST, FINISH, END }
    private static volatile Phase phase=Phase.MENU;
    private static volatile boolean wild;
    private static long started;
    private static long moving;
    private static int tick;
    private static String name;
    private static int settle;

    // Isolate the planning math from renderer/driver variability. Compare the same two generation stages.
    static void planningSample() {
        long[] scalar=new long[5],batched=new long[5];
        var map=new Backcountry(7211);
        var cache=new Plans();
        for (int pass=-2;pass<5;pass++) {
            long first=0;
            for (int order=0;order<2;order++) {
                boolean grid=((pass+order)&1)==0;
                long begin=System.nanoTime(),signature=0;
                for (int i=0;i<384;i++) {
                    int x=((i%32)-16)*16,z=(i/32-6)*16;
                    var site=map.site(x,z);
                    var plan=grid?cache.surface(map,x,z):null;
                    for (int k=0;k<256;k++) {
                        var c=grid?plan.at(k):map.sample(site,x+(k&15),z+(k>>4));
                        signature+=c.ground()+c.surface()+c.eighths();
                    }
                    if (grid) plan=cache.decorate(map,x,z);
                    for (int k=0;k<256;k++) {
                        var c=grid?plan.at(k):map.sample(site,x+(k&15),z+(k>>4));
                        if (c.plot() || c.verge() || c.farm()) signature+=c.top();
                    }
                }
                long elapsed=System.nanoTime()-begin;
                if (order==0) first=signature;
                else if (first!=signature) throw new AssertionError("terrain planning checksum");
                if (pass>=0) (grid?batched:scalar)[pass]=elapsed;
            }
        }
        java.util.Arrays.sort(scalar);
        java.util.Arrays.sort(batched);
        LogUtils.getLogger().info("AF_PLANNING chunks=384 scalarUs={} gridUs={}",scalar[2]/1000,batched[2]/1000);
    }

    // Same fully equipped fixture and iteration count, alternating order after two warmups.
    // Time this after the last frame sample so decoding cannot stall measured frames.
    private static void armorSample(ServerPlayer player) {
        var target=Population.ZOMBIE.get().create(player.serverLevel());
        for (var z:PlateSync.ZONES) ArmorRig.set(target,z,PlateItem.Rating.CERAMIC.stack());
        long[] direct=new long[5],cached=new long[5];
        for (int pass=-2;pass<5;pass++) {
            for (int order=0;order<2;order++) {
                boolean reuse=((pass+order)&1)==0;
                long start=System.nanoTime();
                int total=0;
                for (int i=0;i<128;i++) {
                    if (reuse) total+=ArmorRig.load(target);
                    else for (var z:PlateSync.ZONES) {
                        if (ArmorRig.get(target,z).getItem() instanceof PlateItem plate) total+=plate.rating.weight;
                    }
                }
                long elapsed=System.nanoTime()-start;
                if (total!=128*40) throw new AssertionError("armor weight parity");
                if (pass>=0) (reuse?cached:direct)[pass]=elapsed;
            }
        }
        java.util.Arrays.sort(direct);
        java.util.Arrays.sort(cached);
        LogUtils.getLogger().info("AF_LOAD reads=128 directNs={} cachedNs={}",direct[2],cached[2]);
    }

    private static int floor(ServerPlayer player) {
        return WildGenerator.plan(player.serverLevel().getChunkSource().randomState()).site(0,0).elevation()+1;
    }

    private static void populate(ServerPlayer player) {
        var level=player.serverLevel();
        int y=floor(player);
        var guards=new Survivor[4];
        for (int i=0;i<guards.length;i++) {
            var guard=Population.HUMAN.get().create(level);
            guard.setRole(Survivor.GUARD);
            guard.moveTo(-9+i*6,y,0);
            guard.setInvulnerable(true);
            ArmorRig.set(guard,ArmorZone.FRONT,PlateItem.Rating.CERAMIC.stack());
            if (!level.addFreshEntity(guard)) throw new IllegalStateException("missing guard");
            guards[i]=guard;
        }
        var types=Strain.values();
        for (int i=0;i<32;i++) {
            var mob=Population.ZOMBIE.get().create(level);
            mob.configure(types[i%types.length]);
            mob.setPersistenceRequired();
            mob.setInvulnerable(true);
            mob.moveTo(-10.5+3*(i%8),y,7+4*(i/8),180,0);
            if (!level.addFreshEntity(mob)) throw new IllegalStateException("missing infected");
            if ((i&1)==0) {
                ArmorRig.set(mob,ArmorZone.FRONT,PlateItem.Rating.CERAMIC.stack());
                ArmorRig.set(mob,ArmorZone.HELMET,PlateItem.Rating.TACTICAL.stack());
            }
            mob.hear();
            mob.setTarget(guards[(i%8)/2]);
        }
    }

    private static void checkCrowd(Minecraft mc) {
        var area=mc.player.getBoundingBox().inflate(60);
        var mobs=mc.level.getEntitiesOfClass(Infected.class,area,Infected::isAlive);
        var guards=mc.level.getEntitiesOfClass(Survivor.class,area,Survivor::isAlive);
        int geared=0;
        for (var mob:mobs) {
            var slots=PlateSync.view(mob);
            if (slots.length==PlateSync.ZONES.length && slots[ArmorZone.FRONT.ordinal()]!=0) geared++;
        }
        LogUtils.getLogger().info("AF_CROWD infected={} guards={} armored={}",mobs.size(),guards.size(),geared);
        if (mobs.size()<32 || guards.size()<4 || geared<16) throw new IllegalStateException("incomplete crowd");
    }

    static void client(Minecraft mc) {
        if (phase==Phase.LOADING && mc.screen instanceof TitleScreen) throw new IllegalStateException("profile world failed");
        if (phase==Phase.MENU && mc.screen instanceof TitleScreen title && mc.getSingleplayerServer()==null) {
            name="trail-"+UUID.randomUUID();
            var settings=new LevelSettings(name,GameType.SPECTATOR,false,Difficulty.PEACEFUL,false,
                    new GameRules(),WorldDataConfiguration.DEFAULT);
            var key=wild?ResourceKey.create(Registries.WORLD_PRESET,
                    ResourceLocation.fromNamespaceAndPath("afterfall","backcountry")):WorldPresets.NORMAL;
            started=System.nanoTime();
            phase=Phase.LOADING;
            mc.createWorldOpenFlows().createFreshLevel(name,settings,new WorldOptions(7211L,false,false),
                    registries->registries.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(key).createWorldDimensions(),title);
        } else if (phase==Phase.READY && mc.level!=null && mc.player!=null && mc.screen==null) {
            LogUtils.getLogger().info("AF_ROUTE profile={} readyMs={}",wild?"wild":"normal",(System.nanoTime()-started)/1000000);
            if (!ClientSceneProfile.begin(12)) throw new IllegalStateException("route profile");
            moving=System.nanoTime();
            phase=Phase.PROFILE;
        } else if (phase==Phase.PROFILE && ClientSceneProfile.finished()) {
            settle=0;
            phase=Phase.SETTLE;
        } else if (phase==Phase.CROWD_READY && mc.level!=null && mc.player!=null && mc.screen==null) {
            checkCrowd(mc);
            LogUtils.getLogger().info("AF_ROUTE profile=crowd");
            if (!ClientSceneProfile.begin(10)) throw new IllegalStateException("crowd profile");
            phase=Phase.CROWD;
        } else if (phase==Phase.CROWD && ClientSceneProfile.finished()) {
            checkCrowd(mc);
            phase=Phase.COST;
        } else if (phase==Phase.LEAVE || phase==Phase.FINISH) {
            boolean done=phase==Phase.FINISH;
            phase=Phase.END;
            LogUtils.getLogger().info("AF_ROUTE closing wild={} rejoined={}",wild,done);
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            if (done) {
                LogUtils.getLogger().info("AF_ROUTE PASS generated clearings, roads, matched profiles and rejoin");
                planningSample();
                mc.stop();
            } else {
                mc.setScreen(new TitleScreen());
                phase=wild?Phase.REOPEN:Phase.MENU;
                wild=true;
            }
        } else if (phase==Phase.REOPEN && mc.screen instanceof TitleScreen && mc.getSingleplayerServer()==null) {
            phase=Phase.CHECK;
            mc.createWorldOpenFlows().openWorld(name,()->{throw new IllegalStateException("profile rejoin cancelled");});
        }
    }

    static void server(ServerPlayer player) {
        var level=player.serverLevel();
        if (phase==Phase.LOADING && player.tickCount>=40) {
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false,level.getServer());
            player.teleportTo(0,102,0);
            player.connection.teleport(0,102,0,90,36);
            if (wild) {
                if (!(level.getChunkSource().getGenerator() instanceof WildGenerator)) throw new IllegalStateException("wrong preset");
                var plan=WildGenerator.plan(level.getChunkSource().randomState());
                var s=plan.site(0,0);
                int beds=0;
                for (int x=-40;x<=40;x+=8) for (int z=-40;z<=40;z+=8) {
                    var floor=new BlockPos(x,s.elevation(),z);
                    if (level.getBlockState(floor).isAir() || !level.getBlockState(floor.above()).getCollisionShape(level,floor.above()).isEmpty())
                        throw new IllegalStateException("clearing blocked "+floor);
                }
                for (int z=-12;z<=12;z++) {
                    var col=plan.sample(s,-56,z);
                    if (level.getBlockState(new BlockPos(-56,col.surface(),z)).getBlock() instanceof RoadBed) beds++;
                }
                if (beds<3) throw new IllegalStateException("missing access trail");
            }
            tick=0;
            phase=Phase.WARMUP;
        } else if (phase==Phase.WARMUP && ++tick>=120) {
            tick=0;
            phase=Phase.READY;
        } else if (phase==Phase.SETTLE && ++settle>=120) {
            phase=Phase.LEAVE;
        } else if (phase==Phase.CHECK && player.tickCount>=100) {
            if (!(level.getChunkSource().getGenerator() instanceof WildGenerator)) throw new IllegalStateException("preset lost");
            level.getServer().setDifficulty(Difficulty.NORMAL,true);
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false,level.getServer());
            level.setDayTime(18000);
            player.connection.teleport(0,floor(player)+7,-18,0,16);
            tick=0;
            phase=Phase.ARRIVE;
        } else if (phase==Phase.ARRIVE && ++tick>=60) {
            populate(player);
            tick=0;
            phase=Phase.SETUP;
        } else if (phase==Phase.SETUP && ++tick>=80) {
            phase=Phase.CROWD_READY;
        } else if (phase==Phase.COST) {
            armorSample(player);
            phase=Phase.FINISH;
        } else if (phase==Phase.PROFILE && ++tick%5==0) {
            double x=-Math.min(228,(System.nanoTime()-moving)*19e-9);
            player.connection.teleport(x,102,0,90,36);
        }
    }
}
