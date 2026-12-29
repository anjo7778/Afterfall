package dev.afterfall;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/** Optional Overworld location assignments. Neither machine contents nor governor identity are saved here. */
public final class GovernorInlets extends SavedData {
    private static final Factory<GovernorInlets> FACTORY = new Factory<>(GovernorInlets::new, GovernorInlets::load);
    private static final String NAME = "afterfall_governor_inlets";
    private static final String MARK = "afterfall:governor_inlet_link";
    private record Claim(UUID site, UUID founder, UUID link) {
        boolean belongsTo(Office office) {
            return site.equals(office.site()) && founder.equals(office.founder());
        }

        boolean matches(ShelterInlet inlet) {
            // Legacy position-only claims remain reserved until explicitly released.
            if (link == null) return false;
            var tag = inlet.getPersistentData();
            return tag.hasUUID(MARK) && link.equals(tag.getUUID(MARK));
        }
    }
    private final Map<BlockPos, Claim> links = new HashMap<>();
    private boolean valid = true;
    private boolean checkTrailer;

    private GovernorInlets() {}

    // Only the Overworld calls this. DimensionDataStorage may return null for both an
    // absent file and a failed decode. Never create a writable ledger over the latter.
    private static GovernorInlets assignments(ServerLevel level) {
        var storage = level.getDataStorage();
        var ledger = storage.get(FACTORY, NAME);
        if (ledger != null && !ledger.checkTrailer) return ledger;
        var file = level.getServer().getWorldPath(LevelResource.ROOT).resolve("data").resolve(NAME + ".dat");
        if (ledger == null) {
            ledger = new GovernorInlets();
            ledger.valid = Files.notExists(file, LinkOption.NOFOLLOW_LINKS);
            storage.set(NAME, ledger);
        } else {
            // The NBT reader can finish before consuming the gzip trailer. Validate it once per load.
            ledger.checkTrailer = false;
            try (var raw = Files.newInputStream(file); var gzip = new GZIPInputStream(raw)) {
                gzip.transferTo(OutputStream.nullOutputStream());
            } catch (IOException invalid) {
                ledger.valid = false;
            }
        }
        return ledger;
    }

    // Match the native governor command's single private Survival founder and unambiguous player home.
    private static Optional<Office> current(ServerPlayer player) {
        var level = player.serverLevel();
        if (!enabled(level) || level.getPlayerByUUID(player.getUUID()) != player
                || !GovernorCommands.founder(level, player.getUUID())) return Optional.empty();
        var data = SettlementData.fromStorage(level.getDataStorage()).orElse(null);
        if (data == null) return Optional.empty();
        var site = uniqueHome(data, player.getUUID());
        if (site == null) return Optional.empty();
        var appointment = data.governors.office(site);
        return appointment == null ? Optional.empty()
                : Optional.of(new Office(site.id(), player.getUUID(), appointment.citizen()));
    }

    private static SettlementRoster.Settlement uniqueHome(SettlementData data, UUID founder) {
        var sites = data.settlements().stream().filter(s -> s.kind() == SettlementRoster.Owner.PLAYER
                && s.owner().equals(founder)).limit(2).toList();
        return sites.size() == 1 ? sites.getFirst() : null;
    }

    public static Optional<GovernorSupply.Sample> report(ServerPlayer founder) {
        return current(founder).flatMap(office -> office.report(founder.serverLevel()));
    }

    /** Link a targeted inlet. Release clears only this assignment and its matching machine marker. */
    public static boolean link(ServerPlayer founder, BlockPos pos, boolean assign) {
        var level = founder.serverLevel();
        var office = current(founder).orElse(null);
        if (office == null || !founder.canInteractWithBlock(pos, 0)
                || level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null
                || !level.getWorldBorder().isWithinBounds(pos) || !level.isPositionEntityTicking(pos)
                || !level.mayInteract(founder, pos) || (assign && !targets(founder, pos))
                || founder.serverLevel() != level
                || !office.equals(current(founder).orElse(null))) return false;
        return office.link(level, pos, assign);
    }

    // Target validation alone grants no access. Keep unlink available for a removed inlet.
    static boolean targets(ServerPlayer player, BlockPos pos) {
        var level = player.serverLevel();
        if (!enabled(level) || !player.canInteractWithBlock(pos, 0)) return false;
        double range = player.blockInteractionRange();
        var start = player.getEyePosition();
        var end = start.add(player.getViewVector(1).scale(range));
        // Vanilla pick may consult blocks beyond the requested position. Refuse an unloaded
        // ray envelope before tracing, including the tiny endpoint extension used by clipping.
        int minX = (int) Math.floor(Math.min(start.x, end.x) - 0.001) >> 4;
        int maxX = (int) Math.floor(Math.max(start.x, end.x) + 0.001) >> 4;
        int minZ = (int) Math.floor(Math.min(start.z, end.z) - 0.001) >> 4;
        int maxZ = (int) Math.floor(Math.max(start.z, end.z) + 0.001) >> 4;
        for (int x = minX; x <= maxX; x++)
            for (int z = minZ; z <= maxZ; z++)
                if (level.getChunkSource().getChunkNow(x, z) == null) return false;
        var hit = player.pick(range, 1, false);
        return hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK
                && block.getBlockPos().equals(pos);
    }

