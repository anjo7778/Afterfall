package dev.afterfall;

import dev.afterfall.CampHistory.Site;
import dev.afterfall.CampLayout.Square;
import java.util.ArrayList;
import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;

/** Finish first contact synchronously between queuing a chunk and sending its terrain. */
final class CampArrival {
    private static final Map<ServerLevel, View> VIEWS = new WeakHashMap<>();
    private record Preview(long neighbor, CampHistory.Past past) {}
    private static final class View {
        final Set<Long> sent = new HashSet<>();
        final LinkedHashMap<Site, Preview> previews = new LinkedHashMap<>();
        boolean placing;

        CampHistory.Past preview(long seed, Site site, long day, long neighbor) {
            var cached = previews.get(site);
            if (cached == null || cached.neighbor() != neighbor || cached.past().day() != day) {
                if (previews.size() >= 32) previews.pollFirstEntry();
                cached = new Preview(neighbor, CampHistory.at(seed, site, day, neighbor));
                previews.put(site, cached);
            }
            return cached.past();
        }
    }

    private CampArrival() {}

    static void sent(ChunkWatchEvent.Sent event) {
        var level = event.getLevel();
        if (level.dimension() == Level.OVERWORLD && level.getServer().isSingleplayer()) {
            VIEWS.computeIfAbsent(level, key -> new View()).sent.add(event.getPos().toLong());
        }
    }

    static void unwatch(ChunkWatchEvent.UnWatch event) {
        var view = VIEWS.get(event.getLevel());
        if (view != null) view.sent.remove(event.getPos().toLong());
    }

    static void watch(ChunkWatchEvent.Watch event) {
        var level = event.getLevel();
        var player = event.getPlayer();
        if (level.dimension() != Level.OVERWORLD || !level.getServer().isSameThread()
                || !AfterfallConfig.ALPHA4_SETTLEMENTS.get() || !CampExpansion.enabled(level)
                || !level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
                || player.level() != level || !player.isAlive()
                || player.gameMode.getGameModeForPlayer() != GameType.SURVIVAL) return;
        var pos = event.getPos();
        long seed = level.getSeed();
        int spacing = CampHistory.SPACING / 16;
        var site = new Site(Math.floorDiv(pos.x, spacing), Math.floorDiv(pos.z, spacing));
        int cx = site.x(seed) >> 4;
        int cz = site.z(seed) >> 4;
        if (Math.abs(pos.x - cx) > 2 || Math.abs(pos.z - cz) > 2) return;
        var view = VIEWS.computeIfAbsent(level, key -> new View());
        if (view.placing) return;
        var data = SettlementData.get(level.getServer()).orElse(null);
        if (data == null) return;
        view.placing = true;
        try {
            if (CampRecovery.watch(level, data, site, event.getChunk(), view.sent)) return;
        } finally {
            view.placing = false;
        }
        if (data.origins.firstDay(seed, site) != 0) return;
        var chunks = new HashMap<Square, LevelChunk>();
        for (int x = cx - 2; x <= cx + 2; x++) for (int z = cz - 2; z <= cz + 2; z++) {
            var chunk = level.getChunkSource().getChunkNow(x, z);
            if (chunk != null && CampRecovery.stamped(chunk)) return;
            if (view.sent.contains(ChunkPos.asLong(x, z))) continue;
            if (chunk != null && chunk.getInhabitedTime() <= 1200) chunks.put(new Square(x, z), chunk);
        }
        var squares = new ArrayList<>(chunks.keySet());
        squares.sort(Comparator.comparingInt((Square s) -> distance(s, cx, cz))
                .thenComparingInt(Square::x).thenComparingInt(Square::z));
        if (squares.isEmpty() || distance(squares.getFirst(), cx, cz) > 2) return;
        long neighbor = data.origins.firstDay(seed, site.neighbor());
        long day = Math.max(neighbor, OutbreakCalendar.day(level.getDayTime()));
        var past = view.preview(seed, site, day, neighbor);
        if (past.residents() > 0 && squares.size() * 4 < past.buildings().size()) return;
        var heights = new HashMap<Long, Integer>();
        CampLayout.Terrain terrain = (x, z) -> heights.computeIfAbsent(ChunkPos.asLong(x, z),
                key -> ground(level, chunks.get(new Square(x >> 4, z >> 4)), x, z));
        for (var square : squares) {
            if (distance(square, cx, cz) > 2) break;
            int x = square.x() * 16 + 8;
            int z = square.z() * 16 + 8;
            if (Math.hypot(player.getX() - x, player.getZ() - z) < 32
                    || data.settlements().stream().anyMatch(s -> Math.hypot(s.x() - x, s.z() - z) < 72)) continue;
            int y = terrain.ground(x, z);
            if (y == CampLayout.Terrain.BLOCKED || CampExpansion.threatened(level, new BlockPos(x, y, z))) continue;
            var streets = streets(terrain, x, y, z, Math.max(1, past.residents()), squares);
            if (streets.size() < Math.max(1, past.residents())) continue;
            var lots = CampLayout.arrange(past.residents() == 0 ? List.of() : past.buildings(), squares, terrain);
            if (lots.isEmpty()) return;
            // Back off after a veto, never while waiting for a large enough unseen footprint.
            if (!data.origins.mayAttempt(site, level.getGameTime())) return;
            view.placing = true;
            try {
                if (arrive(level, data, site, past, streets, lots.get())) view.previews.remove(site);
            } finally {
                view.placing = false;
            }
            return;
        }
    }

