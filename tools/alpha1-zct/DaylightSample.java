package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.EnumMap;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.levelgen.Heightmap;

/** A controlled site sampler for DaylightAdmission, enabled only after passive observation. */
final class DaylightSample {
    private enum Skip { UNLOADED, HEIGHT, VILLAGE, LIGHT, FLUID, SUPPORT, DISTANCE, SHADE, COLLISION, VETO }
    private static final Random sites = new Random(3770);

    static Zombie tryCycle(ServerLevel world, ServerPlayer viewer) {
        var admission = new DaylightAdmission(world, viewer.getBoundingBox());
        if (!admission.available()) {
            LogUtils.getLogger().info("AF_CITY SAMPLE capped");
            return null;
        }
        var rejected = new EnumMap<Skip, Integer>(Skip.class);
        for (int attempt = 0; attempt < 12; attempt++) {
            var offset = sites.nextDouble(2 * Math.PI);
            var radius = sites.nextInt(28, 46);
            var column = viewer.blockPosition().offset((int) (radius * Math.sin(offset)), 0, (int) (radius * Math.cos(offset)));
            if (!world.hasChunkAt(column) || !world.getWorldBorder().isWithinBounds(column)) {
                rejected.merge(Skip.UNLOADED, 1, Integer::sum);
                continue;
            }
            var spot = world.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
            var reason = reject(world, viewer, spot);
            if (reason != null) {
                rejected.merge(reason, 1, Integer::sum);
                continue;
            }
            var mob = EntityType.ZOMBIE.create(world);
            if (mob == null) throw new IllegalStateException("AF_CITY missing zombie type");
            mob.moveTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, 0, 0);
            if (!world.noCollision(mob) || !mob.checkSpawnObstruction(world)) {
                rejected.merge(Skip.COLLISION, 1, Integer::sum);
            } else if (!admission.admit(mob)) {
                rejected.merge(Skip.VETO, 1, Integer::sum);
            } else {
                LogUtils.getLogger().info("AF_CITY SAMPLE accepted=true at={} sky={} id={} excluded={}",
                        spot, world.canSeeSky(mob.blockPosition()), mob.getId(), rejected);
                return mob;
            }
        }
        LogUtils.getLogger().info("AF_CITY SAMPLE accepted=false excluded={}", rejected);
        return null;
    }

    private static Skip reject(ServerLevel world, ServerPlayer viewer, BlockPos spot) {
        var floor = spot.below();
        if (Math.abs(viewer.getY() - spot.getY()) > 12) return Skip.HEIGHT;
        if (world.isVillage(spot)) return Skip.VILLAGE;
        if (world.getBrightness(LightLayer.BLOCK, spot) > 0) return Skip.LIGHT;
        if (!world.getFluidState(spot).isEmpty()) return Skip.FLUID;
        if (!world.getBlockState(floor).isValidSpawn(world, floor, EntityType.ZOMBIE)) return Skip.SUPPORT;
        if (spot.closerToCenterThan(viewer.position(), 24)) return Skip.DISTANCE;
        if (!world.canSeeSky(spot)) return Skip.SHADE;
        return null;
    }
}
