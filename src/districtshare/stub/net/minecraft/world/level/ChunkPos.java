package net.minecraft.world.level;

import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;

/** Stand-in for SharedSnapshotCheck only. Never part of a Gradle build. */
public final class ChunkPos {
    public final int x;
    public final int z;

    public ChunkPos(int x, int z) {
        this.x = x;
        this.z = z;
    }

    public ChunkPos(BlockPos pos) {
        this(pos.getX() >> 4, pos.getZ() >> 4);
    }

    public static long asLong(int x, int z) {
        return x & 0xffffffffL | (z & 0xffffffffL) << 32;
    }

    public static Stream<ChunkPos> rangeClosed(ChunkPos start, ChunkPos end) {
        return IntStream.rangeClosed(start.x, end.x).boxed().flatMap(x -> IntStream.rangeClosed(start.z, end.z).mapToObj(z -> new ChunkPos(x, z)));
    }
}
