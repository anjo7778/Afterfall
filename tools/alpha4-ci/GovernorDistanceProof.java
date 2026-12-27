package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Runner-only integrated client. No input, teleport, fake profile, presence injection or simulated ticks. */
@EventBusSubscriber(modid=Afterfall.MOD_ID,value=Dist.CLIENT)
public final class GovernorDistanceProof {
    private static final String WORLD="afterfall-away-"+UUID.randomUUID();
    private static final BlockPos HOME=new BlockPos(32005,190,32008);
    private static final BlockPos DESK=HOME.east(14), WORK=HOME.east(5).north(2);
    private static final List<ChunkPos> AREA=List.of(new ChunkPos(HOME),new ChunkPos(DESK));
    private static final UUID SITE=UUID.randomUUID();
    private static final Construction.Order ORDER=new Construction.Order(UUID.randomUUID(),
            Construction.Plan.BARRICADE_V1,HOME.getX()+5,HOME.getY(),HOME.getZ());
    private static volatile UUID connected;
    private static volatile boolean started,done;
    private static ServerPlayer founder;
    private static SettlementData data;
    private static Villager governor,worker;
    private static int stage,prepared;
    private static long start,absentAt,pausedAt,clock;
    private static boolean original;

    private static void require(boolean ok,String message) {
        if (!ok) throw new IllegalStateException("AF_AWAY stage "+stage+" "+message);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc=Minecraft.getInstance();
        if (mc.getOverlay()!=null) return;
        if (!started && mc.screen instanceof TitleScreen title) {
            require("true".equals(System.getenv("GITHUB_ACTIONS")) && "github-hosted".equals(System.getenv("A4_RUNNER")),
                    "hosted client only");
            started=true;
            var rules=new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false,null);
            var settings=new LevelSettings(WORLD,GameType.SURVIVAL,false,Difficulty.PEACEFUL,false,
                    rules,WorldDataConfiguration.DEFAULT);
            mc.createWorldOpenFlows().createFreshLevel(WORLD,settings,new WorldOptions(7211L,false,false),
                    r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions(),title);
        } else if (done) {
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            LogUtils.getLogger().info("AF_AWAY PASS connected Survival owner, two chunks, two citizens, three payments");
            mc.stop();
        } else if (started && mc.player!=null && mc.getSingleplayerServer()!=null && mc.getConnection()!=null
                && mc.getConnection().getConnection().isConnected()) {
            connected=mc.player.getUUID();
        } else connected=null;
    }

    private static void force(ServerLevel l,boolean on) {
        for (var c:AREA) require(l.setChunkForced(c.x,c.z,on),"ticket "+c);
    }

    private static boolean ready(ServerLevel l) {
        for (var c:AREA) if (!l.areEntitiesLoaded(c.toLong()) ||
                !l.isPositionEntityTicking(new BlockPos(c.x<<4,190,c.z<<4))) return false;
        return true;
    }

    private static boolean absent(ServerLevel l) {
        for (var c:AREA) if (l.getForcedChunks().contains(c.toLong()) || l.areEntitiesLoaded(c.toLong())
                || l.hasChunkAt(new BlockPos(c.x<<4,190,c.z<<4))
                || l.getChunkSource().getChunkNow(c.x,c.z)!=null) return false;
        return l.getEntity(governor.getUUID())==null && l.getEntity(worker.getUUID())==null;
    }

    private static Villager citizen(ServerLevel l,BlockPos pos,int skill) {
        var v=EntityType.VILLAGER.create(l);
        v.setPersistenceRequired();
        v.setInvulnerable(true);
        // Keep the AI enabled but remove travel variability from this accounting trial.
        v.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        v.setPos(pos.getX()+0.5,pos.getY(),pos.getZ()+0.5);
        v.getPersistentData().putInt("AwayRole",skill);
        require(l.addFreshEntity(v) && data.register(v.getUUID(),SettlementRoster.Role.CIVILIAN,
                new SettlementRoster.Skills(skill,1,1),new SettlementRoster.Needs(0,0,0),
                SettlementRoster.Personality.BOLD) && data.recruit(v.getUUID(),SITE)
                && data.supply(founder.getUUID(),v.getUUID(),l.getGameTime()),"recruit");
        return v;
    }

    private static SettlementRoster.Settlement site() { return data.settlement(SITE); }

    private static void mode(Governor.Mode mode) {
        require(data.governors.setMode(site(),founder.getUUID(),mode),"mode "+mode);
    }

    private static void setup(ServerLevel l) {
        for (int x=-3;x<=17;x++) for (int z=-5;z<=5;z++)
            l.setBlock(HOME.offset(x,-1,z),Blocks.DIRT.defaultBlockState(),2);
        require(data.found(SITE,SettlementRoster.Owner.PLAYER,founder.getUUID(),HOME.getX(),HOME.getZ(),Optional.empty()),
                "found");
        governor=citizen(l,DESK,2);
        worker=citizen(l,WORK,4);
        var depot=new Depot(HOME.getX(),190,HOME.getZ(),3,0,0,Optional.empty(),false);
        require(data.enqueue(site(),ORDER) && data.update(site(),null,depot)
                && data.governors.appoint(site(),founder.getUUID(),governor.getUUID(),l.getGameTime()),"delegate");
        mode(Governor.Mode.AUTO);
        GovernorCommands.dispatch(l,data,site());
        require(GovernorCommands.permitted(l,data,site()) && data.depot(site()).worker().orElseThrow().equals(worker.getUUID()),
                "dispatch");
        mode(Governor.Mode.PAUSED);
        force(l,false);
    }

    private static void identity() {
        var s=site();
        require(s.owner().equals(founder.getUUID()) && data.memberHome(governor.getUUID())==s
                && data.memberHome(worker.getUUID())==s && data.governors.office(s).citizen().equals(governor.getUUID())
                && !data.disputed(s) && data.survivors().stream().filter(p->p.settlement().filter(SITE::equals).isPresent()).count()==2,
                "identity or dispute");
    }

    private static void stock(int prepared) {
        identity();
        var s=site();
        var depot=data.depot(s);
        require(s.queue().equals(List.of(ORDER)) && Construction.completed(s)==0
                && depot.equals(new Depot(HOME.getX(),190,HOME.getZ(),3,0,0,Optional.of(worker.getUUID()),
                        false,prepared,Optional.empty())),"reservation or charge");
    }

    private static void returned(ServerLevel l) {
        identity();
        require(l.getEntitiesOfClass(Villager.class,new AABB(HOME).inflate(20)).size()==2,"duplicate entities");
        for (var old:List.of(governor,worker)) {
            var id=old.getUUID();
            require(l.getEntity(id) instanceof Villager v && v!=old && v.isAlive() && !data.ration(id).unloaded()
                    && v.getPersistentData().getInt("AwayRole")==old.getPersistentData().getInt("AwayRole"),"lost citizen");
        }
    }

    private static void terrain(ServerLevel l,int paid) {
        int i=0;
        for (var cell:ORDER.plan().cells) {
            var state=l.getBlockState(ConstructionCommands.position(ORDER,cell));
            require(i++<paid?state.is(ConstructionCommands.block(cell)):state.isAir(),"terrain vs charge");
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var server=event.getServer();
        if (done || !started || server.isDedicatedServer()) return;
        if (founder==null && (connected==null || server.getPlayerList().getPlayer(connected)==null
                || server.getPlayerList().getPlayer(connected).tickCount<60)) return;
        var l=server.overworld();
        long now=l.getGameTime();
        if (founder==null) {
            founder=server.getPlayerList().getPlayer(connected);
            start=now;
            original=AfterfallConfig.ALPHA4_SETTLEMENTS.get();
            AfterfallConfig.ALPHA4_SETTLEMENTS.set(true);
            data=SettlementData.get(server).orElseThrow();
        }
        require(founder.getUUID().equals(connected) && server.isSingleplayerOwner(founder.getGameProfile())
                && server.getPlayerList().getPlayer(connected)==founder && l.getPlayerByUUID(connected)==founder
                && founder.gameMode.getGameModeForPlayer()==GameType.SURVIVAL && founder.isAlive()
                && founder.mayBuild() && CampExpansion.enabled(l) && !HOME.closerToCenterThan(founder.position(),30000),
                "connected distant Survival owner required");
        require(now-start<2200,"timeout at "+now+" stock "+(site()==null?"none":data.depot(site())));
        if (stage==0) {
            require(!l.hasChunkAt(HOME) && !l.hasChunkAt(DESK),"fresh chunks");
            force(l,true);
            stage=1;
        } else if (stage==1 && ready(l)) {
            setup(l);
            stage=2;
        } else if (stage==2 && absent(l)) {
            for (var v:List.of(governor,worker))
                require(v.getRemovalReason()==Entity.RemovalReason.UNLOADED_TO_CHUNK && data.ration(v.getUUID()).unloaded(),
                        "missing unload");
            stock(0);
            absentAt=now;
            clock=data.ration(worker.getUUID()).lastTick();
            mode(Governor.Mode.AUTO);
            stage=3;
        } else if (stage>=3 && stage<=5) {
            require(absent(l),"premature reload");
            long tick=data.ration(worker.getUUID()).lastTick();
            boolean paused=stage==4;
            require(GovernorCommands.permitted(l,data,site())!=paused,"wrong permission");
            if (tick==clock) {
                stock(prepared);
                return;
            }
            require(tick-clock>=Ration.INTERVAL,"early interval");
            clock=tick;
            if (!paused) prepared++;
            stock(prepared);
            if (stage==3) {
                stock(1);
                mode(Governor.Mode.PAUSED);
                pausedAt=now;
                stage=4;
            } else if (stage==4) {
                stock(1);
                mode(Governor.Mode.AUTO);
                stage=5;
            } else if (prepared==3) {
                stock(3);
                require(now-absentAt>=3*Ration.INTERVAL && now-pausedAt>=3*Ration.INTERVAL,"short absence");
                LogUtils.getLogger().info("AF_AWAY prepared=3 charged=0 absentTicks={} paused=1",now-absentAt);
                mode(Governor.Mode.PAUSED);
                force(l,true);
                stage=6;
            } else stock(2);
        } else if (stage==6 && ready(l) && l.getEntity(worker.getUUID())!=null && l.getEntity(governor.getUUID())!=null
                && !data.ration(worker.getUUID()).unloaded() && !data.ration(governor.getUUID()).unloaded()) {
            returned(l);
            stock(3);
            terrain(l,0);
            require(data.governors.office(site()).mode()==Governor.Mode.PAUSED,"pause lost");
            mode(Governor.Mode.AUTO);
            stage=7;
        } else if (stage==7) {
            returned(l);
            var s=site();
            int paid=s.queue().isEmpty()?3:Construction.completed(s);
            terrain(l,paid);
            if (paid<3) {
                var depot=data.depot(s);
                require(s.queue().equals(List.of(ORDER)) && depot.stone()==3-paid && depot.prepared()==3-paid,"double charge");
            } else {
                require(data.depot(s)==null && s.project().isEmpty(),"unspent order");
                pausedAt=now;
                stage=8;
            }
        } else if (stage==8 && now-pausedAt>=Ration.INTERVAL) {
            returned(l);
            terrain(l,3);
            require(data.depot(site())==null && site().queue().isEmpty(),"replayed order");
            force(l,false);
            AfterfallConfig.ALPHA4_SETTLEMENTS.set(original);
            done=true;
        }
    }
}
