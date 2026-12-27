package dev.afterfall;

import static dev.afterfall.GovernorLots.Outcome.*;
import dev.afterfall.GovernorReports.*;
import dev.afterfall.GovernorSurvey.Box;
import com.mojang.authlib.GameProfile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class GovernorAuthorityProof {
    private static final UUID HOME=new UUID(831,1), FOUNDER=new UUID(831,2), CITIZEN=new UUID(831,3);
    private static final UUID OTHER=new UUID(831,4);
    private static final BlockPos ORIGIN=new BlockPos(-96000,180,-96000), ANCHOR=new BlockPos(4,2,8);
    private static final Box BOUNDS=new Box(1,1,14,14), LOT=new Box(8,6,12,10), ROAD=new Box(3,6,7,10);
    private static final Frame FRAME=new Frame(HOME,FOUNDER,"synthetic:quarter",ORIGIN,ANCHOR,BOUNDS);
    private static final ChunkPos CHUNK=new ChunkPos(ORIGIN);

    private static Report report(Request request,int version) {
        return new Report(request,BOUNDS,true,version,"result-"+version,LOT,ROAD,
                new Construction.Order(new UUID(832,version),Construction.Plan.BARRICADE_V1,10,2,8));
    }

    private static CompoundTag snapshot(SettlementData d) { return d.save(new CompoundTag(),null); }

    private static SettlementData reload(SettlementData d) throws IOException {
        Path file=Path.of(System.getenv("A4_SURVEY_DIR")).resolve("authority.dat");
        var before=snapshot(d);
        NbtIo.writeCompressed(before,file);
        var after=SettlementData.load(NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap()),null);
        if (!snapshot(after).equals(before)) throw new IllegalStateException("authority lost");
        return after;
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="empty",timeoutTicks=600)
    public static void reportAuthority(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer,"hosted test only");
        h.runAfterDelay(75,()->{
            h.assertTrue(h.getLevel().setChunkForced(CHUNK.x,CHUNK.z,true),"ticket");
            waitForLoad(h,0);
        });
    }

    private static void waitForLoad(GameTestHelper h,int n) {
        var l=h.getLevel();
        if (!l.areEntitiesLoaded(CHUNK.toLong()) || !l.isPositionEntityTicking(ORIGIN)) {
            h.assertTrue(n<180,"chunk readiness");
            h.runAfterDelay(2,()->waitForLoad(h,n+1));
            return;
        }
        for (var pos:BlockPos.betweenClosed(ORIGIN.offset(3,1,6),ORIGIN.offset(12,1,10)))
            l.setBlockAndUpdate(pos,Blocks.DIRT.defaultBlockState());
        var p=new Player(l,ORIGIN,0,new GameProfile(FOUNDER,"Authority")) {
            public boolean isCreative(){return false;}
            public boolean isSpectator(){return false;}
        };
        p.getAbilities().mayBuild=true;
        var d=new SettlementData();
        var a=FRAME.world(ANCHOR);
        h.assertTrue(d.found(HOME,SettlementRoster.Owner.PLAYER,FOUNDER,a.getX(),a.getZ(),Optional.empty())
                && d.found(OTHER,SettlementRoster.Owner.PLAYER,new UUID(831,5),0,0,Optional.empty()),"homes");
        var site=d.settlement(HOME);
        h.assertTrue(d.register(CITIZEN,SettlementRoster.Role.CIVILIAN,new SettlementRoster.Skills(3,2,1),
                new SettlementRoster.Needs(0,0,0),SettlementRoster.Personality.BOLD)
                && d.recruit(CITIZEN,HOME) && d.governors.appoint(site,FOUNDER,CITIZEN,0),"office");
        var first=d.reports.issue(l,site,p,FRAME,"safety");
        h.assertTrue(first!=null && first.sequence()==1,"initial authority");
        var unchanged=snapshot(d);
        h.runAfterDelay(2,()->{
            try {
                h.assertTrue(d.reports.review(l,site,p,report(first,1))==WAIT && unchanged.equals(snapshot(d)),"age");
                exercise(h,l,p,d,first);
                Files.createFile(Path.of(System.getenv("A4_SURVEY_DIR")).resolve("authority"));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            } finally {
                l.setChunkForced(CHUNK.x,CHUNK.z,false);
            }
            h.succeed();
        });
    }

    private static void exercise(GameTestHelper h,ServerLevel l,Player p,SettlementData d,Request first) throws IOException {
        var site=d.settlement(HOME);
        var request=d.reports.issue(l,site,p,FRAME,"safety");
        var r=report(request,1);
        var old=snapshot(d);
        var wrong=new Frame(HOME,FOUNDER,FRAME.district(),ORIGIN.east(),ANCHOR,BOUNDS);
        var spoof=new Request(wrong,request.need(),request.sequence(),request.requestId(),request.tick());
        var forged=new Request(FRAME,request.need(),request.sequence()+1,request.requestId(),request.tick());
        h.assertTrue(request.sequence()==2 && d.reports.issue(l,site,p,wrong,"safety")==null
                && d.reports.review(l,site,p,report(first,1))==BLOCKED
                && d.reports.review(l,site,p,report(spoof,1))==BLOCKED
                && d.reports.review(l,site,p,report(forged,1))==BLOCKED
                && d.reports.review(l,d.settlement(OTHER),p,r)==BLOCKED,"identity or sequence");
        var partial=new Report(request,new Box(1,1,13,14),true,1,r.notice(),LOT,ROAD,r.localOrder());
        var missing=new Report(request,BOUNDS,false,1,r.notice(),LOT,ROAD,r.localOrder());
        var outside=new Report(request,BOUNDS,true,1,r.notice(),new Box(8,6,15,10),ROAD,r.localOrder());
        h.assertTrue(d.reports.review(l,site,p,partial)==WAIT && d.reports.review(l,site,p,missing)==WAIT
                && d.reports.review(l,site,p,outside)==BLOCKED && old.equals(snapshot(d)),"incomplete report mutated state");
        h.assertTrue(d.reports.review(l,site,p,r)==SHOW,"valid local report");
        var choice=d.reports.published(request);
        h.assertTrue(choice.order().x()==-95990 && choice.order().y()==182 && choice.order().z()==-95992
                && choice.lot().equals(new Box(-95992,-95994,-95988,-95990))
                && choice.road().equals(new Box(-95997,-95994,-95993,-95990)),"world conversion");
        var key=FRAME.scope("safety");
        h.assertTrue(d.lots.shown(site,p,key,choice),"display");
        var pending=snapshot(d);
        h.assertTrue(d.reports.review(l,site,p,report(request,2))==BLOCKED
                && d.reports.approve(l,site,p,partial,choice)==WAIT
                && d.lots.approve(l,site,p,key,choice,choice)==BLOCKED
                && pending.equals(snapshot(d)),"reused sequence or bypass");

        var refused=reload(d);
        var home=refused.settlement(HOME);
        h.assertTrue(refused.lots.decline(home,p,key,choice),"decline");
        refused=reload(refused);
        home=refused.settlement(HOME);
        var declined=refused.reports.issue(l,home,p,FRAME,"safety");
        h.assertTrue(refused.reports.review(l,home,p,report(declined,2))==REFUSED,"lost refusal");
        h.assertTrue(refused.lots.reconsider(home,p,key,choice.lot())
                && refused.reports.review(l,home,p,report(declined,2))==BLOCKED,"withdrawal requires new survey");

        d=reload(d);
        site=d.settlement(HOME);
        h.assertTrue(d.reports.approve(l,site,p,r,choice)==BLOCKED && pending.equals(snapshot(d)),"stale restart");
        var next=d.reports.issue(l,site,p,FRAME,"safety");
        var current=report(next,1);
        h.assertTrue(next.sequence()==3 && d.reports.review(l,site,p,current)==PENDING,"sequence or duplicate notice");
        h.assertTrue(d.reports.approve(l,site,p,current,choice)==ACCEPTED,"fresh approval");
        var accepted=snapshot(d);
        h.assertTrue(d.reports.approve(l,d.settlement(HOME),p,current,choice)==BLOCKED
                && accepted.equals(snapshot(d)) && d.settlement(HOME).queue().size()==1
                && d.depot(d.settlement(HOME))==null,"duplicate approval or charge");
        var cancelled=reload(d);
        h.assertTrue(cancelled.cancel(cancelled.settlement(HOME),0),"manual cancellation");
        var idle=cancelled.settlement(HOME);
        h.assertTrue(cancelled.governors.setMode(idle,FOUNDER,Governor.Mode.AUTO),"resume");
        var retry=cancelled.reports.issue(l,idle,p,FRAME,"safety");
        h.assertTrue(retry.sequence()==4 && cancelled.reports.review(l,idle,p,report(retry,1))==BLOCKED
                && idle.queue().isEmpty(),"cancelled proposal resurrected");
        absent(h,l,p,reload(d),current,choice);
    }

    private static void absent(GameTestHelper h,ServerLevel l,Player p,SettlementData d,Report report,
                               GovernorLots.Choice choice) throws IOException {
        var site=d.settlement(HOME);
        var pos=FRAME.world(ANCHOR);
        var stock=new Depot(pos.getX(),pos.getY(),pos.getZ(),3,0,0,Optional.empty(),false);
        h.assertTrue(d.update(site,null,stock) && d.supply(FOUNDER,CITIZEN,0)
                && d.governors.setMode(site,FOUNDER,Governor.Mode.AUTO)
                && d.governors.dispatch(site,id->true),"assign governor");
        d.presence(CITIZEN,true);
        h.assertTrue(l.getPlayerByUUID(FOUNDER)==null && d.simulate(CITIZEN,200,false,false,true),"away");
        var saved=reload(d);
        var home=saved.settlement(HOME);
        var trip=saved.depot(home);
        var before=snapshot(saved);
        h.assertTrue(trip.prepared()==1 && trip.stone()==3 && Construction.completed(home)==0
                && home.queue().size()==1 && saved.lots.constraints(home).equals(java.util.List.of(choice))
                && !saved.simulate(CITIZEN,200,false,false,true)
                && saved.reports.approve(l,home,null,report,choice)==BLOCKED
                && !GovernorCommands.canDeliver(l,saved,home,null,null)
                && before.equals(snapshot(saved)),"reissued work or absent charge");
        h.assertTrue(saved.governors.setMode(home,FOUNDER,Governor.Mode.PAUSED),"pause work");
        var paused=reload(saved);
        var stopped=paused.settlement(HOME);
        h.assertTrue(paused.simulate(CITIZEN,400,false,false,true) && trip.equals(paused.depot(stopped))
                && !paused.deliver(stopped,paused.depot(stopped),()->{throw new AssertionError("paused placement");}),
                "pause lost on reload");
        h.assertTrue(paused.governors.setMode(stopped,FOUNDER,Governor.Mode.AUTO),"resume work");
        var road=ORIGIN.offset(6,2,6); // accepted road edge outside the default connector
        l.setBlockAndUpdate(road,Blocks.BARREL.defaultBlockState());
        var blocked=reload(paused);
        var at=blocked.settlement(HOME);
        var supply=blocked.depot(at);
        h.assertTrue(GovernorSurvey.check(l,blocked,at,p,null,null,false)==GovernorSurvey.Result.BLOCKED
                && l.getBlockState(road).is(Blocks.BARREL) && trip.equals(supply),"saved permission bypassed equipment");
        l.removeBlock(road,false);
        var order=at.queue().getFirst();
        var cell=order.plan().cells.getFirst();
        var target=ConstructionCommands.position(order,cell);
        h.assertTrue(GovernorSurvey.check(l,blocked,at,p,null,null,false)==GovernorSurvey.Result.CLEAR
                && blocked.deliver(at,supply,()->l.setBlockAndUpdate(target,ConstructionCommands.block(cell).defaultBlockState())),
                "fresh placement");
        var paid=reload(blocked);
        var after=paid.settlement(HOME);
        h.assertTrue(!paid.deliver(after,supply,()->{throw new AssertionError("replayed delivery");})
                && !paid.simulate(CITIZEN,400,false,false,true)
                && paid.reports.approve(l,after,p,report,choice)==BLOCKED
                && paid.depot(after).stone()==2 && paid.depot(after).prepared()==0
                && after.queue().equals(java.util.List.of(order)) && Construction.completed(after)==1
                && l.getBlockState(target).is(ConstructionCommands.block(cell)),"lost progress or double charge");
    }
}
