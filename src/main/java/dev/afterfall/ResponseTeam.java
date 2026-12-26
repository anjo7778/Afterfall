package dev.afterfall;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Discover only meeting points known to a loaded adult villager. Never search or generate chunks. */
final class ResponseTeam {
    private static final int[][] OFFSETS = {
            {-3, 0}, {-1, -1}, {1, -1}, {3, 0}, {-2, -2}, {2, 2}, {-2, 2}, {2, -2},
            {3, 1}, {-3, 1}, {-1, 3}, {-1, -3}, {1, 3}, {1, -3}, {3, -1}, {-3, -1}
    };

    private ResponseTeam() {}

    static void discover(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Villager local)
                || (local.tickCount != 1 && (local.tickCount + local.getId()) % 200 != 0)
                || !(local.level() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
                || !Responder.enabled() || local.isBaby() || !local.isAlive()) return;
        var meeting = local.getBrain().getMemory(MemoryModuleType.MEETING_POINT).orElse(null);
        if (meeting == null || !meeting.dimension().equals(level.dimension())
                || !meeting.pos().closerToCenterThan(local.position(), 32)) return;
        var data = RegionalOutbreak.get(level);
        deploy(level, meeting.pos(), data);
    }

    static boolean deploy(ServerLevel level, BlockPos bell, RegionalOutbreak data) {
        if (!Responder.enabled() || !data.readable() || level.dimension() != Level.OVERWORLD) return false;
        var district = District.at(bell.getX(), bell.getZ());
        if (data.posted(district) || !level.hasChunkAt(bell) || !level.getBlockState(bell).is(Blocks.BELL)) return false;
        var stage = data.report(level.getSeed(), district).stage();
        if (stage != District.Stage.OPEN && stage != District.Stage.STRAINED) return false;
        var roles = Responder.Role.values();
        var sites = sites(level, bell, roles.length);
        if (sites.size() < roles.length) return false;
        // Refuse a crowded site before touching history. Guard against reentry from entity join hooks.
        return data.postTeam(district, () -> {
            boolean added = false;
            for (int i = 0; i < roles.length; i++) {
                var person = roles[i].type.get().create(level);
                if (person == null) continue;
                var site = sites.get(i);
                person.moveTo(site.getX() + 0.5, site.getY(), site.getZ() + 0.5, 180, 0);
                person.station(bell);
                added |= level.addFreshEntity(person);
            }
            return added;
        });
    }

    private static List<BlockPos> sites(ServerLevel level, BlockPos bell, int count) {
        var sites = new ArrayList<BlockPos>(count);
        for (var offset : OFFSETS) {
            var column = bell.offset(offset[0], 0, offset[1]);
            if (!level.hasChunkAt(column)) continue;
            for (int dy = 1; dy >= -1; dy--) {
                var foot = column.offset(0, dy, 0);
                var below = foot.below();
                var ground = level.getBlockState(below);
                if (!level.getWorldBorder().isWithinBounds(foot) || !ground.isFaceSturdy(level, below, Direction.UP)
                        || ground.is(Blocks.MAGMA_BLOCK) || ground.is(Blocks.CAMPFIRE) || ground.is(Blocks.SOUL_CAMPFIRE)
                        || !level.isEmptyBlock(foot) || !level.isEmptyBlock(foot.above())) continue;
                var box = new AABB(foot).expandTowards(0, 1, 0);
                if (!level.getEntities((Entity) null, box, Entity::isAlive).isEmpty()) continue;
                sites.add(foot);
                break;
            }
            if (sites.size() == count) break;
        }
        return sites;
    }
}
