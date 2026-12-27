package dev.afterfall;

import com.mojang.authlib.GameProfile;
import dev.afterfall.GovernorAnnex.*;
import dev.afterfall.GovernorReports.*;
import dev.afterfall.GovernorSurvey.Box;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Three separate hosted JVMs. Only the first seeds the native world. */
@GameTestHolder(Afterfall.MOD_ID)
public final class GovernorRestartProof {
    private static final UUID CLINIC=id(1), WALL=id(2), OWNER=id(3), FOUNDER=id(4), MEDIC=id(5), BUILDER=id(6);
    private static final BlockPos A=new BlockPos(-112000,190,-112000), B=new BlockPos(-96000,180,-96000);
    private static final Frame CARE=new Frame(CLINIC,OWNER,"example:paved",A,new BlockPos(7,0,4),new Box(1,1,13,24));
    private static final Frame DEFENSE=new Frame(WALL,FOUNDER,"example:paved",B,new BlockPos(4,2,8),new Box(1,1,14,14));
    private static final Construction.Order ORDER=new Construction.Order(id(7),Construction.Plan.BARRICADE_V1,
            B.getX()+10,B.getY()+2,B.getZ()+8);
    private static final BlockPos EDGE=B.offset(6,2,6);
    private static final List<ChunkPos> CHUNKS=List.of(new ChunkPos(A),new ChunkPos(A.south(24)),new ChunkPos(B));
    private static final Path ROOT=Path.of(System.getenv("A4_SURVEY_DIR"));
    private static UUID id(int i) { return new UUID(853,i); }
    private static void require(boolean ok,String why) { if (!ok) throw new IllegalStateException(why); }

    private static Survey layout() {
        var s=CARE.scope("clinic");
        return new Survey(CARE.district(),s.world(CARE.bounds()),s.world(new Box(1,1,13,8)),3,
                List.of(new Road("paved",s.world(new Box(1,9,13,13)))),List.of(),List.of(),List.of(),Map.of(),
                List.of(new Need("clinic","afterfall:clinic",1,1)),true,true);
    }

    private static Player founder(ServerLevel l,Frame f) {
        var p=new Player(l,f.origin(),0,new GameProfile(f.founder(),"TestFounder")) {
            public boolean isCreative(){return false;}
            public boolean isSpectator(){return false;}
        };
        p.getAbilities().mayBuild=true;
        return p;
    }

    private static void settle(SettlementData d,Frame f,UUID resident) {
        var a=f.world(f.localHome());
        require(d.found(f.home(),SettlementRoster.Owner.PLAYER,f.founder(),a.getX(),a.getZ(),Optional.empty())
                && d.register(resident,SettlementRoster.Role.CIVILIAN,new SettlementRoster.Skills(3,2,1),
                new SettlementRoster.Needs(0,0,0),SettlementRoster.Personality.BOLD)
                && d.recruit(resident,f.home()) && d.governors.appoint(d.settlement(f.home()),f.founder(),resident,0),
                "found and appoint");
    }

    private static Depot stock(Frame f,int stone,int logs,int planks) {
        var a=f.world(f.localHome());
        return new Depot(a.getX(),a.getY(),a.getZ(),stone,logs,planks,Optional.empty(),false);
    }

    private static CompoundTag save(SettlementData d) { return d.save(new CompoundTag(),null); }

    private static void seed(ServerLevel l,SettlementData d) {
        for (int x=1;x<=13;x++) for (int z=1;z<=24;z++) {
            l.setBlock(A.offset(x,-2,z),Blocks.STONE.defaultBlockState(),2);
            l.setBlock(A.offset(x,-1,z),(z>=9 && z<=13?Blocks.COBBLESTONE:Blocks.DIRT).defaultBlockState(),2);
        }
        for (var pos:BlockPos.betweenClosed(B.offset(3,1,6),B.offset(12,1,10)))
            l.setBlock(pos,Blocks.DIRT.defaultBlockState(),2);
        settle(d,CARE,MEDIC);
        settle(d,DEFENSE,BUILDER);
        var care=d.settlement(CLINIC);
        var owner=founder(l,CARE);
        var adapter=new GovernorTerrain(d,care,CARE,layout());
        require(d.update(care,null,stock(CARE,12,3,9)) && adapter.observe(l,owner),"clinic preview");
        var choice=adapter.advise(l,owner).orElseThrow().getFirst();
        require(choice.proposal().isPresent() && adapter.decline(l,owner,choice),"clinic refusal");
        var home=d.settlement(WALL);
        var player=founder(l,DEFENSE);
        var ticket=d.reports.issue(l,home,player,DEFENSE,"safety");
        var report=new Report(ticket,DEFENSE.bounds(),true,1,"safety-1",new Box(8,6,12,10),new Box(3,6,7,10),
                new Construction.Order(ORDER.id(),ORDER.plan(),10,2,8));
        require(d.reports.review(l,home,player,report)==GovernorLots.Outcome.SHOW
                && d.reports.approve(l,home,player,report,d.reports.published(ticket))==GovernorLots.Outcome.ACCEPTED,
                "approve wall");
        home=d.settlement(WALL);
        require(d.update(home,null,stock(DEFENSE,3,0,0)) && d.supply(FOUNDER,BUILDER,0)
                && d.governors.setMode(home,FOUNDER,Governor.Mode.AUTO) && d.governors.dispatch(home,id->true),"dispatch");
        d.presence(BUILDER,true);
        require(d.simulate(BUILDER,200,false,false,true) && !d.simulate(BUILDER,200,false,false,true)
                && d.governors.setMode(home,FOUNDER,Governor.Mode.PAUSED),"prepare and pause");
        l.setBlockAndUpdate(EDGE,Blocks.OAK_PLANKS.defaultBlockState());
    }

