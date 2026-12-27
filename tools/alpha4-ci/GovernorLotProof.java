package dev.afterfall;

import static dev.afterfall.GovernorLots.Outcome.*;
import com.mojang.authlib.GameProfile;
import dev.afterfall.GovernorLots.Choice;
import dev.afterfall.GovernorLots.Scope;
import dev.afterfall.GovernorSurvey.Box;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Phase 3 ONE_LOT dimensions translated into an invented native flat district. No imported blueprint. */
@GameTestHolder(Afterfall.MOD_ID)
public final class GovernorLotProof {
    private static final UUID HOME=new UUID(824,1), OWNER=new UUID(824,2), WORKER=new UUID(824,3);
    private static final BlockPos ORIGIN=new BlockPos(-32064,190,-32064);
    private static final Scope NEED=new Scope(HOME,"afterfall:full_citadel",ORIGIN,"housing");
    private static final Box FIRST=NEED.world(new Box(60,56,79,71));
    private static final Box SECOND=NEED.world(new Box(36,56,55,71));
    private static final Box ROAD=NEED.world(new Box(36,51,79,55));
    private static final BlockPos BASE=ORIGIN.offset(58,0,53);

    private static Choice proposal(int revision,Box area,int x) {
        return new Choice(revision,"notice-"+revision,area,ROAD,new Construction.Order(new UUID(825,revision),
                Construction.Plan.SHELTER_V1,ORIGIN.getX()+x,ORIGIN.getY(),ORIGIN.getZ()+61));
    }

