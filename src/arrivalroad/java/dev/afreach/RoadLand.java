package dev.afreach;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.levelgen.Heightmap;

/** The loaded world for RoadShape. It only reads, and it never loads a chunk. */
record RoadLand(ServerLevel level) implements RoadShape.Land {
    /** A room is two free blocks above each other, at most this far below the surface. */
    private static final int DEPTH = 12;

    @Override
    public RoadShape.Column column(int x, int z) {
        var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) return null;
        int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z); // Of a chunk, this is the block itself.
        var pos = new BlockPos.MutableBlockPos(x, top, z);
        var block = chunk.getBlockState(pos);
        boolean land = block.isAir() || !block.getFluidState().isEmpty() || block.is(BlockTags.DIRT) || block.is(BlockTags.SAND)
                || block.is(BlockTags.LEAVES) || block.is(BlockTags.LOGS) || block.is(BlockTags.SNOW) || block.is(BlockTags.ICE);
        boolean hollow = false;
        boolean free = false;
        for (int down = 1; down <= DEPTH && !hollow; down++) {
            boolean air = chunk.getBlockState(pos.setY(top - down)).isAir();
            hollow = air && free;
            free = air;
        }
        return new RoadShape.Column(top + 1, BuiltInRegistries.BLOCK.getKey(block.getBlock()).toString(), land, hollow);
    }
}
