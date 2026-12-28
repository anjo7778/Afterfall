package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.neoforged.neoforge.event.level.ChunkEvent;

/** Query the loaded chunk containing one known city landmark and its direct structure references. */
final class PlacementCheck {
    private enum Phase { FIRST, LEAVE, CLOSED, REOPEN, FINISH, STOP }
    private static volatile Phase phase = Phase.FIRST;
    private static volatile boolean fromDisk;
    private static MinecraftServer first;
    private static UUID owner;
    private static long seed;
    private static long time;
    private static Evidence before;

    private record Origin(Structure kind, long chunk) {}
    private record Evidence(Set<String> origins, Set<String> covering, int unresolved) {}

    static boolean returning() {
        return phase == Phase.REOPEN;
    }

    static void loaded(ChunkEvent.Load event, BlockPos site) {
        // No level interaction here. The chunk can still be waiting for FULL.
        if (returning() && event.getLevel() instanceof ServerLevel level && level.dimension() == ServerLevel.OVERWORLD
                && event.getChunk().getPos().equals(new ChunkPos(site))) {
            require(!event.isNewChunk(), "landmark regenerated");
            fromDisk = true;
        }
    }

    static void client(Minecraft client, BlockPos site) {
        if (phase == Phase.LEAVE || phase == Phase.FINISH) {
            if (client.level == null || client.getOverlay() != null) return;
            boolean last = phase == Phase.FINISH;
            phase = last ? Phase.STOP : Phase.CLOSED;
            client.level.disconnect();
            client.disconnect(new TitleScreen());
            if (last) {
                LogUtils.getLogger().info("AF_CITY DONE");
                client.stop();
            } else {
                client.setScreen(new TitleScreen());
            }
        } else if (phase == Phase.CLOSED && client.screen instanceof TitleScreen
                && client.getOverlay() == null && client.getSingleplayerServer() == null) {
            var dir = client.gameDirectory.toPath().resolve("saves/City");
            var chunk = new ChunkPos(site);
            require(Files.isRegularFile(dir.resolve("level.dat"))
                    && Files.isRegularFile(dir.resolve("playerdata/" + owner + ".dat"))
                    && Files.isRegularFile(dir.resolve("region/r." + (chunk.x >> 5) + "." + (chunk.z >> 5) + ".mca")),
                    "missing original files");
            phase = Phase.REOPEN;
            client.createWorldOpenFlows().openWorld("City", () -> require(false, "reopen cancelled"));
        }
    }

    static void observe(MinecraftServer server, BlockPos site) {
        if (phase != Phase.FIRST && !returning()) return;
        var level = server.overworld();
        if (level.players().isEmpty()) return;
        var player = level.players().getFirst();
        if (player.tickCount < 60) return;
        require(!server.isDedicatedServer() && !server.isPublished() && level.players().size() == 1
                && level.getSeed() == 3770L && player.isAlive() && site.closerToCenterThan(player.position(), 24)
                && !AfterfallConfig.ALPHA1_OUTBREAK.get() && !AfterfallConfig.PERSONNEL.get(), "unexpected session");
        var center = new ChunkPos(site);
        var chunk = level.getChunkSource().getChunkNow(center.x, center.z);
        require(chunk != null, "landmark unloaded");
        var box = (RandomizableContainerBlockEntity) chunk.getBlockEntity(site);
        require(box != null && box.getLootTable() != null
                && box.getLootTable().location().toString().equals("zct:tier/common/shop"), "wrong landmark");
        var structures = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        var keys = structures.keySet().stream().filter(id -> id.getNamespace().startsWith("zct")).sorted().toList();
        var origins = new HashSet<Origin>();
        for (var entry : chunk.getAllStarts().entrySet()) {
            if (entry.getValue().isValid()) origins.add(new Origin(entry.getKey(), center.toLong()));
        }
        int refs = 0;
        for (var entry : chunk.getAllReferences().entrySet()) {
            for (long key : entry.getValue()) {
                require(++refs <= 64, "reference limit");
                origins.add(new Origin(entry.getKey(), key));
            }
        }
        var names = new TreeSet<String>();
        var pieces = new TreeSet<String>();
        int unknown = 0;
        for (var origin : origins) {
            var pos = new ChunkPos(origin.chunk());
            var source = level.getChunkSource().getChunkNow(pos.x, pos.z);
            var start = source == null ? null : source.getStartForStructure(origin.kind());
            String id = structures.getKey(origin.kind()) + "@" + pos;
            names.add(id);
            if (start == null || !start.isValid() || !start.getChunkPos().equals(pos)) {
                unknown++;
                continue;
            }
            for (var piece : start.getPieces()) {
                if (piece.getBoundingBox().isInside(site)) {
                    pieces.add(id + "/" + BuiltInRegistries.STRUCTURE_PIECE.getKey(piece.getType())
                            + "/" + piece.getBoundingBox() + "/" + piece.getRotation() + "/" + piece.getMirror());
                }
            }
        }
        var evidence = new Evidence(names, pieces, unknown);
        LogUtils.getLogger().info("AF_CITY PLACEMENT phase={} keys={} origins={} references={} unresolved={} "
                        + "covering={} landmark=zct:tier/common/shop", phase, keys, names, refs, unknown, pieces);
        if (!returning()) {
            first = server;
            owner = player.getUUID();
            time = level.getGameTime();
            seed = box.getLootTableSeed();
            before = evidence;
            phase = Phase.LEAVE;
        } else {
            require(first != server && fromDisk && owner.equals(player.getUUID()) && level.getGameTime() > time
                    && seed == box.getLootTableSeed(), "not the original saved landmark");
            LogUtils.getLogger().info("AF_CITY REOPEN disk=true stable={} unresolved={} covering={}",
                    before.equals(evidence), unknown, pieces.size());
            phase = Phase.FINISH;
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("AF_CITY placement " + message);
    }
}
