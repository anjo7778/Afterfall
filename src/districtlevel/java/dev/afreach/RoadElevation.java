package dev.afreach;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

/**
 * One line of text about the road under a birth, at any height. It is on purpose no OpenDay.EdgeIndex, so it cannot be bound as the strict
 * index, and no result of a gate may depend on it.
 *
 * <p>Phase 1 takes it once, in the call in which RoadReady gives its index, and asks at the moment of each birth:
 * <pre>
 * elevation = RoadElevation.take(level, ownerFeet);
 * elevation.ifPresent(roads -> log(roads.describe(ownerFeet, birthFeet)));
 * </pre>
 * It loads nothing. The text holds no position.
 */
public final class RoadElevation {
    private final ServerLevel level;
    private final BlockPos owner;
    private final RoadLevels levels;

    private RoadElevation(ServerLevel level, BlockPos owner, RoadLevels levels) {
        this.level = level;
        this.owner = owner;
        this.levels = levels;
    }

    /** Empty if land is missing. */
    public static Optional<RoadElevation> take(ServerLevel level, BlockPos ownerFeet) {
        var owner = ownerFeet.immutable();
        return RoadLevels.read(new RoadLand(level), new Towns(level), owner.getX(), owner.getY(), owner.getZ()).map(levels -> new RoadElevation(level, owner, levels));
    }

    /** why, rise, gap and block as in RoadLevels. For a road also its way across, its width, and what lies just outside of both sides. */
    public String describe(BlockPos ownerFeet, BlockPos birthFeet) {
        if (!level.getServer().isSameThread() || !owner.equals(ownerFeet)) return "why=NOT_ASKED";
        var answer = levels.at(birthFeet.getX(), birthFeet.getY(), birthFeet.getZ());
        String text = "why=" + answer.why() + " rise=" + answer.rise() + " gap=" + answer.gap() + " block=" + answer.block();
        return answer.row().map(row -> text + " way=" + row.way() + " width=" + (row.cells().size() - 2) + " sides=" + side(row.cells().getFirst(), row.feet())
                + "," + side(row.cells().getLast(), row.feet())).orElse(text);
    }

    private static String side(RoadShape.Column cell, int feet) {
        return cell.block() + "@" + (cell.feet() - feet);
    }

    /** As in RoadBirths, whose class is private. Only the references kept in chunks that are there. */
    private static final class Towns implements ResidentStreet.Land {
        private final ServerLevel level;
        private final Map<Long, Set<String>> known = new HashMap<>();

        Towns(ServerLevel level) {
            this.level = level;
        }

        @Override
        public Set<String> city(int chunkX, int chunkZ) {
            return known.computeIfAbsent(ChunkPos.asLong(chunkX, chunkZ), key -> {
                var chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
                if (chunk == null) return Set.of(); // Shares nothing, so no road is kept there.
                var structures = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
                return chunk.getAllReferences().entrySet().stream()
                        .filter(row -> String.valueOf(structures.getKey(row.getKey())).startsWith("zct_cities:"))
                        .flatMap(row -> row.getValue().longStream().mapToObj(start -> structures.getKey(row.getKey()) + "@" + start))
                        .collect(Collectors.toSet());
            });
        }

        @Override
        public ResidentStreet.Surface surface(int x, int z) {
            throw new UnsupportedOperationException("RoadElevation does not run the strict search");
        }

        @Override
        public boolean open(int x, int y, int z) {
            throw new UnsupportedOperationException("Admission belongs to Phase 1");
        }
    }
}
