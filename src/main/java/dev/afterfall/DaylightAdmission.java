package dev.afterfall;

import java.util.ArrayList;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.EventHooks;

/** One synchronous daytime spawn cycle. The caller selects and validates each site. */
final class DaylightAdmission {
    private static final int TOTAL = 24;
    private static final int EXPOSED = 6;
    private final ServerLevel world;
    private final AABB area;
    private boolean closed;

    DaylightAdmission(ServerLevel world, AABB observer) {
        this.world = world;
        area = observer.inflate(64, 32, 64);
    }

    boolean available() {
        return !closed && belowLimits();
    }

    private boolean belowLimits() {
        var nearby = new ArrayList<Zombie>(TOTAL);
        world.getEntities(EntityTypeTest.forClass(Zombie.class), area, Entity::isAlive, nearby, TOTAL);
        if (nearby.size() >= TOTAL) return false;
        int exposed = 0;
        for (var mob : nearby) {
            if (world.canSeeSky(mob.blockPosition()) && ++exposed >= EXPOSED) return false;
        }
        return true;
    }

    boolean admit(Zombie candidate) {
        if (!available() || candidate.level() != world || !candidate.isAlive() || candidate.isAddedToLevel()) return false;
        closed = true; // Prevent reentrant offers from initialization and join listeners.
        EventHooks.finalizeMobSpawn(candidate, world, world.getCurrentDifficultyAt(candidate.blockPosition()),
                MobSpawnType.NATURAL, null);
        // A listener may have filled the last place. Skipping initialization alone is not a spawn veto.
        if (!belowLimits()) return false;
        if (world.addFreshEntity(candidate)) return true;
        closed = false;
        return false;
    }
}
