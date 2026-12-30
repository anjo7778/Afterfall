package net.minecraft.server.level;

import net.minecraft.server.MinecraftServer;

/** Stand-in for RoadReadyCheck only. Never part of a Gradle build. */
public final class ServerLevel {
    public final MinecraftServer server = new MinecraftServer();
    public long time;

    public MinecraftServer getServer() {
        return server;
    }

    public long getGameTime() {
        return time;
    }
}