    private static int distance(Square s, int x, int z) {
        return (s.x() - x) * (s.x() - x) + (s.z() - z) * (s.z() - z);
    }

    private static int ground(ServerLevel level, LevelChunk chunk, int x, int z) {
        int blocked = CampLayout.Terrain.BLOCKED;
        if (chunk == null) return blocked;
        int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) + 1;
        var pos = new BlockPos(x, y, z);
        if (level.isOutsideBuildHeight(y + 4) || !level.getWorldBorder().isWithinBounds(pos)
                || !chunk.getBlockState(pos.below()).is(Blocks.GRASS_BLOCK)
                || chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) > y) return blocked;
        var state = chunk.getBlockState(pos);
        if (!state.isAir() && !state.is(Blocks.SHORT_GRASS)) return blocked;
        return level.getEntities((Entity) null, new AABB(pos).expandTowards(0, 4, 0)).isEmpty() ? y : blocked;
    }

    private static List<BlockPos> streets(CampLayout.Terrain terrain, int x, int y, int z, int count,
                                          List<Square> squares) {
        var positions = new ArrayList<BlockPos>();
        positions.add(new BlockPos(x, y, z));
        // Keep the founder at the center. Large groups can use streets in adjacent lots.
        var nearby = new ArrayList<>(squares);
        nearby.sort(Comparator.comparingInt(s -> distance(s, x >> 4, z >> 4)));
        for (var square : nearby) {
            int sx = square.x() * 16 + 8;
            int sz = square.z() * 16 + 8;
            if (Math.abs(sx - x) > 16 || Math.abs(sz - z) > 16) continue;
            for (int d = 2; d <= 6; d += 2) for (var direction : Direction.Plane.HORIZONTAL) {
                if (positions.size() == count) return positions;
                int px = sx + d * direction.getStepX();
                int pz = sz + d * direction.getStepZ();
                int py = terrain.ground(px, pz);
                if (py >= y - 1 && py <= y + 1) positions.add(new BlockPos(px, py, pz));
            }
        }
        return positions;
    }

    private record Change(BlockSnapshot snapshot, net.minecraft.world.level.block.Block placed) {
        boolean clean() {
            return snapshot.getCurrentState().equals(snapshot.getState());
        }

        void undo() {
            if (!clean() && snapshot.getCurrentState().is(placed)) snapshot.restore();
        }
    }

    private static boolean arrive(ServerLevel level, SettlementData data, Site site, CampHistory.Past past,
                                  List<BlockPos> streets, List<CampLayout.Lot> lots) {
        var center = streets.getFirst();
        if (past.residents() == 0) lots = ruins(level, center, past);
        var receipt = new CampJournal(level.getSeed(), site, past, streets, lots);
        var people = new ArrayList<Villager>();
        for (int i = 0; i < streets.size(); i++) {
            var person = resident(level, receipt, i);
            if (person == null || level.getEntity(person.getUUID()) != null) return false;
            people.add(person);
        }
        var founder = people.getFirst();
        if (!EventHooks.canEntityGrief(level, founder)) return false;
        var file = CampRecovery.file(level, site);
        try {
            receipt.begin(file);
        } catch (IOException error) {
            CampRecovery.failed(file, error);
            return false;
        }
        var changes = new ArrayList<Change>();
        var added = new ArrayList<Villager>();
        boolean committed = false;
        boolean attemptedLedger = false;
        try {
            if (!build(level, receipt, founder, lots, changes, false)) return false;
            if (past.residents() > 0) {
                for (var person : people) {
                    if (!level.addFreshEntity(person)) return false;
                    added.add(person);
                }
            }
            if (!intact(level, receipt, lots)) return false;
            attemptedLedger = true;
            committed = data.establish(level.getSeed(), site, past, center.getX(), center.getZ(), level.getGameTime());
            attemptedLedger = false;
            if (committed) CampRecovery.completed(level, receipt);
            return committed;
        } finally {
            if (!committed) {
                added.forEach(Villager::discard);
                // An incomplete rollback keeps the receipt and can only retry at the same coordinates.
                if (undo(changes) && !attemptedLedger && added.stream().allMatch(Entity::isRemoved)) {
                    CampRecovery.remove(file);
                }
            }
        }
    }

    static Villager resident(ServerLevel level, CampJournal receipt, int index) {
        var person = EntityType.VILLAGER.create(level);
        if (person == null) return null;
        var pos = receipt.streets().get(index);
        person.setUUID(receipt.site().identity(receipt.seed(), index + 1));
        person.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
        person.setPersistenceRequired();
        person.getPersistentData().putUUID(CampRecovery.ORIGIN, receipt.id());
        return person;
    }

    static boolean repair(ServerLevel level, CampJournal receipt, List<CampLayout.Lot> lots) {
        var actor = resident(level, receipt, 0);
        if (actor == null || !EventHooks.canEntityGrief(level, actor)) return false;
        var changes = new ArrayList<Change>();
        boolean done = false;
        try {
            done = build(level, receipt, actor, lots, changes, true) && intact(level, receipt, lots);
            return done;
        } finally {
            if (!done) undo(changes);
        }
    }

    private static boolean undo(List<Change> changes) {
        for (var change : changes.reversed()) change.undo();
        return changes.stream().allMatch(Change::clean);
    }

    private static BlockPos target(CampLayout.Lot lot, Construction.Cell cell, boolean ruin) {
        var center = new BlockPos(lot.x(), lot.y(), lot.z());
        return ruin ? center : center.offset(cell.dx(), cell.dy(), cell.dz());
    }

    private static boolean intact(ServerLevel level, CampJournal receipt, List<CampLayout.Lot> lots) {
        boolean ruin = receipt.past().residents() == 0;
        for (var lot : lots) for (var cell : lot.plan().cells) {
            if (!level.getBlockState(target(lot, cell, ruin)).is(ConstructionCommands.block(cell))) return false;
            if (ruin) break;
        }
        return true;
    }

    private static boolean build(ServerLevel level, CampJournal receipt, Villager actor, List<CampLayout.Lot> lots,
                                 List<Change> changes, boolean recovery) {
        boolean ruin = receipt.past().residents() == 0;
        for (var lot : lots) for (var cell : lot.plan().cells) {
            var pos = target(lot, cell, ruin);
            if (!level.getWorldBorder().isWithinBounds(pos) || level.isOutsideBuildHeight(pos)) return false;
            var block = ConstructionCommands.block(cell);
            var current = level.getBlockState(pos);
            var step = CampJournal.step(recovery && current.is(block), current.isAir() || current.is(Blocks.SHORT_GRASS));
            if (step == CampJournal.Step.WAIT) return false;
            if (step == CampJournal.Step.PLACE) {
                if (cell.dy() == 0 && !level.getBlockState(pos.below()).is(Blocks.GRASS_BLOCK)) return false;
                if (!place(level, actor, pos, cell, changes)) return false;
            }
            if (ruin) break;
        }
        return true;
    }

    private static boolean place(ServerLevel level, Villager actor, BlockPos pos, Construction.Cell cell,
                                 List<Change> changes) {
        var original = level.getBlockState(pos);
        if (!original.isAir() && !original.is(Blocks.SHORT_GRASS)) return false;
        var state = ConstructionCommands.block(cell).defaultBlockState();
        if (!state.canSurvive(level, pos) || !level.getEntities((Entity) null, new AABB(pos)).isEmpty()) return false;
        var snapshot = BlockSnapshot.create(level.dimension(), level, pos);
        changes.add(new Change(snapshot, state.getBlock()));
        return level.setBlockAndUpdate(pos, state) && !EventHooks.onBlockPlace(actor, snapshot, Direction.UP)
                && level.getBlockState(pos).is(state.getBlock());
    }

    private static List<CampLayout.Lot> ruins(ServerLevel level, BlockPos center, CampHistory.Past past) {
        var lots = new ArrayList<CampLayout.Lot>();
        int stone = past.buildings().contains(Construction.Plan.BARRICADE_V1) ? 3 : past.stock().stone();
        int wood = past.buildings().contains(Construction.Plan.SHELTER_V1) ? 4 : past.stock().timber();
        for (int i = 0; i < 6; i++) {
            if (i < 2 ? stone < i + 1 : wood < i - 1) continue;
            var pos = center.offset(i < 2 ? i - 1 : (i % 2 == 0 ? -2 : 2), 0, i < 2 ? 0 : (i < 4 ? 2 : -2));
            if (!level.getBlockState(pos.below()).is(Blocks.GRASS_BLOCK)) continue;
            var plan = i < 2 ? Construction.Plan.BARRICADE_V1 : Construction.Plan.SHELTER_V1;
            lots.add(new CampLayout.Lot(plan, pos.getX(), pos.getY(), pos.getZ()));
        }
        return List.copyOf(lots);
    }
}
