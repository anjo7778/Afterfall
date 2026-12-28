package dev.afterfall;

import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.VanillaGameEvent;

/** Investigate a position. Only vanilla targeting can turn an investigation into pursuit. */
final class ZombieHearing {
    private static final int GROUP_LIMIT = 8;
    private static final Map<ServerLevel, Long> nextNoise = new WeakHashMap<>();
    private static final Map<Zombie, Long> nextRoute = new WeakHashMap<>();

    private ZombieHearing() {}

    static void onNoise(VanillaGameEvent event) {
        if (event.isCanceled() || !(event.getLevel() instanceof ServerLevel level)
                || level.dimension() != Level.OVERWORLD || !AfterfallConfig.ALPHA1_OUTBREAK.get()
                || ModList.get().isLoaded("zombieawareness")) return;
        var sound = event.getVanillaEvent();
        if (sound.equals(GameEvent.EXPLODE)) {
            investigate(level, event.getEventPosition(), 36);
            return;
        }
        if (!(event.getCause() instanceof Player player) || player.isSpectator() || player.isCreative()) return;
        if (sound.equals(GameEvent.PROJECTILE_SHOOT) || sound.equals(GameEvent.BLOCK_DESTROY) || sound.equals(GameEvent.CONTAINER_CLOSE)) {
            investigate(level, event.getEventPosition(), sound.equals(GameEvent.PROJECTILE_SHOOT) ? 24 : 18);
        } else if (sound.equals(GameEvent.HIT_GROUND) && player.fallDistance > 1.5F) {
            investigate(level,event.getEventPosition(),14);
        } else if (sound.equals(GameEvent.STEP) && !player.isShiftKeyDown()) {
            investigate(level, event.getEventPosition(), player.isSprinting() ? 10 : 0);
        }
    }

    static int investigate(ServerLevel level, Vec3 point, int range) {
        long now = level.getGameTime();
        if (now < nextNoise.getOrDefault(level, 0L)) return 0;
        if (range > 0) nextNoise.put(level, now + 5);
        var group = new ArrayList<Zombie>(GROUP_LIMIT);
        level.getEntities(EntityTypeTest.forClass(Zombie.class), new AABB(point, point).inflate(Math.max(26, range)),
                mob -> eligible(mob, point, range, now), group, GROUP_LIMIT);
        int started = 0;
        for (Zombie mob : group) {
            if (mob instanceof Infected infected && infected.strain() == Strain.LISTENER) infected.hear();
            nextRoute.put(mob, now + 60);
            if (mob.getNavigation().moveTo(point.x, point.y, point.z, 1.0)) started++;
        }
        return started;
    }

    private static boolean eligible(Zombie mob, Vec3 point, int range, long now) {
        if (mob.getType() != Population.ZOMBIE.get()) return false;
        if (!mob.isAlive() || !mob.onGround() || mob.isNoAi() || mob.isPassenger() || mob.getTarget() != null
                || now < nextRoute.getOrDefault(mob, 0L)) return false;
        double distance = mob.position().distanceToSqr(point);
        if (mob instanceof Infected infected && infected.strain() == Strain.LISTENER) range = Math.max(26, range);
        if (distance<=4 || distance>range*range) return false;
        if (mob.level().isThundering()) range = range * 3 / 4;
        if (!FieldOps.clear(mob.level(),mob.getEyePosition(),point,mob)) range = range * 2 / 3;
        return distance <= range * range;
    }
}