    private static void verify(ServerLevel l,SettlementData d,int paid) {
        var care=d.settlement(CLINIC);
        var wall=d.settlement(WALL);
        require(l.getPlayerByUUID(OWNER)==null && l.getPlayerByUUID(FOUNDER)==null,"unexpected online founder");
        require(d.survivors().size()==2 && d.settlements().size()==2 && CARE.matches(care) && DEFENSE.matches(wall)
                && d.memberHome(MEDIC)==care && d.memberHome(BUILDER)==wall
                && d.governors.office(care).citizen().equals(MEDIC)
                && d.governors.office(wall).citizen().equals(BUILDER),"identity or membership");
        require(care.queue().isEmpty() && care.project().isEmpty() && stock(CARE,12,3,9).equals(d.depot(care))
                && d.lots.withHistory(CARE,layout()).declined().size()==1
                && d.lots.withHistory(DEFENSE,layout()).declined().isEmpty(),"refusal or clinic stock");
        var depot=stock(DEFENSE,3-paid,0,0).assign(Optional.of(BUILDER));
        if (paid==0) depot=depot.prepare(wall);
        require(wall.queue().equals(List.of(ORDER)) && Construction.completed(wall)==paid
                && d.governors.office(wall).mode()==Governor.Mode.PAUSED
                && ORDER.id().equals(d.governors.office(wall).order())
                && d.lots.constraints(wall).size()==1 && d.lots.constraints(wall).getFirst().order().equals(ORDER)
                && depot.equals(d.depot(wall)),"order, reservation, pause or charge");
        int i=0;
        for (var cell:ORDER.plan().cells) {
            var state=l.getBlockState(ConstructionCommands.position(ORDER,cell));
            require(i++<paid?state.is(ConstructionCommands.block(cell)):state.isAir(),"placed prefix mismatch");
        }
    }

    private static void resume(ServerLevel l,SettlementData d,int stage) {
        var wall=d.settlement(WALL);
        var care=d.settlement(CLINIC);
        var trip=d.depot(wall);
        var before=save(d);
        var check=new GovernorTerrain(d,care,CARE,layout());
        require(!check.observe(l,null) && !GovernorCommands.canDeliver(l,d,wall,null,null)
                && !d.simulate(BUILDER,(stage-1)*200L,false,false,true)
                && !d.deliver(wall,trip,()->{throw new AssertionError("paused replay");})
                && before.equals(save(d)),"mutation without founder");
        var owner=founder(l,CARE);
        require(check.advise(l,owner).isEmpty() && check.observe(l,owner)
                && check.advise(l,owner).orElseThrow().getFirst().result().equals("no_viable_lot"),"lost refusal");
        if (stage==3) {
            require(l.getBlockState(EDGE).isAir() && !d.governors.dispatch(wall,id->true),"duplicate assignment");
            return;
        }
        require(d.simulate(BUILDER,400,false,false,true) && trip.equals(d.depot(wall)),"paused preparation");
        var player=founder(l,DEFENSE);
        require(d.governors.setMode(wall,FOUNDER,Governor.Mode.AUTO)
                && l.getBlockState(EDGE).is(Blocks.OAK_PLANKS)
                && GovernorSurvey.check(l,d,wall,player,null,null,false)==GovernorSurvey.Result.BLOCKED
                && trip.equals(d.depot(wall)),"blocked saved road");
        l.removeBlock(EDGE,false);
        var cell=ORDER.plan().cells.getFirst();
        var pos=ConstructionCommands.position(ORDER,cell);
        require(GovernorSurvey.check(l,d,wall,player,null,null,false)==GovernorSurvey.Result.CLEAR
                && d.deliver(wall,trip,()->l.setBlockAndUpdate(pos,ConstructionCommands.block(cell).defaultBlockState())),
                "fresh road check or placement");
        var next=d.settlement(WALL);
        require(!d.deliver(next,trip,()->{throw new AssertionError("duplicate cell");})
                && d.governors.setMode(next,FOUNDER,Governor.Mode.PAUSED),"replay or pause");
    }

