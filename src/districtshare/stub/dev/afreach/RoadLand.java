package dev.afreach;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;

/** Painted land that counts every column read. Stand-in for SharedSnapshotCheck only. Never part of a Gradle build. */
record RoadLand(ServerLevel level) implements RoadShape.Land {
    static final Map<String, RoadShape.Column> COLUMNS = new HashMap<>();
    static int reads;

    @Override
    public RoadShape.Column column(int x, int z) {
        reads++;
        return COLUMNS.getOrDefault(x + "," + z, new RoadShape.Column(70, "grass", true, false));
    }
}