    private static boolean enabled(ServerLevel level) {
        var server = level.getServer();
        return server.isSameThread() && level.dimension() == Level.OVERWORLD && server.overworld() == level
                && AfterfallConfig.ALPHA4_SETTLEMENTS.get() && AfterfallConfig.ALPHA2_UTILITIES.get();
    }

    private static ShelterInlet present(ServerLevel level, BlockPos pos) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return null;
        var entity = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
        return entity instanceof ShelterInlet inlet && !inlet.isRemoved() && inlet.getLevel() == level ? inlet : null;
    }

    // Internal server context, never accepted from a client. Revalidate even within one tick.
    record Office(UUID site, UUID founder, UUID citizen) {
        private GovernorInlets resolve(ServerLevel level) {
            if (!enabled(level)) return null;
            var data = SettlementData.fromStorage(level.getDataStorage()).orElse(null);
            if (data == null) return null;
            var home = uniqueHome(data, founder);
            if (home == null || !home.id().equals(site)
                    || !data.mutable(home) || data.disputed(home) || data.civilianHome(citizen) != home) return null;
            var current = data.governors.office(home);
            if (current == null || !current.citizen().equals(citizen)) return null;
            var ledger = assignments(level);
            if (!ledger.valid) return null;
            // A transferred home still carrying the former founder's links has unresolved ownership.
            // Do not report a complete empty home, disclose old locations or silently adopt them.
            for (var key : ledger.links.values())
                if (key.site().equals(site) && !key.founder().equals(founder)) return null;
            return ledger;
        }

        Optional<GovernorSupply.Sample> report(ServerLevel level) {
            var ledger = resolve(level);
            if (ledger == null) return Optional.empty();
            var readings = new HashMap<BlockPos, GovernorSupply.Reading>();
            // The ledger already enforces one claim per position across all homes.
            ledger.links.forEach((pos, claim) -> {
                if (claim.belongsTo(this))
                    readings.put(pos, GovernorSupply.observe(level, pos, claim::matches));
            });
            return Optional.of(new GovernorSupply.Sample(level.getGameTime(), readings));
        }

        boolean link(ServerLevel level, BlockPos pos, boolean assign) {
            var ledger = resolve(level);
            if (ledger == null) return false;
            var claim = ledger.links.get(pos);
            if (assign) {
                if (claim != null) return false;
                var inlet = present(level, pos);
                if (inlet == null || inlet.getPersistentData().contains(MARK)) return false;
                var reading = GovernorSupply.observe(level, pos,
                        current -> current == inlet && !current.getPersistentData().contains(MARK));
                if (reading.status() != GovernorSupply.Status.LIVE) return false;
                UUID id = UUID.randomUUID();
                inlet.getPersistentData().putUUID(MARK, id);
                inlet.setChanged();
                ledger.links.put(pos.immutable(), new Claim(site, founder, id));
            } else {
                if (claim == null || !claim.belongsTo(this)
                        || level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) return false;
                var inlet = present(level, pos);
                if (inlet != null && inlet.getPersistentData().contains(MARK)) {
                    if (!claim.matches(inlet)) return false;
                    inlet.getPersistentData().remove(MARK);
                    inlet.setChanged();
                }
                ledger.links.remove(pos);
            }
            ledger.setDirty();
            return true;
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (!valid) throw new IllegalStateException("Invalid inlet assignments");
        tag.putInt("Version", 1);
        var rows = new ListTag();
        links.forEach((pos, owner) -> {
            var row = new CompoundTag();
            row.putLong("Pos", pos.asLong());
            row.putUUID("Home", owner.site());
            row.putUUID("Founder", owner.founder());
            if (owner.link() != null) row.putUUID("Link", owner.link());
            rows.add(row);
        });
        tag.put("Links", rows);
        return tag;
    }

    private static GovernorInlets load(CompoundTag tag, HolderLookup.Provider registries) {
        var ledger = new GovernorInlets();
        ledger.checkTrailer = true;
        if (tag.getInt("Version") != 1 || !(tag.get("Links") instanceof ListTag rows)) {
            ledger.valid = false;
            return ledger;
        }
        for (var entry : rows) {
            if (!(entry instanceof CompoundTag row) || !row.contains("Pos", Tag.TAG_LONG)
                    || !row.hasUUID("Home") || !row.hasUUID("Founder")
                    || (row.contains("Link") && !row.hasUUID("Link"))
                    || ledger.links.putIfAbsent(BlockPos.of(row.getLong("Pos")),
                            new Claim(row.getUUID("Home"), row.getUUID("Founder"),
                                    row.hasUUID("Link") ? row.getUUID("Link") : null)) != null) {
                ledger.valid = false;
                break;
            }
        }
        return ledger;
    }
}
