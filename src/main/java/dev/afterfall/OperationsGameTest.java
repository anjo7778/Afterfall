package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.*;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ObserverBlock;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class OperationsGameTest {
    @GameTest(template="dispatch")
    @PrefixGameTestTemplate(false)
    public static void opticsAndSupplies(GameTestHelper h) {
        var level=h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer,"isolated world");
        var flag=AfterfallConfig.ALPHA1_OUTBREAK;
        boolean old=flag.get();
        var guard=h.spawnWithNoFreeWill(Population.HUMAN.get(),2,1,4);
        var infected=h.spawnWithNoFreeWill(Population.ZOMBIE.get(),6,1,4);
        try {
            flag.set(true);
            h.assertTrue(TrailLoad.penalty(false,Fatigue.RESTED,0)==0 && TrailLoad.penalty(true,Fatigue.EXHAUSTED,30)==-.18,"trail load");
            var p=h.makeMockPlayer(GameType.SURVIVAL);
            p.moveTo(guard.position());
            guard.setRole(Survivor.GUARD);
            guard.squad.command(p,false,null);
            var hand=InteractionHand.MAIN_HAND;
            p.setItemInHand(hand,new ItemStack(Items.BOW));
            guard.tactics.supply(p,hand);
            p.setItemInHand(hand,new ItemStack(Items.ARROW,3));
            guard.tactics.supply(p,hand);
            h.assertTrue(guard.tactics.stock()==3 && guard.getMainHandItem().is(Items.BOW)
                    && p.getMainHandItem().isEmpty(),"loadout transfer");
            var saved=new CompoundTag();
            guard.addAdditionalSaveData(saved);
            var copy=Population.HUMAN.get().create(level);
            copy.readAdditionalSaveData(saved);
            h.assertTrue(copy.tactics.stock()==3,"ammunition lost on load");
            p.setYRot(-90);
            p.setYHeadRot(-90);
            p.setXRot(0);
            p.setOldPosAndRot();
            var tag=new CompoundTag();
            FieldOps.survey(level,p,tag);
            h.assertTrue(tag.getInt("AFResearch")!=0 && FieldTerminal.marker(tag,level)!=null,"no recon record");
            h.assertTrue(guard.squad.sweep.begin(guard,infected.blockPosition()),"guard sweep blocked");
            h.assertTrue(!guard.squad.sweep.begin(guard,infected.blockPosition().east(80)),"remote sweep allowed");
            var pos=new BlockPos(3,1,2);
            h.setBlock(pos,Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING,Direction.EAST));
            tag.putLong("AFWatch",h.absolutePos(pos).asLong());
            tag.putString("AFWatchDim",FieldOps.dim(level));
            tag.putInt("AFMode",FieldOps.WATCH);
            h.assertTrue(FieldOps.use(level,p,tag) && FieldOps.active(tag,level),"feed did not start");
            tag.putInt("AFWear",3);
            h.assertTrue(FieldOps.camera(level,p,tag)==null,"broken link worked");
            tag.putInt("AFWear",0);
            h.setBlock(pos,Blocks.AIR);
            h.assertTrue(FieldOps.camera(level,p,tag)==null,"removed camera still connected");
            var at=h.absolutePos(pos);
            level.setBlock(at,Afterfall.BEAM.get().defaultBlockState(),2);
            Afterfall.BEAM.get().tick(Afterfall.BEAM.get().defaultBlockState(),level,at,level.random);
            h.assertTrue(level.getBlockState(at).isAir(),"light stayed after expiry");
            level.setBlock(at,Blocks.STONE.defaultBlockState(),2);
            Afterfall.BEAM.get().tick(Afterfall.BEAM.get().defaultBlockState(),level,at,level.random);
            h.assertTrue(level.getBlockState(at).is(Blocks.STONE),"beam removed replacement");
        } finally {
            flag.set(old);
            guard.discard();
            infected.discard();
        }
        h.succeed();
    }
}
