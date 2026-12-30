package net.minecraft.core;

/** Stand-in for SharedSnapshotCheck only. Never part of a Gradle build. */
public record BlockPos(int x, int y, int z) {
    public int getX() {
        return x;
    }

    public int getY() {
        return y;
    }

    public int getZ() {
        return z;
    }

    public BlockPos offset(int dx, int dy, int dz) {
        return new BlockPos(x + dx, y + dy, z + dz);
    }

    public BlockPos immutable() {
        return this;
    }
}
