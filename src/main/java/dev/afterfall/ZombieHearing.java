package dev.afterfall;

import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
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
    private static final Map<ServerLevel, NoiseWindow> noises = new WeakHashMap<>();
    private static final Map<Zombie, Long> nextRoute = new WeakHashMap<>();

    private ZombieHearing() {}

    static void onNoise(VanillaGameEvent event) {
        if (event.isCanceled() || !(event.getLevel() instanceof ServerLevel level)
                || level.dimension() != Level.OVERWORLD || !AfterfallConfig.ALPHA1_OUTBREAK.get()
                || ModList.get().isLoaded("zombieawareness")) return;
        var sound = event.getVanillaEvent();
        if (sound.equals(GameEvent.EXPLODE)) {
            investigate(level, event.getEventPosition(), 24);
            return;
        }
        if (!(event.getCause() instanceof Player player) || player.isSpectator() || player.isCreative()) return;
        if (sound.equals(GameEvent.BLOCK_DESTROY) || sound.equals(GameEvent.CONTAINER_CLOSE)) {
            investigate(level, event.getEventPosition(), 18);
        } else if (sound.equals(GameEvent.STEP) && player.isSprinting() && !player.isShiftKeyDown()) {
            investigate(level, event.getEventPosition(), 10);
        }
    }

    static int investigate(ServerLevel level, Vec3 point, int range) {
        long now = level.getGameTime();
        if (!noises.computeIfAbsent(level, ignored -> new NoiseWindow()).admit(point, range, now)) return 0;
        var group = new ArrayList<Zombie>(GROUP_LIMIT);
        level.getEntities(EntityTypeTest.forClass(Zombie.class), new AABB(point, point).inflate(range),
                mob -> eligible(mob, point, range, now), group, GROUP_LIMIT);
        int started = 0;
        for (Zombie mob : group) {
            nextRoute.put(mob, now + 60);
            if (mob.getNavigation().moveTo(point.x, point.y, point.z, 1.0)) started++;
        }
        return started;
    }

    // HurtByTargetGoal alerts peers by setting a target directly. Its goal only clears the leader's target.
    // Don't steal live combat or rewrite target state. Let melee finish stopping navigation before rerouting.
    private static boolean busy(Zombie mob) {
        var target = mob.getTarget();
        if (target == null) return false;
        if (target.getType() != EntityType.VILLAGER || target.isAlive() || !mob.getNavigation().isDone()) return true;
        for (var goal : mob.goalSelector.getAvailableGoals()) {
            if (goal.isRunning() && goal.getGoal() instanceof MeleeAttackGoal) return true;
        }
        return false;
    }

    private static boolean eligible(Zombie mob, Vec3 point, int range, long now) {
        if (mob.getType() != EntityType.ZOMBIE && mob.getType() != EntityType.HUSK
                && mob.getType() != EntityType.ZOMBIE_VILLAGER) return false;
        if (!mob.isAlive() || !mob.onGround() || mob.isNoAi() || mob.isPassenger() || busy(mob)
                || now < nextRoute.getOrDefault(mob, 0L)) return false;
        double distance = mob.position().distanceToSqr(point);
        return distance > 4 && distance <= range * range;
    }
}
