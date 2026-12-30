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
 * Phase 3's half of the diagnosis "which road does a district zombie stand on when it is born". OpenDay belongs to Phase 1.
 *
 * <p>On the server thread, after WATCH and before the first boundary that can admit a birth, exactly once:
 * <pre>
 * if (RoadBirths.ready(level, ownerFeet)) RoadBirths.take(level, ownerFeet).ifPresent(index -> OpenDay.bindEdges(level, index));
 * </pre>
 * ready only asks for chunks and may be repeated. take reads the land around the owner once, in one tick. After that, row reads one row and
 * nothing else. The snapshot is never renewed. An empty answer means "not known", never "not on a road".
 */
public final class RoadBirths implements OpenDay.EdgeIndex {
    private final ServerLevel level;
    private final BlockPos owner;
    private final RoadRows rows;

    private RoadBirths(ServerLevel level, BlockPos owner, RoadRows rows) {
        this.level = level;
        this.owner = owner;
        this.rows = rows;
    }

    /** Whether every chunk that take reads is there. It loads nothing. */
    public static boolean ready(ServerLevel level, BlockPos ownerFeet) {
        int reach = RoadShape.REACH;
        return ChunkPos.rangeClosed(new ChunkPos(ownerFeet.offset(-reach, 0, -reach)), new ChunkPos(ownerFeet.offset(reach, 0, reach)))
                .allMatch(pos -> level.getChunkSource().getChunkNow(pos.x, pos.z) != null);
    }

    /** Empty if land is missing. */
    public static Optional<RoadBirths> take(ServerLevel level, BlockPos ownerFeet) {
        if (!ready(level, ownerFeet)) return Optional.empty();
        var owner = ownerFeet.immutable();
        return RoadRows.read(new RoadLand(level), new Towns(level), owner.getX(), owner.getY(), owner.getZ()).map(rows -> new RoadBirths(level, owner, rows));
    }

    @Override
    public Optional<OpenDay.EdgeRow> row(BlockPos ownerFeet, BlockPos birthFeet) {
        if (!level.getServer().isSameThread() || !owner.equals(ownerFeet)) return Optional.empty();
        return rows.at(birthFeet.getX(), birthFeet.getY(), birthFeet.getZ()).map(row -> new OpenDay.EdgeRow(new BlockPos(row.x(), row.feet(), row.z()),
                across(row.way()), row.cells().stream().map(cell -> new OpenDay.EdgeCell(cell.feet(), cell.block())).toList()));
    }

    private static OpenDay.Across across(int way) {
        return switch (way) {
            case 0 -> OpenDay.Across.X;
            case 1 -> OpenDay.Across.Z;
            case 2 -> OpenDay.Across.XZ;
            case 3 -> OpenDay.Across.X_NEG_Z;
            default -> throw new IllegalArgumentException("way " + way);
        };
    }

    /** Which ZCT structures reach into a chunk that is there. Only the references kept in the chunk, never a structure or its pieces. */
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
            throw new UnsupportedOperationException("RoadBirths does not run the strict search");
        }

        @Override
        public boolean open(int x, int y, int z) {
            throw new UnsupportedOperationException("Admission belongs to Phase 1");
        }
    }
}
