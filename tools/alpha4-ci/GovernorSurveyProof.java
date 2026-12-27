package dev.afterfall;

import static dev.afterfall.GovernorSurvey.Result.*;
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
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class GovernorSurveyProof {
    private static final BlockPos BASE = new BlockPos(-63996,190,-63992);
    private static final ChunkPos REGION = new ChunkPos(BASE);
    private static final UUID HOME = new UUID(820,1), OWNER = new UUID(820,2), WORKER = new UUID(820,3);
    private static final BlockPos EDGE = BASE.offset(2,0,1);
    private static final BlockPos LOT = BASE.east(6);

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 500)
    public static void governorAccess(GameTestHelper h) {
        var level=h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer && !level.hasChunkAt(BASE), "fresh hosted world");
        h.runAfterDelay(60, () -> {
            h.assertTrue(level.setChunkForced(REGION.x,REGION.z,true), "ticket");
            waitForRegion(h,0);
        });
    }

    private static void waitForRegion(GameTestHelper h, int tries) {
        var level=h.getLevel();
        if (!level.areEntitiesLoaded(REGION.toLong()) || !level.isPositionEntityTicking(BASE)) {
            h.assertTrue(tries < 150,"region timeout");
            h.runAfterDelay(2, () -> waitForRegion(h,tries+1));
            return;
        }
        try {
            var root=Path.of(System.getenv("A4_SURVEY_DIR"));
            trial(h,level,root);
            Files.createFile(root.resolve("verified"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } finally {
            level.setChunkForced(REGION.x,REGION.z,false);
        }
        h.succeed();
    }

    private static Construction.Order order(int id, BlockPos pos) {
        return new Construction.Order(new UUID(820,id),Construction.Plan.BARRICADE_V1,
                pos.getX(),pos.getY(),pos.getZ());
    }

    private static void trial(GameTestHelper h,ServerLevel level,Path root) {
        var p=new Player(level,BASE,0,new GameProfile(OWNER,"SurveyFounder")) {
            public boolean isCreative() { return false; }
            public boolean isSpectator() { return false; }
        };
        p.getAbilities().mayBuild=true;
        var d=new SettlementData();
        d.openReceipts(root.resolve("receipts"));
        h.assertTrue(d.found(HOME,SettlementRoster.Owner.PLAYER,OWNER,BASE.getX(),BASE.getZ(),Optional.empty()),"home");
        var home=d.settlement(HOME);
        h.assertTrue(d.register(WORKER,SettlementRoster.Role.CIVILIAN,new SettlementRoster.Skills(4,1,1),
                new SettlementRoster.Needs(0,0,0),SettlementRoster.Personality.BOLD)
                && d.recruit(WORKER,HOME) && d.governors.appoint(home,OWNER,WORKER,0),"office");
        for (var pos : BlockPos.betweenClosed(BASE.offset(-1,-1,-1),BASE.offset(8,-1,1)))
            level.setBlockAndUpdate(pos,Blocks.DIRT.defaultBlockState());
        var wall=order(4,LOT);
        var empty=d.save(new CompoundTag(),null);
        h.assertTrue(GovernorSurvey.check(level,d,home,p,wall,null,false)==CLEAR,"initial report");
        // A road edge becomes unsafe between the preview and founder approval.
        level.setBlockAndUpdate(EDGE,Blocks.MAGMA_BLOCK.defaultBlockState());
        h.assertTrue(GovernorSurvey.approve(level,d,home,p,wall)==BLOCKED,"road edge");
        var far=BASE.east(32);
        boolean loaded=level.hasChunkAt(far);
        for (int i=0;i<2;i++)
            h.assertTrue(GovernorSurvey.approve(level,d,home,p,order(5,far))==WAIT,"incomplete coverage");
        h.assertTrue(loaded==level.hasChunkAt(far) && empty.equals(d.save(new CompoundTag(),null)),"wait mutated state");
        level.removeBlock(EDGE,false);
        level.setBlockAndUpdate(LOT.below(),Blocks.DIRT_PATH.defaultBlockState());
        h.assertTrue(GovernorSurvey.approve(level,d,home,p,wall)==BLOCKED,"covered a road");
        level.setBlockAndUpdate(LOT.below(),Blocks.DIRT.defaultBlockState());
        h.assertTrue(d.governors.setMode(home,OWNER,Governor.Mode.PAUSED)
                && GovernorSurvey.approve(level,d,home,p,wall)==BLOCKED,"founder pause");
        h.assertTrue(d.governors.setMode(home,OWNER,Governor.Mode.AUTO)
                && GovernorSurvey.approve(level,d,home,p,wall)==CLEAR,"approval");
        var site=d.settlement(HOME);
        h.assertTrue(GovernorSurvey.approve(level,d,home,p,wall)==BLOCKED
                && GovernorSurvey.approve(level,d,site,p,order(6,LOT))==BLOCKED
                && GovernorSurvey.approve(level,d,site,p,order(7,BASE.east(3)))==BLOCKED
                && site.queue().size()==1,"stale, duplicate or obstructing order");
        var stock=new Depot(BASE.getX(),BASE.getY(),BASE.getZ(),3,0,0,Optional.empty(),false);
        h.assertTrue(d.update(site,null,stock) && d.governors.dispatch(site,id->true),"dispatch");
        var assigned=d.depot(site);
        h.assertTrue(d.update(site,assigned,assigned.pickup(Construction.Material.COBBLESTONE)),"pickup");
        var before=d.save(new CompoundTag(),null);
        for (var block : new net.minecraft.world.level.block.Block[]{Blocks.BARREL,Blocks.REDSTONE_WIRE,
                Blocks.GLASS,Blocks.CAMPFIRE,Blocks.PISTON}) {
            level.setBlockAndUpdate(EDGE,block.defaultBlockState());
            h.assertTrue(GovernorSurvey.check(level,d,site,p,null,null,false)==BLOCKED
                    && level.getBlockState(EDGE).is(block),"obstruction removed or ignored");
            level.removeBlock(EDGE,false);
        }
        h.assertTrue(before.equals(d.save(new CompoundTag(),null)),"stock or queue changed");
        h.assertTrue(GovernorSurvey.check(level,d,site,p,null,null,false)==CLEAR,"recheck");
        var cell=ConstructionCommands.position(wall,wall.plan().cells.getFirst());
        h.assertTrue(d.deliver(site,d.depot(site),()->level.setBlockAndUpdate(cell,Blocks.COBBLESTONE.defaultBlockState())
                && GovernorSurvey.check(level,d,site,p,null,null,true)==CLEAR),"first cell");
        var next=d.settlement(HOME);
        level.removeBlock(cell,false);
        h.assertTrue(GovernorSurvey.check(level,d,next,p,null,null,false)==BLOCKED
                && level.isEmptyBlock(cell) && d.depot(next).stone()==2,"player removal");
        level.setBlockAndUpdate(cell,Blocks.COBBLESTONE.defaultBlockState());
        var remaining=d.depot(next);
        h.assertTrue(d.update(next,remaining,remaining.pickup(Construction.Material.COBBLESTONE)),"second pickup");
        var trip=d.depot(next);
        h.assertTrue(!d.deliver(next,trip,()->{
            level.setBlockAndUpdate(LOT,Blocks.COBBLESTONE.defaultBlockState());
            level.setBlockAndUpdate(EDGE,Blocks.BARREL.defaultBlockState());
            if (GovernorSurvey.check(level,d,next,p,null,null,true)!=CLEAR)
                throw new DeliveryReceipts.UncertainPlacement();
            return true;
        }),"unsafe callback committed");
        var copy=SettlementData.load(d.save(new CompoundTag(),null),null);
        copy.openReceipts(root.resolve("receipts"));
        var saved=copy.settlement(HOME);
        h.assertTrue(copy.disputed(saved) && Construction.completed(saved)==1 && copy.depot(saved).stone()==2
                && !copy.deliver(saved,copy.depot(saved),()->{throw new AssertionError("duplicate");})
                && level.getBlockState(EDGE).is(Blocks.BARREL),"unsafe restart retry");
    }
}
