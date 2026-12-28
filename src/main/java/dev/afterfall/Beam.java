package dev.afterfall;

import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Short lived light samples. Never overwrite a placed block or clear a replacement. */
final class Beam extends AirBlock {
    Beam() {
        super(Properties.of().noCollission().noOcclusion().replaceable().noLootTable()
                .pushReaction(PushReaction.DESTROY).lightLevel(s -> 12));
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (level.getBlockState(pos).is(this)) level.setBlock(pos,Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS);
    }

    static void cast(ServerLevel level, Player p, int power) {
        if (power<=3 && p.tickCount%25==0) return;
        Vec3 eye=p.getEyePosition(), look=p.getLookAngle();
        Vec3 end=p.pick(15,1,false).getLocation();
        double range=eye.distanceTo(end);
        for (double d=Math.max(0,range-.55);d>0;d-=5) {
            var pos=BlockPos.containing(eye.add(look.scale(d)));
            if (!level.hasChunkAt(pos) || !level.getBlockState(pos).is(Blocks.AIR)) continue;
            Block light=Afterfall.BEAM.get();
            if (level.setBlock(pos,light.defaultBlockState(),Block.UPDATE_CLIENTS)) level.scheduleTick(pos,light,5);
        }
        if (p.tickCount%20!=0 || p.isCreative()) return;
        var seen=new ArrayList<Infected>();
        level.getEntities(Population.ZOMBIE.get(),new AABB(eye,end).inflate(3),
                z -> z.strain()!=Strain.LISTENER && z.isAlive() && !z.isNoAi() && z.getTarget()==null
                && z.getEyePosition().subtract(eye).normalize().dot(look)>.96 && z.hasLineOfSight(p)
                && z.canAttack(p),seen,6);
        for (var z:seen) z.setTarget(p);
    }
}
