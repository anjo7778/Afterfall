package dev.afterfall;

import dev.afterfall.SettlementRoster.Settlement;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;

/** A private world's independent civilian camps. Surveys never harvest blocks or inspect containers. */
final class CampExpansion {
    private CampExpansion() {}

    static boolean enabled(ServerLevel level) {
        var server = level.getServer();
        return server.isSingleplayer() && !server.isPublished()
                && level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING);
    }

    static boolean threatened(ServerLevel level, BlockPos center) {
        return !level.getEntitiesOfClass(Mob.class, new AABB(center).inflate(16, 6, 16),
                mob -> mob instanceof Enemy && mob.isAlive() && !mob.isNoAi()).isEmpty();
    }

    // Armed villagers can have independent navigation in either hand. Yield without changing gear.
    static boolean freeForWork(Villager worker) {
        return worker.getMainHandItem().isEmpty() && worker.getOffhandItem().isEmpty()
                && !worker.isUsingItem() && worker.getTarget() == null;
    }

    static void discover(ServerLevel level, SettlementData data) {
        if (level.getGameTime() % 200 >= 20) return;
        if (level.getServer().getPlayerList().getPlayers().stream()
                .noneMatch(player -> player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL)) return;
        // Include already ticking villages even when the player is elsewhere. Never load terrain to find people.
        for (var entity : level.getAllEntities()) {
            if (!(entity instanceof Villager v) || v.getPersistentData().hasUUID(CampRecovery.ORIGIN)) continue;
            var pos = v.blockPosition();
            if (v.getType() != EntityType.VILLAGER || v.isBaby() || v.isNoAi()
                    || !freeForWork(v) || v.isPassenger() || v.isInWall() || v.hasCustomName() || v.getVillagerXp() != 0
                    || v.getVillagerData().getProfession() != VillagerProfession.NONE
                    || !level.isPositionEntityTicking(pos)
                    || level.players().stream().anyMatch(player -> v.distanceToSqr(player) < 32 * 32)
                    || SettlementData.resolve(v).isPresent() || !level.getBlockState(pos.below()).is(Blocks.GRASS_BLOCK)
                    || !LocalResponders.safe(level, v) || threatened(level, pos)) continue;
            boolean near = false;
            for (var site : data.settlements()) {
                double distance = Math.hypot(site.x() - pos.getX(), site.z() - pos.getZ());
                if (distance < 64) near = true;
                if (distance < 16 && data.joinCamp(site, v.getUUID(), level.getGameTime())) {
                    v.setPersistenceRequired();
                    return;
                }
            }
            if (near || data.origins.nearby(pos.getX(), pos.getZ(), 64) != null) continue;
            if (data.foundIndependent(v.getUUID(), pos.getX(), pos.getZ(), level.getGameTime())) {
                var site = data.civilianHome(v.getUUID());
                data.camps.put(site, CampStock.EMPTY.survey(survey(level, site, v), level.getGameTime()));
                v.setPersistenceRequired();
                return;
            }
        }
    }

    static int survey(ServerLevel level, Settlement site, Villager worker) {
        var center = new BlockPos(site.x(), worker.getBlockY(), site.z());
        if (threatened(level, worker.blockPosition()) || threatened(level, center)) return CampStock.DANGER;
        if (worker.isPassenger() || !level.isPositionEntityTicking(center)) return CampStock.UNSAFE;
        int sources = 0;
        // Sample a bounded patch. Unknown chunks never provide resources.
        for (int dx = -8; dx <= 8; dx += 2) for (int dz = -8; dz <= 8; dz += 2) {
            var column = center.offset(dx, 0, dz);
            if (!level.hasChunkAt(column)) continue;
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column.getX(), column.getZ()) - 1;
            if (Math.abs(y - center.getY()) > 9) continue;
            var surface = column.atY(y);
            var block = level.getBlockState(surface);
            var plants = level.getBlockState(surface.above());
            if (block.getFluidState().is(FluidTags.WATER)) sources |= CampStock.Good.WATER.bit;
            if (block.is(BlockTags.SAND)) sources |= CampStock.Good.SAND.bit;
            if (block.is(Blocks.CLAY) || block.is(Blocks.MUD)) sources |= CampStock.Good.CLAY.bit;
            if (plants.is(BlockTags.FLOWERS) || plants.is(Blocks.FERN)) sources |= CampStock.Good.HERBS.bit;
            if (plants.is(Blocks.SHORT_GRASS) || plants.is(Blocks.TALL_GRASS)) {
                sources |= CampStock.Good.SEEDS.bit | CampStock.Good.FIBER.bit;
            }
            if (plants.is(Blocks.SUGAR_CANE)) sources |= CampStock.Good.FIBER.bit;
            if (block.is(Blocks.GRASS_BLOCK) || block.is(Blocks.PODZOL)) sources |= CampStock.Good.FOOD.bit;
            if (block.is(Blocks.GRAVEL) || block.is(Blocks.STONE) || block.is(Blocks.ANDESITE)
                    || block.is(Blocks.COARSE_DIRT) || block.is(Blocks.DIRT_PATH)) sources |= CampStock.Good.STONE.bit;
            if (dx % 4 == 0 && dz % 4 == 0) {
                for (int depth = 0; depth <= 6; depth++) {
                    var ground = level.getBlockState(surface.below(depth));
                    if (ground.is(Blocks.STONE)) sources |= CampStock.Good.STONE.bit;
                    if (ground.is(Blocks.CLAY)) sources |= CampStock.Good.CLAY.bit;
                    if (ground.is(BlockTags.COAL_ORES)) sources |= CampStock.Good.FUEL.bit;
                    if (ground.is(BlockTags.IRON_ORES) || ground.is(BlockTags.COPPER_ORES)) {
                        sources |= CampStock.Good.METAL.bit;
                    }
                }
            }
            int canopy = level.getHeight(Heightmap.Types.MOTION_BLOCKING, column.getX(), column.getZ()) - 1;
            if (canopy > y && level.getBlockState(column.atY(canopy)).is(BlockTags.LEAVES)) {
                sources |= CampStock.Good.TIMBER.bit | CampStock.Good.FUEL.bit;
            }
        }
        return sources;
    }

    static void plan(ServerLevel level, SettlementData data, Settlement site, Villager worker) {
        var stock = data.camps.get(site);
        var kit = data.camps.workshop.first(site);
        if (!freeForWork(worker) || (kit == null && !stock.ready()) || !stock.safe(level.getGameTime())
                || !site.queue().isEmpty()
                || !data.canWorkAway(worker.getUUID()) || !EventHooks.canEntityGrief(level, worker)) return;
        var center = new BlockPos(site.x(), worker.getBlockY(), site.z());
        if (!level.isPositionEntityTicking(center) || !level.isEmptyBlock(center)
                || !level.getBlockState(center.below()).isFaceSturdy(level, center.below(), Direction.UP)) return;
        var plan = kit == null ? stock.plan() : kit.plan();
        int rings = stock.growth().radius() / 12;
        long turn = level.getGameTime() / Ration.INTERVAL;
        // Probe only a few loaded plots per turn. Rotate the search as the camp grows.
        for (int n = 0; n < 12; n++) {
            long index = turn * 11 + n;
            int ring = 1 + (int) (index % rings);
            var pos = plot(center, plan, ring, index / rings);
            if (!level.isPositionEntityTicking(pos) || threatened(level, pos)) continue;
            if (level.players().stream().anyMatch(p -> pos.closerToCenterThan(p.position(), 12))
                    || data.settlements().stream().anyMatch(s -> !s.id().equals(site.id())
                    && Math.hypot(s.x() - pos.getX(), s.z() - pos.getZ()) < 24)) continue;
            if (!clear(level, pos, plan)) continue;
            var order = new Construction.Order(kit == null ? UUID.randomUUID() : kit.id(),
                    plan, pos.getX(), pos.getY(), pos.getZ());
            if (data.expand(site, order, center.getY(), level.getGameTime())) return;
        }
    }

    static BlockPos plot(BlockPos center, Construction.Plan plan, int ring, long index) {
        int span = ring * 8;
        if (plan == Construction.Plan.GATE_V1 || plan == Construction.Plan.WALL_V1) {
            // Reserve the north approach for an entrance and adjoining wall sections.
            int slots = (span - 2) / 5;
            boolean gate = plan == Construction.Plan.GATE_V1;
            int slot = gate ? 4 * (int) (index % (slots / 4 + 1)) : 1 + (int) (index % slots);
            if (!gate && slot % 4 == 0) slot--;
            int sign = index / (gate ? slots / 4 + 1 : slots) % 2 == 0 ? 1 : -1;
            return center.offset(sign * 5 * slot, 0, -span);
        }
        int i = (int) (index % (6 * ring - 1));
        if (i < 2 * ring) return center.offset(span, 0, -span + 8 * (i + 1));
        if (i < 4 * ring) return center.offset(span - 8 * (i - 2 * ring + 1), 0, span);
        return center.offset(-span, 0, span - 8 * (i - 4 * ring + 1));
    }

    static boolean clear(ServerLevel level, BlockPos center, Construction.Plan plan) {
        // Leave an empty margin around each site. Never flatten terrain or clear vegetation.
        int half = plan.width / 2;
        boolean segment = plan == Construction.Plan.GATE_V1 || plan == Construction.Plan.WALL_V1;
        int across = half + (segment ? 0 : 1);
        int along = plan.depth / 2 + 1;
        for (int x = -across; x <= across; x++) for (int z = -along; z <= along; z++) {
            var pos = center.offset(x, 0, z);
            if (!level.isPositionEntityTicking(pos) || !level.getWorldBorder().isWithinBounds(pos)
                    || !level.getBlockState(pos.below()).is(Blocks.GRASS_BLOCK) || !level.canSeeSky(pos)) return false;
            for (int dy = 0; dy <= plan.height; dy++) {
                var cell = pos.above(dy);
                if (level.isOutsideBuildHeight(cell)) return false;
                if (dy == 0 && (Math.abs(x) > half || Math.abs(z) > plan.depth / 2)
                        && level.getBlockState(cell).is(Blocks.SHORT_GRASS)) continue;
                if (!level.isEmptyBlock(cell)) return false;
            }
        }
        return true;
    }

    static boolean canBuild(ServerLevel level, SettlementData data, Settlement site, Villager worker, BlockPos pos) {
        return enabled(level) && data.canWorkAway(worker.getUUID()) && data.camps.get(site).safe(level.getGameTime())
                && level.isPositionEntityTicking(pos) && level.isPositionEntityTicking(worker.blockPosition())
                && !worker.isInWall() && !threatened(level, pos) && EventHooks.canEntityGrief(level, worker);
    }

    static boolean place(ServerLevel level, Villager worker, BlockPos pos, Construction.Cell cell) {
        if (!level.getEntities((Entity) null, new AABB(pos)).isEmpty()) return false;
        var snapshot = BlockSnapshot.create(level.dimension(), level, pos);
        var block = ConstructionCommands.block(cell);
        if (!block.defaultBlockState().canSurvive(level, pos)) return false;
        if (!level.setBlockAndUpdate(pos, block.defaultBlockState())) return false;
        if (EventHooks.onBlockPlace(worker, snapshot, Direction.UP)) {
            if (level.getBlockState(pos).is(block)) snapshot.restore();
            return false;
        }
        return level.getBlockState(pos).is(block);
    }
}
