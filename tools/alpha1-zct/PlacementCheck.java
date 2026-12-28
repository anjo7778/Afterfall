package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.levelgen.structure.TemplateStructurePiece;
import net.neoforged.neoforge.event.level.ChunkEvent;

/** Query the loaded chunk containing one known city landmark and its direct structure references. */
final class PlacementCheck {
    private enum Phase { FIRST, LEAVE, CLOSED, REOPEN, FINISH, STOP }
    private static volatile Phase phase = Phase.FIRST;
    // The landmark referenced this start in both sessions of the first observation.
    private static final ChunkPos ORIGIN = new ChunkPos(192, -128);
    private static final ResourceLocation TILE = ResourceLocation.fromNamespaceAndPath("zct_cities", "city_tile");
    static final BlockPos VIEW = new BlockPos(3128, 67, -1992);
    private static volatile boolean fromDisk;
    private static volatile boolean originFromDisk;
    private static MinecraftServer first;
    private static UUID owner;
    private static long seed;
    private static long time;
    private static Evidence before;

    private record Evidence(String bounds, int count, int templates, int hits, Set<String> covering) {}

    static boolean returning() {
        return phase == Phase.REOPEN;
    }

    static void loaded(ChunkEvent.Load event, BlockPos site) {
        // No level interaction here. The chunk can still be waiting for FULL.
        if (returning() && event.getLevel() instanceof ServerLevel level && level.dimension() == ServerLevel.OVERWORLD) {
            var pos = event.getChunk().getPos();
            if (pos.equals(ORIGIN) || pos.equals(new ChunkPos(site))) {
                require(!event.isNewChunk(), "observed chunk regenerated");
                if (pos.equals(ORIGIN)) originFromDisk = true;
                else fromDisk = true;
            }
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
                && level.getSeed() == 3770L && player.isAlive() && VIEW.closerToCenterThan(player.position(), 60)
                && !AfterfallConfig.ALPHA1_OUTBREAK.get() && !AfterfallConfig.PERSONNEL.get(), "unexpected session");
        var center = new ChunkPos(site);
        var chunk = level.getChunkSource().getChunkNow(center.x, center.z);
        var origin = level.getChunkSource().getChunkNow(ORIGIN.x, ORIGIN.z);
        if (chunk == null || origin == null) {
            require(player.tickCount < 600, "landmark or tile origin unavailable");
            return;
        }
        var box = (RandomizableContainerBlockEntity) chunk.getBlockEntity(site);
        require(box != null && box.getLootTable() != null
                && box.getLootTable().location().toString().equals("zct:tier/common/shop"), "wrong landmark");
        var structures = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        var tile = structures.get(TILE);
        require(tile != null && chunk.getReferencesForStructure(tile).contains(ORIGIN.toLong()),
                "prior link to city_tile absent");
        var start = origin.getStartForStructure(tile);
        require(start != null && start.isValid() && start.getChunkPos().equals(ORIGIN)
                && start.getStructure() == tile, "no valid city_tile start");
        var covering = new TreeSet<String>();
        var parts = start.getPieces();
        require(parts.size() <= 4096, "too many pieces for bounded observation");
        int templated = 0;
        int hits = 0;
        for (var piece : parts) {
            if (piece instanceof TemplateStructurePiece) templated++;
            if (!piece.getBoundingBox().isInside(site)) continue;
            require(++hits <= 16, "too many intersecting pieces");
            String position = piece instanceof TemplateStructurePiece placed ? placed.templatePosition().toString() : "-";
            covering.add(BuiltInRegistries.STRUCTURE_PIECE.getKey(piece.getType())
                    + "/" + piece.getBoundingBox() + "/" + piece.getRotation() + "/" + piece.getMirror() + "/" + position);
        }
        var evidence = new Evidence(start.getBoundingBox().toString(), parts.size(), templated, hits, covering);
        LogUtils.getLogger().info("AF_CITY PLACEMENT phase={} key={} origin={} bounds={} pieces={} "
                        + "templatePieces={} hits={} covering={} landmark=zct:tier/common/shop",
                phase, TILE, ORIGIN, evidence.bounds(), parts.size(), templated, hits, covering);
        if (!returning()) {
            first = server;
            owner = player.getUUID();
            time = level.getGameTime();
            seed = box.getLootTableSeed();
            before = evidence;
            phase = Phase.LEAVE;
        } else {
            require(first != server && fromDisk && originFromDisk && owner.equals(player.getUUID()) && level.getGameTime() > time
                    && seed == box.getLootTableSeed(), "not the original saved landmark");
            LogUtils.getLogger().info("AF_CITY REOPEN disk=true originDisk=true stable={} covering={}",
                    before.equals(evidence), covering.size());
            phase = Phase.FINISH;
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("AF_CITY placement " + message);
    }
}
