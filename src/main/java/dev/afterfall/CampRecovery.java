package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import dev.afterfall.CampHistory.Site;
import dev.afterfall.CampLayout.Lot;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.event.entity.EntityEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/** Replay a fixed receipt across independent chunk, entity and SavedData writes. Never request chunk tickets. */
final class CampRecovery {
    static final String ORIGIN = "AfterfallCampOrigin";
    static final DeferredRegister<AttachmentType<?>> TYPES =
            DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, Afterfall.MOD_ID);
    private static final Supplier<AttachmentType<String>> STAMP = TYPES.register("camp_generated",
            () -> AttachmentType.builder(() -> "").serialize(Codec.STRING).build());
    private static final Map<ServerLevel, Session> SESSIONS = new WeakHashMap<>();

    private static final class Session {
        final Map<Site, Pending> pending = new HashMap<>();
        final Set<Site> complete = new HashSet<>();
        final Set<Site> unreadable = new HashSet<>();
        final Map<UUID, Set<Long>> travel = new HashMap<>();
    }

    private static final class Pending {
        final CampJournal receipt;
        final Map<Long, List<Lot>> lots = new HashMap<>();
        boolean changed;

        Pending(CampJournal receipt) {
            this.receipt = receipt;
            for (var lot : receipt.lots()) {
                long key = ChunkPos.asLong(lot.x() >> 4, lot.z() >> 4);
                lots.computeIfAbsent(key, ignored -> new ArrayList<>()).add(lot);
            }
        }
    }

    private CampRecovery() {}

    static Path file(ServerLevel level, Site site) {
        return file(level, site.identity(level.getSeed(), 0));
    }

    private static Path file(ServerLevel level, UUID id) {
        return level.getServer().getWorldPath(LevelResource.ROOT).resolve("data/afterfall_arrivals")
                .resolve(id + ".nbt");
    }

    static void failed(Path path, IOException error) {
        LogUtils.getLogger().error("Could not reconcile settlement receipt {}", path, error);
    }

    static void remove(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException error) {
            failed(path, error);
        }
    }

    static boolean stamped(LevelChunk chunk) {
        return chunk.hasData(STAMP);
    }

    private static void stamp(LevelChunk chunk, CampJournal receipt) {
        chunk.setData(STAMP, receipt.id().toString());
        chunk.setUnsaved(true);
    }

    static void completed(ServerLevel level, CampJournal receipt) {
        var session = SESSIONS.computeIfAbsent(level, ignored -> new Session());
        for (long key : new Pending(receipt).lots.keySet()) {
            var chunk = level.getChunkSource().getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key));
            if (chunk != null) stamp(chunk, receipt);
        }
        // Keep the receipt until a subsequent world load sees all three stores agree.
        session.complete.add(receipt.site());
    }

    static boolean watch(ServerLevel level, SettlementData data, Site site, LevelChunk watched, Set<Long> sent) {
        var session = SESSIONS.computeIfAbsent(level, ignored -> new Session());
        if (session.complete.contains(site) || session.unreadable.contains(site)) return true;
        var pending = session.pending.get(site);
        if (pending == null) {
            var path = file(level, site);
            if (Files.notExists(path)) return false;
            try {
                pending = new Pending(CampJournal.read(path, level.getSeed(), site));
                session.pending.put(site, pending);
            } catch (IOException error) {
                session.unreadable.add(site);
                failed(path, error);
                return true;
            }
        }
        var receipt = pending.receipt;
        if (!data.origins.compatible(receipt)) return true;
        for (var entry : pending.lots.entrySet()) {
            long key = entry.getKey();
            if (sent.contains(key)) continue;
            var chunk = key == watched.getPos().toLong() ? watched
                    : level.getChunkSource().getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key));
            if (chunk == null || chunk.hasData(STAMP)) continue;
            // The marker and blocks live in the same chunk save. Marked lots may have been edited later.
            if (CampArrival.repair(level, receipt, entry.getValue())) {
                stamp(chunk, receipt);
                pending.changed = true;
            }
        }
        return true;
    }

    // A resident may have walked into another entity region before the first save.
    // Record possible locations, never guess that an unloaded UUID has died or vanished.
    static void moved(EntityEvent.EnteringSection event) {
        if (!(event.getEntity() instanceof Villager person) || !(person.level() instanceof ServerLevel level)
                || level.dimension() != Level.OVERWORLD || !level.getServer().isSameThread()
                || !AfterfallConfig.ALPHA4_SETTLEMENTS.get() || !CampExpansion.enabled(level)
                || !person.getPersistentData().hasUUID(ORIGIN)) return;
        var old = event.getOldPos().chunk();
        var next = event.getNewPos().chunk();
        if (old.equals(next)) return;
        var siteFile = file(level, person.getPersistentData().getUUID(ORIGIN));
        if (Files.notExists(siteFile)) return;
        var path = trail(siteFile, person.getUUID());
        try {
            var session = SESSIONS.computeIfAbsent(level, ignored -> new Session());
            var travel = travel(session, path, person.getUUID());
            for (long key : new long[]{old.toLong(), next.toLong()}) {
                if (!travel.contains(key)) {
                    Files.writeString(path, key + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND,
                            StandardOpenOption.DSYNC);
                    travel.add(key);
                }
            }
        } catch (IOException error) {
            failed(path, error);
        }
    }

    private static Path trail(Path file, UUID id) {
        return file.resolveSibling(file.getFileName() + "." + id + ".chunks");
    }

    private static Set<Long> travel(Session session, Path path, UUID id) throws IOException {
        var result = session.travel.get(id);
        if (result == null) {
            result = new HashSet<>();
            if (!Files.notExists(path)) {
                try {
                    for (var line : Files.readAllLines(path)) result.add(Long.parseLong(line));
                } catch (NumberFormatException invalid) {
                    throw new IOException("Invalid resident trail", invalid);
                }
            }
            session.travel.put(id, result);
        }
        return result;
    }

    static void tick(ServerLevel level, SettlementData data) {
        var session = SESSIONS.get(level);
        if (session == null || session.pending.isEmpty()
                || !level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
                || level.players().stream().noneMatch(p -> p.isAlive()
                        && p.gameMode.getGameModeForPlayer() == GameType.SURVIVAL)) return;
        for (var pending : List.copyOf(session.pending.values())) {
            var journal = pending.receipt;
            var path = file(level, journal.site());
            try {
                if (!resume(level, data, session, pending, path)) continue;
                session.complete.add(journal.site());
                session.pending.remove(journal.site());
                if (!pending.changed) {
                    // A later restart witnessed the original ledger, stamps and surviving UUIDs together.
                    Files.deleteIfExists(path);
                    for (int i = 1; i <= journal.past().residents(); i++) {
                        var id = journal.site().identity(journal.seed(), i);
                        session.travel.remove(id);
                        remove(trail(path, id));
                    }
                }
            } catch (IOException error) {
                session.pending.remove(journal.site());
                session.unreadable.add(journal.site());
                failed(path, error);
            }
        }
    }

    private static boolean resume(ServerLevel level, SettlementData data, Session session,
                                  Pending pending, Path path) throws IOException {
        var receipt = pending.receipt;
        if (!data.origins.compatible(receipt)) return false;
        for (long key : pending.lots.keySet()) {
            var chunk = level.getChunkSource().getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key));
            if (chunk == null || !chunk.hasData(STAMP) || !receipt.id().toString().equals(chunk.getData(STAMP))) {
                return false;
            }
        }
        var site = receipt.site();
        var center = receipt.streets().getFirst();
        if (!level.areEntitiesLoaded(ChunkPos.asLong(center))) return false;
        boolean known = data.origins.firstDay(receipt.seed(), site) != 0;
        var missing = new ArrayList<Villager>();
        for (int i = 0; i < receipt.past().residents(); i++) {
            var id = site.identity(receipt.seed(), i + 1);
            if (data.losses.contains(id)) {
                if (!known) return false;
                continue;
            }
            var home = data.memberHome(id);
            if (known && (home == null || !receipt.id().equals(home.id()))) continue;
            if (!known && home != null) return false;
            // A portal transfer must not create a second copy in the overworld.
            for (var other : level.getServer().getAllLevels()) {
                if (other != level && other.getEntity(id) != null) return false;
            }
            var entity = level.getEntity(id);
            if (entity != null) {
                if (!(entity instanceof Villager person) || !person.isAlive()
                        || !person.getPersistentData().hasUUID(ORIGIN)
                        || !receipt.id().equals(person.getPersistentData().getUUID(ORIGIN))) return false;
                continue;
            }
            var pos = receipt.streets().get(i);
            if (!level.areEntitiesLoaded(ChunkPos.asLong(pos)) || !level.isPositionEntityTicking(pos)
                    || level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) return false;
            for (long key : travel(session, trail(path, id), id)) if (!level.areEntitiesLoaded(key)) return false;
            var person = CampArrival.resident(level, receipt, i);
            if (person == null || !level.getWorldBorder().isWithinBounds(pos)
                    || !level.getBlockState(pos.below()).isSolidRender(level, pos.below())
                    || !level.noCollision(person) || !level.getEntities(person, person.getBoundingBox()).isEmpty()) {
                return false;
            }
            missing.add(person);
        }
        if (known && missing.isEmpty()) return true;
        var added = new ArrayList<Villager>();
        boolean success = false;
        try {
            for (var person : missing) {
                if (!level.addFreshEntity(person)) return false;
                added.add(person);
            }
            success = receipt.reconcile(data, level.getGameTime());
            if (success) pending.changed = true;
            return success;
        } finally {
            if (!success) added.forEach(Villager::discard);
        }
    }
}