    private static SettlementData reload(SettlementData d, Path file) throws IOException {
        var saved=d.save(new CompoundTag(),null);
        NbtIo.writeCompressed(saved,file);
        var copy=SettlementData.load(NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap()),null);
        if (!saved.equals(copy.save(new CompoundTag(),null))) throw new IllegalStateException("changed on reload");
        return copy;
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="empty",timeoutTicks=600)
    public static void founderDecisions(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer,"isolated fixture");
        h.runAfterDelay(80,()->{
            tickets(h.getLevel(),true);
            ready(h,0);
        });
    }

    private static void tickets(ServerLevel l,boolean hold) {
        for(int x=2;x<=5;x++) for(int z=3;z<=4;z++)
            l.setChunkForced((ORIGIN.getX()>>4)+x,(ORIGIN.getZ()>>4)+z,hold);
    }

    private static void ready(GameTestHelper h,int attempt) {
        var level=h.getLevel();
        for(int x=2;x<=5;x++) for(int z=3;z<=4;z++) {
            var p=ORIGIN.offset(x*16,0,z*16);
            if (!level.isPositionEntityTicking(p) || !level.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.asLong(p))) {
                h.assertTrue(attempt<200,"district not ready");
                h.runAfterDelay(2,()->ready(h,attempt+1));
                return;
            }
        }
        try {
            var dir=Path.of(System.getenv("A4_SURVEY_DIR"));
            run(h,level,dir.resolve("district.dat"));
            Files.createFile(dir.resolve("decisions"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } finally {
            tickets(level,false);
        }
        h.succeed();
    }

    private static void run(GameTestHelper h, ServerLevel level, Path file) throws IOException {
        for (var pos:BlockPos.betweenClosed(ORIGIN.offset(36,-1,51),ORIGIN.offset(79,-1,71)))
            level.setBlockAndUpdate(pos,Blocks.DIRT.defaultBlockState());
        var p=new Player(level,BASE,0,new GameProfile(OWNER,"LotFounder")) {
            public boolean isCreative(){ return false; }
            public boolean isSpectator(){ return false; }
        };
        p.getAbilities().mayBuild=true;
        var d=new SettlementData();
        h.assertTrue(d.found(HOME,SettlementRoster.Owner.PLAYER,OWNER,BASE.getX(),BASE.getZ(),Optional.empty()),"home");
        var site=d.settlement(HOME);
        h.assertTrue(d.register(WORKER,SettlementRoster.Role.CIVILIAN,new SettlementRoster.Skills(2,1,1),
                new SettlementRoster.Needs(0,0,0),SettlementRoster.Personality.BOLD)
                && d.recruit(WORKER,HOME) && d.governors.appoint(site,OWNER,WORKER,0),"office");
        var a=proposal(1,FIRST,65);
        h.assertTrue(d.lots.offer(level,site,p,NEED,a)==SHOW,"first notice");
        d=reload(d,file);
        site=d.settlement(HOME);
        h.assertTrue(d.lots.offer(level,site,p,NEED,a)==SHOW && d.lots.shown(site,p,NEED,a),"failed display retry");
        d=reload(d,file);
        site=d.settlement(HOME);
        h.assertTrue(d.lots.offer(level,site,p,NEED,a)==PENDING && d.lots.decline(site,p,NEED,a),"decline");
        d=reload(d,file);
        site=d.settlement(HOME);
        var revised=proposal(2,SECOND,50);
        h.assertTrue(d.lots.offer(level,site,p,NEED,proposal(2,FIRST,67))==REFUSED,"renamed refused land");
        var shifted=new Scope(HOME,NEED.district(),ORIGIN.east(),NEED.need());
        h.assertTrue(d.lots.offer(level,site,p,shifted,revised)==WAIT,"changed frame");
        h.assertTrue(d.lots.offer(level,site,p,NEED,revised)==SHOW && d.lots.shown(site,p,NEED,revised),"alternative");
        var waiting=d.save(new CompoundTag(),null);
        var incomplete=proposal(3,NEED.world(new Box(-12,56,55,71)),50);
        var remote=ORIGIN.offset(-12,0,56);
        boolean loaded=level.hasChunkAt(remote);
        h.assertTrue(!level.isPositionEntityTicking(remote) && d.lots.offer(level,site,p,NEED,incomplete)==WAIT
                && loaded==level.hasChunkAt(remote) && waiting.equals(d.save(new CompoundTag(),null)),"unseen lot");
        h.assertTrue(d.lots.approve(level,site,p,NEED,a,revised)==BLOCKED
                && d.lots.approve(level,site,p,NEED,revised,proposal(3,SECOND,47))==BLOCKED,"stale approval");
        var occupied=ORIGIN.offset(36,0,71);
        level.setBlockAndUpdate(occupied,Blocks.BARREL.defaultBlockState());
        h.assertTrue(d.lots.approve(level,site,p,NEED,revised,revised)==BLOCKED
                && level.getBlockState(occupied).is(Blocks.BARREL)
                && waiting.equals(d.save(new CompoundTag(),null)),"newly occupied lot");
        level.removeBlock(occupied,false);
        var manual=reload(d,file);
        h.assertTrue(manual.enqueue(manual.settlement(HOME),a.order()),"manual choice");
        manual=reload(manual,file);
        var chosen=manual.settlement(HOME);
        h.assertTrue(manual.lots.approve(level,chosen,p,NEED,revised,revised)==BLOCKED
                && chosen.queue().size()==1 && chosen.queue().getFirst().equals(a.order()),"manual override");
        h.assertTrue(manual.cancel(chosen,0),"manual cancel");
        var idle=manual.settlement(HOME);
        h.assertTrue(manual.governors.setMode(idle,OWNER,Governor.Mode.AUTO)
                && manual.lots.approve(level,idle,p,NEED,revised,revised)==BLOCKED,"resurrected proposal");
        d=reload(d,file);
        site=d.settlement(HOME);
        h.assertTrue(d.lots.offer(level,site,p,NEED,revised)==PENDING
                && d.lots.approve(level,site,p,NEED,revised,revised)==ACCEPTED,"fresh approval");
        d=reload(d,file);
        site=d.settlement(HOME);
        h.assertTrue(d.lots.approve(level,site,p,NEED,revised,revised)==BLOCKED
                && site.queue().size()==1 && d.depot(site)==null,"duplicate or charge");
        var edge=ORIGIN.offset(79,0,51);
        level.setBlockAndUpdate(edge,Blocks.PISTON.defaultBlockState());
        h.assertTrue(GovernorSurvey.check(level,d,site,p,null,null,false)==GovernorSurvey.Result.BLOCKED,
                "lost approved road");
        level.removeBlock(edge,false);
        h.assertTrue(GovernorSurvey.check(level,d,site,p,null,null,false)==GovernorSurvey.Result.CLEAR,
                "clear access");
    }
}
