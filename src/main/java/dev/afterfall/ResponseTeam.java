package dev.afterfall;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Discover only meeting points known to a loaded adult villager. Never search or generate chunks. */
final class ResponseTeam {
    // Prefer the square around the bell, then check the rest of the same 7x7 area.
    private static final List<BlockPos> OFFSETS = offsets();

    private static List<BlockPos> offsets() {
        var offsets = new LinkedHashSet<>(List.of(new BlockPos(-3, 0, 0), new BlockPos(-1, 0, -1),
                new BlockPos(1, 0, -1), new BlockPos(3, 0, 0)));
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                if (x != 0 || z != 0) offsets.add(new BlockPos(x, 0, z));
            }
        }
        return List.copyOf(offsets);
    }

    private ResponseTeam() {}

    static void discover(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Villager local)
                || (local.tickCount != 1 && (local.tickCount + local.getId()) % 200 != 0)
                || !(local.level() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
                || !Responder.enabled() || local.isBaby() || !local.isAlive()) return;
        var meeting = local.getBrain().getMemory(MemoryModuleType.MEETING_POINT).orElse(null);
        if (meeting == null || !meeting.dimension().equals(level.dimension())
                || !meeting.pos().closerToCenterThan(local.position(), 48)) return;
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
            var roster = new ArrayList<Responder>(roles.length);
            boolean complete = false;
            try {
                for (int i = 0; i < roles.length; i++) {
                    var person = roles[i].type.get().create(level);
                    if (person == null) return false;
                    var site = sites.get(i);
                    person.moveTo(site.getX() + 0.5, site.getY(), site.getZ() + 0.5, 180, 0);
                    person.station(bell);
                    roster.add(person);
                    if (!level.addFreshEntity(person)) return false;
                }
                // A later join hook can also remove an earlier recruit or invalidate the post.
                if (!level.hasChunkAt(bell) || !level.getBlockState(bell).is(Blocks.BELL)) return false;
                for (var person : roster) {
                    if (!person.isAddedToLevel() || !person.isAlive() || !person.assignedTo(bell)) return false;
                }
                complete = true;
                return true;
            } finally {
                // Only roll back these new objects. Never delete a prior team or replace a later casualty.
                if (!complete) {
                    for (var person : roster) {
                        if (person.isAddedToLevel() && !person.isRemoved()) person.discard();
                    }
                }
            }
        });
    }

    private static boolean clear(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        if (state.isAir()) return true;
        // Preserve vegetation and thin snow. Skip fire, liquids, berry bushes and solid snow.
        return (state.is(Blocks.SHORT_GRASS) || state.is(Blocks.TALL_GRASS) || state.is(Blocks.SNOW)
                || state.is(Blocks.FERN) || state.is(Blocks.LARGE_FERN) || state.is(BlockTags.SMALL_FLOWERS))
                && state.getFluidState().isEmpty() && state.getCollisionShape(level, pos).isEmpty();
    }

    static List<BlockPos> sites(ServerLevel level, BlockPos bell, int count) {
        var sites = new ArrayList<BlockPos>(count);
        for (var offset : OFFSETS) {
            var column = bell.offset(offset);
            if (!level.hasChunkAt(column)) continue;
            // Look down as well as up for a bell mounted above a well or village path.
            for (int dy = 1; dy >= -3; dy--) {
                var foot = column.offset(0, dy, 0);
                var below = foot.below();
                var ground = level.getBlockState(below);
                if (!level.getWorldBorder().isWithinBounds(foot)
                        || (!ground.is(Blocks.DIRT_PATH) && !ground.isFaceSturdy(level, below, Direction.UP))
                        || ground.is(Blocks.MAGMA_BLOCK) || ground.is(Blocks.CAMPFIRE) || ground.is(Blocks.SOUL_CAMPFIRE)
                        || !clear(level, foot) || !clear(level, foot.above())) continue;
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
