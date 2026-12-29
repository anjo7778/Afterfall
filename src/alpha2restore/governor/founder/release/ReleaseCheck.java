package dev.afterfall;

import static dev.afterfall.GovernorSupply.Status.*;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.common.IOUtilities;

/** Connected founder in the isolated client. No recovery actions in the observer. */
final class ReleaseCheck {
    private static final String MARK = "afterfall:governor_inlet_link";
    private static final Path LEDGER = Path.of("saves/inlet-restart/data/afterfall_governor_inlets.dat");
    private static final Path BASE = Path.of("original-ledger.dat");

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_FOUNDER_FAIL " + reason);
    }

    private static LevelChunk loaded(ServerLevel level, BlockPos pos) {
        var key = new ChunkPos(pos);
        var chunk = level.getChunkSource().getChunkNow(key.x, key.z);
        require(chunk != null && level.isPositionEntityTicking(pos)
                && !level.getForcedChunks().contains(key.toLong()), "not-loaded");
        return chunk;
    }

    private static void access(ServerPlayer player, BlockPos pos) {
        var level = player.serverLevel();
        require(level.getWorldBorder().isWithinBounds(pos) && player.canInteractWithBlock(pos, 0)
                && level.mayInteract(player, pos) && GovernorInlets.targets(player, pos), "not-reachable");
    }

    private static void sample(ServerPlayer player, BlockPos pos, GovernorSupply.Status status, int amount) {
        var result = GovernorInlets.report(player).orElseThrow(() -> new IllegalStateException("AF_FOUNDER_FAIL authority"));
        require(result.stores().size() == 1 && result.complete() == (status == LIVE)
                && new GovernorSupply.Reading(status, amount).equals(result.stores().get(pos))
                && result.observedMb() == amount, "unexpected-sample");
    }

    private static void released(ServerPlayer player, BlockPos pos) {
        require(GovernorInlets.link(player, pos, false)
                && GovernorInlets.report(player).orElseThrow().stores().isEmpty(), "release-control");
    }

    private static void absent(LevelChunk chunk, BlockPos pos) {
        require(chunk.getBlockState(pos).is(ShelterInlet.BLOCK.get())
                && chunk.getBlockEntityNbt(pos) == null
                && chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK) == null, "entity-present");
    }

    // All release controls use the same founder, position and empty inlet before any stock is added.
    static void controls(ServerPlayer player, BlockPos pos) {
        var level = player.serverLevel();
        var chunk = loaded(level, pos);
        var initial = (ShelterInlet) level.getBlockEntity(pos);
        access(player, pos);
        require(GovernorInlets.link(player, pos, true), "matched-link");
        sample(player, pos, LIVE, 0);
        released(player, pos);
        require(!initial.getPersistentData().contains(MARK), "matched-marker");
        require(GovernorInlets.link(player, pos, true)
                && level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState())
                && chunk.getBlockState(pos).isAir(), "removed-setup");
        sample(player, pos, UNKNOWN, 0);
        released(player, pos);

        var state = ShelterInlet.BLOCK.get().defaultBlockState();
        require(level.setBlockAndUpdate(pos, state) && GovernorInlets.link(player, pos, true),
                "replacement-link");
        var prior = level.getBlockEntity(pos);
        require(level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState())
                && level.setBlockAndUpdate(pos, state), "replacement-placement");
        var other = level.getBlockEntity(pos);
        require(other instanceof ShelterInlet && other != prior && !other.getPersistentData().contains(MARK),
                "replacement-marked");
        sample(player, pos, STALE, 0);
        require(!GovernorInlets.link(player, pos, true), "implicit-replacement");
        released(player, pos);
        require(!other.getPersistentData().contains(MARK), "replacement-altered");

        // Immediate lookup is a different state. Demonstrate it on an unlinked empty control only.
        chunk.removeBlockEntity(pos);
        absent(chunk, pos);
        var fresh = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.IMMEDIATE);
        require(fresh instanceof ShelterInlet && fresh != other && !fresh.isRemoved()
                && !fresh.getPersistentData().contains(MARK), "immediate-control");
        require(GovernorInlets.report(player).orElseThrow().stores().isEmpty(), "control-claim");
        LogUtils.getLogger().info("AF_RELEASE controls=matched,removed,unmarked immediate=fresh");
    }

    private static UUID savedLink(ServerPlayer player, BlockPos pos) throws IOException {
        require(Files.mismatch(BASE, LEDGER) == -1
                && Files.getLastModifiedTime(LEDGER).toMillis() == Files.getLastModifiedTime(BASE).toMillis(),
                "changed-ledger");
        var data = NbtIo.readCompressed(BASE, NbtAccounter.create(1048576L)).getCompound("data");
        var rows = data.getList("Links", Tag.TAG_COMPOUND);
        require(data.getInt("Version") == 1 && rows.size() == 1, "ledger-shape");
        var row = rows.getCompound(0);
        require(row.getLong("Pos") == pos.asLong() && row.getUUID("Founder").equals(player.getUUID())
                && row.hasUUID("Home") && row.hasUUID("Link"), "ledger-owner");
        return row.getUUID("Link");
    }

    private static ShelterInlet intact(ServerPlayer player, BlockPos pos) throws IOException {
        var level = player.serverLevel();
        var chunk = loaded(level, pos);
        var current = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
        require(current instanceof ShelterInlet && !current.isRemoved() && current.getLevel() == level,
                "missing-original");
        var inlet = (ShelterInlet) current;
        var tag = inlet.saveWithFullMetadata(level.registryAccess());
        require(inlet.getPersistentData().getUUID(MARK).equals(savedLink(player, pos))
                && tag.getInt("PureMb") == 375 && tag.getInt("Charge") == 25 && inlet.getEnergyStored() == 25,
                "identity-or-stock");
        sample(player, pos, LIVE, 375);
        return inlet;
    }

    static void run(ServerPlayer player, BlockPos pos, int boot) throws IOException {
        var level = player.serverLevel();
        var chunk = loaded(level, pos);
        if (boot == 1) {
            require(GovernorInlets.link(player, pos, true), "link-original");
            require(level.getServer().saveEverything(true, true, true), "save-original");
            IOUtilities.waitUntilIOWorkerComplete();
            Files.copy(LEDGER, BASE, java.nio.file.StandardCopyOption.COPY_ATTRIBUTES);
        }
        var inlet = intact(player, pos);
        if (boot == 2) {
            access(player, pos);
            var original = inlet.saveWithFullMetadata(level.registryAccess());
            chunk.removeBlockEntity(pos);
            require(inlet.isRemoved(), "original-attached");
            absent(chunk, pos);
            sample(player, pos, UNKNOWN, 0);
            access(player, pos);
            absent(chunk, pos);
            require(!GovernorInlets.link(player, pos, false), "unavailable-released");
            absent(chunk, pos);
            require(!GovernorInlets.link(player, pos, true), "unavailable-reassigned");
            absent(chunk, pos);
            sample(player, pos, UNKNOWN, 0);
            require(loaded(level, pos) == chunk, "changed-chunk");
            // Publish only saved data during the artificial gap. Never save a missing machine to its chunk.
            level.getDataStorage().save();
            IOUtilities.waitUntilIOWorkerComplete();
            savedLink(player, pos);
            absent(chunk, pos);

            // End the fixture gap by returning the exact original NBT as a pending record.
            chunk.setBlockEntityNbt(original.copy());
            require(chunk.getBlockEntityNbt(pos) != null && !chunk.getBlockEntities().containsKey(pos),
                    "not-pending");
            sample(player, pos, LIVE, 375);
            var returned = intact(player, pos);
            require(returned != inlet && chunk.getBlockEntityNbt(pos) == null
                    && original.equals(returned.saveWithFullMetadata(level.registryAccess())), "promotion");
            LogUtils.getLogger().info("AF_RELEASE unavailable=unknown release=denied assign=denied pending=live");
        }
        require(level.getServer().saveEverything(true, true, true), "save-end");
        IOUtilities.waitUntilIOWorkerComplete();
        intact(player, pos);
        if (boot == 3) LogUtils.getLogger().info("AF_RELEASE restart=held water=375 fe=25");
    }
}
