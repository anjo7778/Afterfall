package net.minecraft.server;

/** Stand-in for SharedSnapshotCheck only. Never part of a Gradle build. */
public final class MinecraftServer {
    public boolean sameThread = true;

    public boolean isSameThread() {
        return sameThread;
    }
}
