package net.minecraft.core;

/** Stand-in for RoadReadyCheck only. Never part of a Gradle build. */
public record BlockPos(int x, int y, int z) {
    public BlockPos immutable() {
        return this;
    }
}
