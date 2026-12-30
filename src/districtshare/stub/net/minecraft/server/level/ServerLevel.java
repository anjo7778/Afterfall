package net.minecraft.server.level;

import java.util.HashMap;
import java.util.Map;
import java.util.stream.LongStream;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;

/** Counts chunk lookups, and how often each chunk is asked for its structures. Stand-in for SharedSnapshotCheck only. */
public final class ServerLevel {
    public final MinecraftServer server = new MinecraftServer();
    public final Map<Long, Integer> references = new HashMap<>();
    public boolean resident = true;
    public long time;
    public int lookups;

    public MinecraftServer getServer() {
        return server;
    }

    public long getGameTime() {
        return time;
    }

    public ServerLevel getChunkSource() {
        return this;
    }

    public Chunk getChunkNow(int x, int z) {
        lookups++;
        return resident ? new Chunk(ChunkPos.asLong(x, z)) : null;
    }

    public ServerLevel registryAccess() {
        return this;
    }

    public Names registryOrThrow(Object registry) {
        return new Names();
    }

    public final class Chunk {
        private final long pos;

        Chunk(long pos) {
            this.pos = pos;
        }

        public Map<String, Starts> getAllReferences() {
            references.merge(pos, 1, Integer::sum);
            return Map.of("zct_cities:town", new Starts());
        }
    }

    public static final class Starts {
        public LongStream longStream() {
            return LongStream.of(1);
        }
    }

    public static final class Names {
        public String getKey(String structure) {
            return structure;
        }
    }
}