    private static void spawn(ServerLevel l,Frame f,UUID id) {
        var resident=EntityType.VILLAGER.create(l);
        require(resident!=null && l.getEntity(id)==null,"unexpected existing citizen");
        var pos=f.world(f.localHome());
        resident.setUUID(id);
        resident.setNoAi(true);
        resident.setInvulnerable(true);
        resident.setPersistenceRequired();
        resident.setPos(pos.getX()+0.5,pos.getY(),pos.getZ()+0.5);
        resident.getPersistentData().putUUID("ProofHome",f.home());
        require(l.addFreshEntity(resident),"spawn citizen");
    }

    private static void census(ServerLevel l,Frame f,UUID id) {
        var pos=f.world(f.localHome());
        var residents=l.getEntitiesOfClass(Villager.class,new AABB(pos).inflate(24));
        require(residents.size()==1 && residents.getFirst()==l.getEntity(id),"lost or duplicate resident "+id);
        var v=residents.getFirst();
        require(v.isAlive() && v.getUUID().equals(id) && v.blockPosition().equals(pos)
                && v.getPersistentData().getUUID("ProofHome").equals(f.home()),"changed citizen");
    }

    private static void files(Path world) throws IOException {
        for (var c:CHUNKS) {
            String file="r."+(c.x>>5)+"."+(c.z>>5)+".mca";
            for (String kind:List.of("region","entities"))
                require(Files.size(world.resolve(kind).resolve(file))>8192,"missing native "+kind+" payload");
        }
    }

    private static CompoundTag ledger(Path world) throws IOException {
        var file=world.resolve("data").resolve(SettlementData.FILE_NAME+".dat");
        require(Files.isRegularFile(file),"missing native settlement save");
        return NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap()).getCompound("data");
    }

    private static void run(ServerLevel l) throws IOException {
        int stage=Integer.parseInt(Files.readString(ROOT.resolve("stage")).trim());
        require(stage>=1 && stage<=3,"stage");
        Files.createFile(ROOT.resolve("jvm-"+ProcessHandle.current().pid()));
        var server=l.getServer();
        var world=server.getWorldPath(LevelResource.ROOT);
        var d=SettlementData.fromStorage(l.getDataStorage()).orElseThrow();
        d.openReceipts(world.resolve("data/afterfall_deliveries"));
        if (stage==1) {
            require(d.settlements().isEmpty() && d.survivors().isEmpty(),"fresh world required");
            seed(l,d);
            spawn(l,CARE,MEDIC);
            spawn(l,DEFENSE,BUILDER);
        } else {
            files(world);
            require(ledger(world).equals(save(d)),"ledger mismatch after native reopen");
            census(l,CARE,MEDIC);
            census(l,DEFENSE,BUILDER);
            verify(l,d,stage-2);
            resume(l,d,stage);
        }
        census(l,CARE,MEDIC);
        census(l,DEFENSE,BUILDER);
        verify(l,d,stage==1?0:1);
        require(!d.disputed(d.settlement(WALL)) && !d.disputed(d.settlement(CLINIC)),"stock dispute");
        // Save the plots, never the harness tickets. The next process must acquire them anew.
        for (var c:CHUNKS) require(l.setChunkForced(c.x,c.z,false),"release fixture ticket");
        for (var c:CHUNKS) require(!l.getForcedChunks().contains(c.toLong()),"fixture ticket persisted");
        server.saveEverything(false,true,true);
        files(world);
        require(ledger(world).equals(save(d)),"native save mismatch");
        Files.createFile(ROOT.resolve("pass"+stage));
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="empty",timeoutTicks=1100)
    public static void restart(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer,"hosted only");
        h.runAfterDelay(90,()->{
            for (var c:CHUNKS) require(h.getLevel().setChunkForced(c.x,c.z,true),"unexpected saved ticket "+c);
            ready(h,0);
        });
    }

    private static void ready(GameTestHelper h,int tries) {
        var l=h.getLevel();
        if (tries<400 && (!GovernorSurvey.complete(l,layout().bounds(),190,6)
                || !GovernorSurvey.complete(l,DEFENSE.scope("bounds").world(DEFENSE.bounds()),182,3))) {
            h.runAfterDelay(2,()->ready(h,tries+1));
            return;
        }
        try {
            require(tries<400,"district timeout");
            run(l);
        } catch (IOException e) { throw new IllegalStateException(e); }
        finally { for (var c:CHUNKS) l.setChunkForced(c.x,c.z,false); }
        h.succeed();
    }
}
