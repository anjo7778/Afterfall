package dev.afterfall;

import com.mojang.authlib.GameProfile;
import dev.afterfall.GovernorAnnex.*;
import dev.afterfall.GovernorReports.Frame;
import dev.afterfall.GovernorSurvey.Box;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class GovernorTerrainProof {
    private static final UUID HOME=new UUID(843,1), FOUNDER=new UUID(843,2), CITIZEN=new UUID(843,3);
    private static final BlockPos BASE=new BlockPos(-112000,190,-112000), ANCHOR=new BlockPos(7,0,4);
    private static final ChunkPos FIRST=new ChunkPos(BASE), LAST=new ChunkPos(BASE.south(24));
    private static final String DISTRICT="example:paved";
    private static final Box ROAD=new Box(1,9,13,13);

    private static Frame frame(int right) {
        return new Frame(HOME,FOUNDER,DISTRICT,BASE,ANCHOR,new Box(1,1,right,24));
    }

    private static Survey layout(Frame f) {
        var s=f.scope("clinic");
        return new Survey(DISTRICT,s.world(f.bounds()),s.world(new Box(1,1,13,8)),3,
                List.of(new Road("paved",s.world(ROAD))),List.of(),List.of(),List.of(),Map.of(),
                List.of(new Need("clinic","afterfall:clinic",1,1)),true,true);
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="empty",timeoutTicks=2700)
    public static void pavedApproach(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer,"hosted only");
        h.runAfterDelay(110,()->{
            for (var c:List.of(FIRST,LAST)) h.assertTrue(h.getLevel().setChunkForced(c.x,c.z,true),"fixture ticket");
            ready(h,0);
        });
    }

    private static void ready(GameTestHelper h,int n) {
        var l=h.getLevel();
        if (!GovernorSurvey.complete(l,layout(frame(13)).bounds(),190,6) && n<300) {
            h.runAfterDelay(2,()->ready(h,n+1));
            return;
        }
        ReturnTrip trip;
        try {
            h.assertTrue(n<300,"terrain timeout");
            trip=trial(h);
        } finally { for (var c:List.of(FIRST,LAST)) l.setChunkForced(c.x,c.z,false); }
        h.runAfterDelay(2,()->trip.away(0));
    }

    private static ReturnTrip trial(GameTestHelper h) {
        var l=h.getLevel();
        var p=new Player(l,BASE,0,new GameProfile(FOUNDER,"RoadFounder")) {
            public boolean isCreative(){return false;}
            public boolean isSpectator(){return false;}
        };
        p.getAbilities().mayBuild=true;
        var d=new SettlementData();
        var f=frame(13);
        var a=f.world(ANCHOR);
        h.assertTrue(d.found(HOME,SettlementRoster.Owner.PLAYER,FOUNDER,a.getX(),a.getZ(),Optional.empty()),"home");
        var site=d.settlement(HOME);
        h.assertTrue(d.register(CITIZEN,SettlementRoster.Role.CIVILIAN,new SettlementRoster.Skills(3,2,1),
                new SettlementRoster.Needs(0,0,0),SettlementRoster.Personality.BOLD)
                && d.recruit(CITIZEN,HOME) && d.governors.appoint(site,FOUNDER,CITIZEN,0),"office");
        for (int x=1;x<=13;x++) for (int z=1;z<=24;z++) {
            l.setBlock(BASE.offset(x,-2,z),Blocks.STONE.defaultBlockState(),2);
            l.setBlock(BASE.offset(x,-1,z),(ROAD.contains(x,z)?Blocks.COBBLESTONE:Blocks.DIRT).defaultBlockState(),2);
        }
        var saved=d.save(new CompoundTag(),null);
        var extended=frame(96);
        var partial=new GovernorTerrain(d,site,extended,layout(extended));
        var far=BASE.east(96);
        var forced=new HashSet<Long>(l.getForcedChunks());
        h.assertTrue(!l.hasChunkAt(far) && !partial.observe(l,p) && !partial.observe(l,p)
                && !l.hasChunkAt(far) && forced.equals(l.getForcedChunks())
                && saved.equals(d.save(new CompoundTag(),null)),"partial district loaded or issued");
        var check=new GovernorTerrain(d,site,f,layout(f));
        h.assertTrue(check.observe(l,p),"clear district");
        var option=check.advise(l,p).orElseThrow().getFirst().proposal().orElseThrow();
        h.assertTrue(option.world().equals(BASE.offset(1,0,14)) && option.road().equals("paved")
                && option.rotation()==180,"wrong door or floor");
        var edits=Map.of(BASE.offset(7,0,17),Blocks.BARREL,BASE.offset(7,-2,16),Blocks.REDSTONE_BLOCK,
                BASE.offset(7,0,11),Blocks.OAK_PLANKS,BASE.offset(7,-1,11),Blocks.DIRT,
                BASE.offset(7,-1,16),Blocks.AIR);
        for (var edit:edits.entrySet()) {
            var pos=edit.getKey();
            var old=l.getBlockState(pos);
            var before=d.save(new CompoundTag(),null);
            l.setBlockAndUpdate(pos,edit.getValue().defaultBlockState());
            var equipment=l.getBlockEntity(pos);
            h.assertTrue(edit.getValue()!=Blocks.BARREL || equipment!=null,"missing equipment");
            h.assertTrue(check.advise(l,p).isEmpty() && !check.observe(l,p)
                    && l.getBlockState(pos).is(edit.getValue()) && equipment==l.getBlockEntity(pos)
                    && before.equals(d.save(new CompoundTag(),null)),"unsafe or destructive survey "+pos);
            l.setBlockAndUpdate(pos,old);
            h.assertTrue(check.advise(l,p).isEmpty() && check.observe(l,p)
                    && check.advise(l,p).orElseThrow().getFirst().proposal().orElseThrow().equals(option),"fresh survey");
        }
        var moved=BASE.offset(4,-1,18);
        l.setBlockAndUpdate(moved,Blocks.STONE.defaultBlockState());
        h.assertTrue(check.advise(l,p).isEmpty(),"changed but otherwise valid terrain");
        l.setBlockAndUpdate(moved,Blocks.DIRT.defaultBlockState());
        h.assertTrue(check.advise(l,p).isEmpty() && check.observe(l,p),"stale advice revived");
        h.assertTrue(d.governors.setMode(site,FOUNDER,Governor.Mode.PAUSED),"founder pause");
        var paused=d.save(new CompoundTag(),null);
        h.assertTrue(check.advise(l,p).isEmpty() && !check.observe(l,p) && paused.equals(d.save(new CompoundTag(),null))
                && site.queue().isEmpty() && d.depot(site)==null && forced.equals(l.getForcedChunks()),"override or charge");
        var stock=new Depot(a.getX(),a.getY(),a.getZ(),12,3,9,Optional.empty(),false);
        h.assertTrue(d.update(site,null,stock) && d.governors.setMode(site,FOUNDER,Governor.Mode.ADVISORY)
                && check.observe(l,p) && check.advise(l,p).isPresent(),"stocked pre-departure survey");
        // Leave a gap after the valid observation. Only the fixture controls tickets or repairs the road.
        l.setBlockAndUpdate(GAP,Blocks.AIR.defaultBlockState());
        return new ReturnTrip(h,d,p,check,stock,option,d.save(new CompoundTag(),null));
    }

    private static SettlementData reload(SettlementData d) throws IOException {
        var file=Path.of(System.getenv("A4_SURVEY_DIR")).resolve("clinic.dat");
        var before=d.save(new CompoundTag(),null);
        net.minecraft.nbt.NbtIo.writeCompressed(before,file);
        var loaded=SettlementData.load(net.minecraft.nbt.NbtIo.readCompressed(file,
                net.minecraft.nbt.NbtAccounter.unlimitedHeap()),null);
        if (!before.equals(loaded.save(new CompoundTag(),null))) throw new IllegalStateException("clinic history changed");
        return loaded;
    }

    private static void history(GameTestHelper h,SettlementData original,Player p,GovernorTerrain check,Depot stock)
            throws IOException {
        var l=h.getLevel();
        var f=frame(13);
        var answer=check.advise(l,p).orElseThrow().getFirst();
        var area=answer.proposal().orElseThrow().lot();
        h.assertTrue(check.decline(l,p,answer) && !check.decline(l,p,answer),"repeat refusal");
        var d=reload(original);
        var home=d.settlement(HOME);
        var restored=new GovernorTerrain(d,home,f,layout(f));
        var before=d.save(new CompoundTag(),null);
        h.assertTrue(!restored.observe(l,null) && restored.advise(l,p).isEmpty()
                && !restored.decline(l,p,answer) && before.equals(d.save(new CompoundTag(),null)),"stale clinic ticket");
        var other=new Frame(new UUID(843,4),FOUNDER,DISTRICT,BASE,ANCHOR,f.bounds());
        h.assertTrue(d.lots.withHistory(other,layout(f)).declined().isEmpty()
                && !d.lots.reconsiderClinic(home,p,other,"clinic",area)
                && !d.lots.reconsiderClinic(home,p,f,"other",area),"wrong home or need");
        h.assertTrue(restored.observe(l,p) && restored.advise(l,p).orElseThrow().getFirst().result().equals("no_viable_lot"),
                "lost refusal");
        h.assertTrue(d.lots.reconsiderClinic(home,p,f,"clinic",area) && restored.advise(l,p).isEmpty(),
                "reconsideration must invalidate the ticket");
        var again=reload(d);
        var site=again.settlement(HOME);
        var fresh=new GovernorTerrain(again,site,f,layout(f));
        l.setBlockAndUpdate(GAP,Blocks.AIR.defaultBlockState());
        h.assertTrue(!fresh.observe(l,p) && fresh.advise(l,p).isEmpty(),"reconsideration bypassed road gap");
        l.setBlockAndUpdate(GAP,Blocks.COBBLESTONE.defaultBlockState());
        h.assertTrue(fresh.observe(l,p) && fresh.advise(l,p).orElseThrow().getFirst().equals(answer)
                && site.queue().isEmpty() && site.project().isEmpty() && stock.equals(again.depot(site)),
                "fresh clinic answer or charge");
    }

    private static final BlockPos GAP=BASE.offset(7,-1,11);
    private record ReturnTrip(GameTestHelper h,SettlementData data,Player founder,GovernorTerrain check,
                              Depot stock,Proposal option,CompoundTag departure) {
        private boolean absent() {
            var l=h.getLevel();
            for (var c:List.of(FIRST,LAST)) {
                if (l.getForcedChunks().contains(c.toLong()) || l.hasChunkAt(new BlockPos(c.x<<4,190,c.z<<4))
                        || l.areEntitiesLoaded(c.toLong()) || l.getChunkSource().getChunkNow(c.x,c.z)!=null) return false;
            }
            return true;
        }

        void away(int tries) {
            h.assertTrue(tries<500,"both chunks must leave memory");
            if (!absent()) {
                h.runAfterDelay(2,()->away(tries+1));
                return;
            }
            var l=h.getLevel();
            h.assertTrue(check.advise(l,founder).isEmpty() && !check.observe(l,founder) && absent()
                    && departure.equals(data.save(new CompoundTag(),null)),"unloaded advice or mutation");
            h.runAfterDelay(10,()->{
                h.assertTrue(absent() && !check.observe(l,founder) && absent()
                        && departure.equals(data.save(new CompoundTag(),null)),"observer loaded the district");
                h.assertTrue(data.governors.setMode(data.settlement(HOME),FOUNDER,Governor.Mode.PAUSED),"pause while away");
                for (var c:List.of(FIRST,LAST)) h.assertTrue(l.setChunkForced(c.x,c.z,true),"return ticket");
                back(0,data.save(new CompoundTag(),null));
            });
        }

        void back(int tries,CompoundTag paused) {
            var l=h.getLevel();
            if (tries<300 && !GovernorSurvey.complete(l,layout(frame(13)).bounds(),190,6)) {
                h.runAfterDelay(2,()->back(tries+1,paused));
                return;
            }
            try {
                var site=data.settlement(HOME);
                h.assertTrue(tries<300 && l.getBlockState(GAP).isAir(),"road gap lost on return");
                h.assertTrue(!check.observe(l,founder) && paused.equals(data.save(new CompoundTag(),null))
                        && data.governors.office(site).mode()==Governor.Mode.PAUSED,"founder pause lost");
                h.assertTrue(data.governors.setMode(site,FOUNDER,Governor.Mode.ADVISORY),"resume");
                var before=data.save(new CompoundTag(),null);
                h.assertTrue(!check.observe(l,founder) && check.advise(l,founder).isEmpty()
                        && before.equals(data.save(new CompoundTag(),null)) && l.getBlockState(GAP).isAir(),
                        "broken road accepted or rebuilt");
                l.setBlockAndUpdate(GAP,Blocks.COBBLESTONE.defaultBlockState());
                h.assertTrue(check.advise(l,founder).isEmpty() && check.observe(l,founder),"fresh observation required");
                var fresh=data.save(new CompoundTag(),null);
                for (int i=0;i<2;i++) h.assertTrue(check.advise(l,founder).orElseThrow().getFirst()
                        .proposal().orElseThrow().equals(option),"changed recommendation");
                h.assertTrue(fresh.equals(data.save(new CompoundTag(),null)) && stock.equals(data.depot(site))
                        && site.queue().isEmpty() && site.project().isEmpty(),"duplicate order or charge");
                history(h,data,founder,check,stock);
                Files.createFile(Path.of(System.getenv("A4_SURVEY_DIR")).resolve("terrain"));
            } catch (IOException e) { throw new IllegalStateException(e); }
            finally { for (var c:List.of(FIRST,LAST)) l.setChunkForced(c.x,c.z,false); }
            h.succeed();
        }
    }
}
