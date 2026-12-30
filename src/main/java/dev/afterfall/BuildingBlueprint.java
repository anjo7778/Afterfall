package dev.afterfall;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.registries.DataPackRegistryEvent;

/**
 * Metadata of a building that players may place later. It places nothing and does not touch ZCT's buildings.
 * Data packs add buildings under data/NAMESPACE/afterfall/building. A save must store only the id and the revision:
 * new buildings then need no migration, and an id never changes its meaning.
 */
record BuildingBlueprint(int revision, String category, Vec3i size, int foundation, Clearance clearance, List<Door> doors,
        List<Stage> stages, List<String> optionalStages, List<Marker> markers, String usableAfter, Optional<Room> room) {
    static final ResourceKey<Registry<BuildingBlueprint>> REGISTRY =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, "building"));

    record Clearance(int north, int east, int south, int west, int above) {
        static final Codec<Clearance> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.intRange(0, 64).fieldOf("north").forGetter(Clearance::north),
                Codec.intRange(0, 64).fieldOf("east").forGetter(Clearance::east),
                Codec.intRange(0, 64).fieldOf("south").forGetter(Clearance::south),
                Codec.intRange(0, 64).fieldOf("west").forGetter(Clearance::west),
                Codec.intRange(0, 64).fieldOf("above").forGetter(Clearance::above)).apply(i, Clearance::new));
    }

    record Door(String id, Vec3i at, int width, int height, Direction facing, int approach, boolean needsPath) {
        static final Codec<Door> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("id").forGetter(Door::id),
                Vec3i.CODEC.fieldOf("at").forGetter(Door::at),
                Codec.intRange(1, 64).fieldOf("width").forGetter(Door::width),
                Codec.intRange(1, 64).fieldOf("height").forGetter(Door::height),
                Direction.CODEC.fieldOf("facing").forGetter(Door::facing),
                Codec.intRange(0, 64).fieldOf("approach").forGetter(Door::approach),
                Codec.BOOL.fieldOf("needs_path").forGetter(Door::needsPath)).apply(i, Door::new));
    }

    /** The lowest and the highest corner, both included. */
    record Box(Vec3i from, Vec3i to) {
        static final Codec<Box> CODEC = Codec.INT.listOf(6, 6).comapFlatMap(n ->
                n.get(0) <= n.get(3) && n.get(1) <= n.get(4) && n.get(2) <= n.get(5)
                        ? DataResult.success(new Box(new Vec3i(n.get(0), n.get(1), n.get(2)), new Vec3i(n.get(3), n.get(4), n.get(5))))
                        : DataResult.error(() -> "Box corners are out of order: " + n),
                b -> List.of(b.from.getX(), b.from.getY(), b.from.getZ(), b.to.getX(), b.to.getY(), b.to.getZ()));
    }

    record Stage(String id, List<String> requires, Box box, List<String> doors) {
        static final Codec<Stage> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("id").forGetter(Stage::id),
                Codec.STRING.listOf().fieldOf("requires").forGetter(Stage::requires),
                Box.CODEC.fieldOf("box").forGetter(Stage::box),
                Codec.STRING.listOf().fieldOf("doors").forGetter(Stage::doors)).apply(i, Stage::new));
    }

    record Marker(String id, String kind, Box box) {
        static final Codec<Marker> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("id").forGetter(Marker::id),
                Codec.STRING.fieldOf("kind").forGetter(Marker::kind),
                Box.CODEC.fieldOf("box").forGetter(Marker::box)).apply(i, Marker::new));
    }

    /** Present only for rooms, which need a parent building. */
    record Room(String where, List<ResourceLocation> hosts, List<String> equipment) {
        static final Codec<Room> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.STRING.fieldOf("where").forGetter(Room::where),
                ResourceLocation.CODEC.listOf().fieldOf("hosts").forGetter(Room::hosts),
                Codec.STRING.listOf().fieldOf("equipment").forGetter(Room::equipment)).apply(i, Room::new));
    }

    static final Codec<BuildingBlueprint> CODEC = RecordCodecBuilder.<BuildingBlueprint>create(i -> i.group(
            Codec.intRange(1, Integer.MAX_VALUE).fieldOf("revision").forGetter(BuildingBlueprint::revision),
            Codec.STRING.fieldOf("category").forGetter(BuildingBlueprint::category),
            Vec3i.CODEC.fieldOf("size").forGetter(BuildingBlueprint::size),
            Codec.intRange(0, 64).fieldOf("foundation").forGetter(BuildingBlueprint::foundation),
            Clearance.CODEC.fieldOf("clearance").forGetter(BuildingBlueprint::clearance),
            Door.CODEC.listOf().fieldOf("doors").forGetter(BuildingBlueprint::doors),
            Stage.CODEC.listOf(1, 64).fieldOf("stages").forGetter(BuildingBlueprint::stages),
            Codec.STRING.listOf().optionalFieldOf("optional_stages", List.of()).forGetter(BuildingBlueprint::optionalStages),
            Marker.CODEC.listOf().optionalFieldOf("markers", List.of()).forGetter(BuildingBlueprint::markers),
            Codec.STRING.fieldOf("usable_after").forGetter(BuildingBlueprint::usableAfter),
            Room.CODEC.optionalFieldOf("room").forGetter(BuildingBlueprint::room)).apply(i, BuildingBlueprint::new)).validate(BuildingBlueprint::check);

    static void register(DataPackRegistryEvent.NewRegistry event) {
        event.dataPackRegistry(REGISTRY, CODEC);
    }

    private static DataResult<BuildingBlueprint> check(BuildingBlueprint b) {
        if (b.size.getX() < 1 || b.size.getY() < 1 || b.size.getZ() < 1) return DataResult.error(() -> "Empty size " + b.size);
        var doors = new HashSet<String>();
        for (var door : b.doors) {
            boolean alongX = door.facing.getAxis() == Direction.Axis.Z;
            var last = door.at.offset(alongX ? door.width - 1 : 0, door.height - 1, alongX ? 0 : door.width - 1);
            if (door.facing.getAxis() == Direction.Axis.Y || !doors.add(door.id) || !b.holds(door.at) || !b.holds(last)) {
                return DataResult.error(() -> "Repeated or misplaced door " + door.id);
            }
        }
        var stages = new HashSet<String>();
        var finished = new HashSet<String>();
        for (var stage : b.stages) {
            if (!stages.containsAll(stage.requires) || !stages.add(stage.id)) return DataResult.error(() -> "Wrong stage order at " + stage.id);
            if (!b.holds(stage.box.from) || !b.holds(stage.box.to)) return DataResult.error(() -> "Stage out of bounds " + stage.id);
            if (!doors.containsAll(stage.doors) || stage.doors.stream().anyMatch(id -> !finished.add(id))) {
                return DataResult.error(() -> "Unknown or repeated door in stage " + stage.id);
            }
        }
        if (!finished.equals(doors)) return DataResult.error(() -> "A door has no stage");
        if (!stages.contains(b.usableAfter) || !stages.containsAll(b.optionalStages)) return DataResult.error(() -> "Unknown stage name");
        return DataResult.success(b);
    }

    private boolean holds(Vec3i at) {
        return at.getX() >= 0 && at.getX() < size.getX() && at.getZ() >= 0 && at.getZ() < size.getZ()
                && at.getY() >= -foundation && at.getY() < size.getY();
    }
}
