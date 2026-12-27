package dev.afterfall;

import com.mojang.authlib.GameProfile;
import dev.afterfall.GovernorAnnex.*;
import dev.afterfall.GovernorReports.*;
import dev.afterfall.GovernorSurvey.Box;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import net.neoforged.neoforge.registries.RegisterEvent;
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

/** Isolated hosted JVMs. Only the first seeds the native world. */
@EventBusSubscriber(modid=Afterfall.MOD_ID,bus=EventBusSubscriber.Bus.MOD)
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
    private static boolean pending,unsaved;
    private static String receiptName() { return pending?"0.pending":"0.paid"; }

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

    private static void verify(ServerLevel l,SettlementData d,int paid,int placed) {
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
            require(i++<placed?state.is(ConstructionCommands.block(cell)):state.isAir(),"placed prefix mismatch");
        }
    }

    private static void verifySplit(ServerLevel l,SettlementData d) {
        var site=d.settlement(WALL);
        var stock=d.depot(site);
        var first=ConstructionCommands.position(ORDER,ORDER.plan().cells.getFirst());
        var actor=founder(l,DEFENSE);
        var before=save(d);
        require(!d.disputed(d.settlement(CLINIC)) && !d.governors.dispatch(site,id->true),"cross-home hold or dispatch");
        if (pending) {
            require(d.disputed(site) && l.getBlockState(EDGE).isAir()
                    && !d.update(site,stock,stock.assign(Optional.empty())) && !d.cancel(site,0)
                    && !d.enqueue(site,new Construction.Order(id(8),ORDER.plan(),ORDER.x()+10,ORDER.y(),ORDER.z())),
                    "unconfirmed material became available");
            require(d.governors.setMode(site,FOUNDER,Governor.Mode.AUTO)
                    && d.governors.permitted(site,id->true)
                    && !d.deliver(site,stock,()->{throw new AssertionError("repeated pending placement");})
                    && d.governors.setMode(site,FOUNDER,Governor.Mode.PAUSED),"pending charge or pause");
        } else if (unsaved) {
            require(!d.disputed(site) && l.getBlockState(EDGE).is(Blocks.OAK_PLANKS)
                    && l.getBlockState(first).isAir(),"expected earlier terrain and a paid receipt");
            // Isolate the missing paid cell from the independent road obstruction.
            var old=l.getBlockState(EDGE);
            l.removeBlock(EDGE,false);
            try {
                require(GovernorSurvey.check(l,d,site,actor,null,null,false)==GovernorSurvey.Result.BLOCKED
                        && l.getBlockState(first).isAir(),"automatic rebuild or missing paid cell accepted");
            } finally { l.setBlockAndUpdate(EDGE,old); }
        } else require(l.getBlockState(EDGE).isAir(),"road obstruction returned");
        require(before.equals(save(d)),"split recovery mutated inventory, authority or progress");
    }

    private static void resume(ServerLevel l,SettlementData d,int stage) throws IOException {
        var wall=d.settlement(WALL);
        var care=d.settlement(CLINIC);
        var trip=d.depot(wall);
        var before=save(d);
        var check=new GovernorTerrain(d,care,CARE,layout());
        require(!check.observe(l,null) && !GovernorCommands.canDeliver(l,d,wall,null,null)
                && !d.simulate(BUILDER,400L,false,false,true)
                && !d.deliver(wall,trip,()->{throw new AssertionError("paused replay");})
                && before.equals(save(d)),"mutation without founder");
        var owner=founder(l,CARE);
        require(check.advise(l,owner).isEmpty() && check.observe(l,owner)
                && check.advise(l,owner).orElseThrow().getFirst().result().equals("no_viable_lot"),"lost refusal");
        if (stage>=3) {
            verifySplit(l,d);
            return;
        }
        var world=l.getServer().getWorldPath(LevelResource.ROOT);
        var prior=ledger(world);
        require(GovernorSurvey.complete(l,DEFENSE.scope("bounds").world(DEFENSE.bounds()),182,3),"road not loaded");
        var player=founder(l,DEFENSE);
        require(d.governors.setMode(wall,FOUNDER,Governor.Mode.AUTO)
                && l.getBlockState(EDGE).is(Blocks.OAK_PLANKS)
                && GovernorSurvey.check(l,d,wall,player,null,null,false)==GovernorSurvey.Result.BLOCKED
                && trip.equals(d.depot(wall)),"blocked saved road");
        l.removeBlock(EDGE,false);
        var cell=ORDER.plan().cells.getFirst();
        var pos=ConstructionCommands.position(ORDER,cell);
        if (pending) {
            // The placement callback runs under a reentrancy guard. Exercise unsaved choices before it.
            var refusal=d.lots.withHistory(CARE,layout()).declined().getFirst();
            require(d.lots.reconsiderClinic(care,owner,CARE,"clinic",refusal.area()),"in-memory reconsideration");
        }
        require(GovernorSurvey.check(l,d,wall,player,null,null,false)==GovernorSurvey.Result.CLEAR
                && d.deliver(wall,trip,()->{
                    if (!placeObserved(l,d,pos)) return false;
                    if (pending) {
                        require(d.depot(wall)==trip && Construction.completed(wall)==0
                                && l.getBlockState(pos).is(ConstructionCommands.block(cell)),"wrong pending boundary");
                        try { interrupt(l,d,world,prior); }
                        catch (IOException failure) { throw new IllegalStateException(failure); }
                        throw new IllegalStateException("missing pending interruption");
                    }
                    return true;
                }),
                "fresh road check or placement");
        var next=d.settlement(WALL);
        require(!d.deliver(next,trip,()->{throw new AssertionError("duplicate cell");})
                && d.governors.setMode(next,FOUNDER,Governor.Mode.PAUSED),"replay or pause");
        verify(l,d,1,1);
        interrupt(l,d,world,prior);
        throw new IllegalStateException("missing interruption");
    }

    // Hosted GameTest source set only. A recorded observation is never authority to pay or edit.
    private static final AttachmentType<CompoundTag> EVIDENCE=AttachmentType.builder(()->new CompoundTag())
            .serialize(CompoundTag.CODEC).build();

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(NeoForgeRegistries.Keys.ATTACHMENT_TYPES,
                ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID,"trial_cell_observations"),()->EVIDENCE);
    }

    private enum Observation { UNKNOWN, CONFLICT, MATCH, CHANGED, BREAK_SEEN }
    private static String key(BlockPos pos) { return Long.toString(pos.asLong()); }

    private static CompoundTag identity(ServerLevel level,UUID home,Construction.Order order,int index) {
        var cell=order.plan().cells.get(index);
        var row=new CompoundTag();
        row.putInt("Version",1);
        row.putString("Dimension",level.dimension().location().toString());
        row.putUUID("Home",home);
        row.putUUID("Order",order.id());
        row.putString("Plan",order.plan().name());
        row.putInt("Index",index);
        row.putLong("Position",ConstructionCommands.position(order,cell).asLong());
        row.put("Expected",NbtUtils.writeBlockState(ConstructionCommands.block(cell).defaultBlockState()));
        return row;
    }

    private static Observation inspect(ServerLevel level,UUID home,Construction.Order order,int index) {
        var cell=order.plan().cells.get(index);
        var pos=ConstructionCommands.position(order,cell);
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if (chunk==null || !chunk.hasData(EVIDENCE)) return Observation.UNKNOWN;
        var rows=chunk.getData(EVIDENCE);
        if (!rows.contains(key(pos))) return Observation.UNKNOWN;
        var row=rows.getCompound(key(pos));
        if (!row.getCompound("Identity").equals(identity(level,home,order,index))) return Observation.CONFLICT;
        if (row.contains("BreakAttempt")) return Observation.BREAK_SEEN;
        return chunk.getBlockState(pos).equals(ConstructionCommands.block(cell).defaultBlockState())
                ? Observation.MATCH : Observation.CHANGED;
    }

    private static boolean placeObserved(ServerLevel level,SettlementData d,BlockPos pos) {
        var home=d.settlement(WALL);
        var cell=ORDER.plan().cells.getFirst();
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if (chunk==null || !level.getServer().isSameThread() || !home.queue().getFirst().equals(ORDER)
                || Construction.completed(home)!=0 || !pos.equals(ConstructionCommands.position(ORDER,cell))
                || !chunk.getBlockState(pos).isAir() || inspect(level,WALL,ORDER,0)!=Observation.UNKNOWN) return false;
        var expected=ConstructionCommands.block(cell).defaultBlockState();
        if (!level.setBlockAndUpdate(pos,expected)) return false;
        require(chunk.getBlockState(pos).equals(expected),"placement changed in callback");
        var rows=chunk.getData(EVIDENCE).copy();
        require(!rows.contains(key(pos)),"conflicting observation");
        var row=new CompoundTag();
        row.put("Identity",identity(level,WALL,ORDER,0));
        rows.put(key(pos),row);
        chunk.setData(EVIDENCE,rows);
        chunk.setUnsaved(true);
        return inspect(level,WALL,ORDER,0)==Observation.MATCH;
    }

    @EventBusSubscriber(modid=Afterfall.MOD_ID)
    public static final class Edits {
        @SubscribeEvent(receiveCanceled=true)
        public static void attempted(BlockEvent.BreakEvent event) {
            if (!(event.getLevel() instanceof ServerLevel level) || !(level.getServer() instanceof GameTestServer)
                    || !level.getServer().isSameThread()) return;
            var pos=event.getPos();
            var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
            if (chunk==null || !chunk.hasData(EVIDENCE)) return;
            var rows=chunk.getData(EVIDENCE).copy();
            if (!rows.contains(key(pos),Tag.TAG_COMPOUND)) return;
            var row=rows.getCompound(key(pos));
            if (!row.contains("BreakAttempt")) row.putUUID("BreakAttempt",event.getPlayer().getUUID());
            if (!event.isCanceled()) row.putUUID("OpenAttempt",event.getPlayer().getUUID());
            chunk.setData(EVIDENCE,rows);
            chunk.setUnsaved(true);
        }
    }

    private static void checkEvidence(ServerLevel l,SettlementData d,int stage) {
        var expected=stage<3 || unsaved ? Observation.UNKNOWN
                : !pending && stage>=4 ? Observation.BREAK_SEEN : Observation.MATCH;
        require(inspect(l,WALL,ORDER,0)==expected && inspect(l,WALL,ORDER,1)==Observation.UNKNOWN,
                "chunk observation "+stage+" expected "+expected+" got "+inspect(l,WALL,ORDER,0));
        if (expected==Observation.UNKNOWN) return;
        var other=new Construction.Order(id(90),ORDER.plan(),ORDER.x(),ORDER.y(),ORDER.z());
        require(inspect(l,CLINIC,ORDER,0)==Observation.CONFLICT && inspect(l,WALL,other,0)==Observation.CONFLICT,
                "wrong settlement or order inherited evidence");
        if (pending) return;
        var before=save(d);
        var cell=ORDER.plan().cells.getFirst();
        var pos=ConstructionCommands.position(ORDER,cell);
        var owner=founder(l,DEFENSE);
        if (stage>=4) {
            var row=l.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4).getData(EVIDENCE).getCompound(key(pos));
            require(FOUNDER.equals(row.getUUID("BreakAttempt")) && (stage==4 ? !row.contains("OpenAttempt")
                    : FOUNDER.equals(row.getUUID("OpenAttempt"))),"wrong persisted break observation");
        }
        if (stage==3) {
            // An unobserved change proves a mismatch. An identical replacement alone cannot prove ownership.
            require(l.removeBlock(pos,false) && inspect(l,WALL,ORDER,0)==Observation.CHANGED,"unobserved change");
            require(l.setBlockAndUpdate(pos,ConstructionCommands.block(cell).defaultBlockState())
                    && inspect(l,WALL,ORDER,0)==Observation.MATCH,"same-state ambiguity");
            var canceled=new BlockEvent.BreakEvent(l,pos,l.getBlockState(pos),owner);
            canceled.setCanceled(true);
            NeoForge.EVENT_BUS.post(canceled);
            require(l.getBlockState(pos).is(ConstructionCommands.block(cell))
                    && inspect(l,WALL,ORDER,0)==Observation.BREAK_SEEN,"canceled break is only an attempt");
        } else if (stage==4) {
            var edit=new BlockEvent.BreakEvent(l,pos,l.getBlockState(pos),owner);
            NeoForge.EVENT_BUS.post(edit);
            require(!edit.isCanceled() && l.removeBlock(pos,false),"synthetic removal");
        } else if (stage==5) {
            require(l.getBlockState(pos).isAir() && !placeObserved(l,d,pos)
                    && l.getBlockState(pos).isAir(),"removed cell rebuilt");
            require(l.setBlockAndUpdate(pos,ConstructionCommands.block(cell).defaultBlockState()),"fixture replacement");
        }
        require(inspect(l,WALL,ORDER,0)==Observation.BREAK_SEEN && before.equals(save(d)),
                "lost edit history or changed ledger");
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

    private static Path receipt(Path world) {
        return world.resolve("data/afterfall_deliveries").resolve(WALL.toString()).resolve(ORDER.id().toString());
    }

    private static void oneReceipt(Path world) throws IOException {
        var file=receipt(world).resolve(receiptName());
        try (var files=Files.list(receipt(world))) {
            require(files.count()==1 && Files.size(file)>0,"expected exactly one delivery record");
        }
        require(Files.mismatch(file,ROOT.resolve("expected-payment"))==-1,"receipt changed");
    }

    private static void checkpoint(ServerLevel l,SettlementData d,Path world) throws IOException {
        for (var c:CHUNKS) require(l.setChunkForced(c.x,c.z,false),"release fixture ticket");
        for (var c:CHUNKS) require(!l.getForcedChunks().contains(c.toLong()),"fixture ticket persisted");
        l.getServer().saveEverything(false,true,true);
        files(world);
        require(ledger(world).equals(save(d)),"native save mismatch");
    }

    private static void interrupt(ServerLevel l,SettlementData d,Path world,CompoundTag prior) throws IOException {
        require(l.getServer() instanceof GameTestServer && "true".equals(System.getenv("GITHUB_ACTIONS"))
                && "github-hosted".equals(System.getenv("A4_RUNNER")), "isolated hosted GameTest only");
        var root=ROOT.toRealPath();
        require(root.getParent().equals(Path.of(System.getenv("RUNNER_TEMP")).toRealPath())
                && root.getFileName().toString().startsWith("a4-native-")
                && world.toRealPath().startsWith(Path.of(System.getenv("GITHUB_WORKSPACE")).toRealPath().resolve("run"))
                && Files.isRegularFile(root.resolve("pass1")) && Files.readString(root.resolve("stage")).trim().equals("2"),
                "wrong hosted world or stage");
        // Only the pending case and the original control flush terrain before exit.
        if (!unsaved) l.getChunkSource().save(true);
        require(ledger(world).equals(prior) && !prior.equals(save(d)),"expected an older durable ledger");
        Files.copy(receipt(world).resolve(receiptName()),root.resolve("expected-payment"));
        oneReceipt(world);
        // Negative control: these edits exist only in memory and must not become durable by accident.
        if (!pending) {
            var refusal=d.lots.withHistory(CARE,layout()).declined().getFirst();
            require(d.lots.reconsiderClinic(d.settlement(CLINIC),founder(l,CARE),CARE,"clinic",refusal.area())
                    && d.governors.setMode(d.settlement(WALL),FOUNDER,Governor.Mode.AUTO),"unsaved override");
        }
        require(d.governors.office(d.settlement(WALL)).mode()==Governor.Mode.AUTO
                && d.lots.withHistory(CARE,layout()).declined().isEmpty()
                && ledger(world).equals(prior),"unsaved control");
        Runtime.getRuntime().addShutdownHook(new Thread(()->{
            try { Files.createFile(root.resolve("graceful")); }
            catch (IOException failure) { throw new IllegalStateException(failure); }
        }));
        Files.createFile(root.resolve("armed"));
        // This disposable GameTest JVM only. No external process selection or shutdown.
        Runtime.getRuntime().halt(86);
    }

    private static void run(ServerLevel l) throws IOException {
        int stage=Integer.parseInt(Files.readString(ROOT.resolve("stage")).trim());
        require(stage>=1 && stage<=6,"stage");
        var window=Files.readString(ROOT.resolve("window")).trim();
        pending=window.equals("pending");
        unsaved=window.equals("unsaved");
        require(pending || unsaved || window.equals("control"),"unknown window");
        Files.createFile(ROOT.resolve("jvm-"+ProcessHandle.current().pid()));
        var server=l.getServer();
        var world=server.getWorldPath(LevelResource.ROOT);
        var d=SettlementData.fromStorage(l.getDataStorage()).orElseThrow();
        if (stage>1) require(ledger(world).equals(save(d)),"ledger mismatch before journal replay");
        if (stage>=3) {
            require(Files.isRegularFile(ROOT.resolve("armed")) && Files.notExists(ROOT.resolve("graceful"))
                    && Files.notExists(ROOT.resolve("pass2")),"missing abrupt stop");
            oneReceipt(world);
            var wall=d.settlement(WALL);
            int done=stage==3 || pending?0:1;
            require(Construction.completed(wall)==done && d.depot(wall).stone()==3-done
                    && d.depot(wall).prepared()==1-done && d.governors.office(wall).mode()==Governor.Mode.PAUSED
                    && d.lots.withHistory(CARE,layout()).declined().size()==1,"wrong durable checkpoint");
        }
        d.openReceipts(world.resolve("data/afterfall_deliveries"));
        if (stage==1) {
            require(d.settlements().isEmpty() && d.survivors().isEmpty(),"fresh world required");
            seed(l,d);
            var reserved=d.depot(d.settlement(WALL));
            require(d.simulate(BUILDER,400,false,false,true) && reserved.equals(d.depot(d.settlement(WALL))),
                    "paused preparation");
            spawn(l,CARE,MEDIC);
            spawn(l,DEFENSE,BUILDER);
        } else {
            files(world);
            if (stage>=3) oneReceipt(world);
            census(l,CARE,MEDIC);
            census(l,DEFENSE,BUILDER);
            verify(l,d,stage==2 || pending?0:1,stage==2 || unsaved || stage==5?0:1);
            if (stage==2) checkEvidence(l,d,stage);
            resume(l,d,stage);
        }
        census(l,CARE,MEDIC);
        census(l,DEFENSE,BUILDER);
        checkEvidence(l,d,stage);
        verify(l,d,stage==1 || pending?0:1,stage==1 || unsaved || stage==4 && !pending?0:1);
        require(d.disputed(d.settlement(WALL))==(stage>=3 && pending)
                && !d.disputed(d.settlement(CLINIC)),"wrong disputed stock");
        checkpoint(l,d,world);
        if (stage>=3) oneReceipt(world);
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
