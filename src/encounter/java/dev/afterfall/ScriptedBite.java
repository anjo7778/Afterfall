package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Husk;

/** Disposable scenario setup only. Script one grab and leave the actual hit to melee AI. */
final class ScriptedBite {
    private ScriptedBite() {}

    static Husk begin(ServerPlayer player) {
        var level = player.serverLevel();
        var mob = EntityType.HUSK.create(level);
        // Feet can be just below a full block on a village path.
        for (var pos : BlockPos.withinManhattan(player.blockPosition(), 1, 1, 1)) {
            if (pos.getX() == player.getBlockX() && pos.getZ() == player.getBlockZ()) continue;
            mob.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            if (!level.noCollision(mob) || !mob.hasLineOfSight(player)
                    || level.getBlockState(pos.below()).getCollisionShape(level, pos.below()).isEmpty()) continue;
            if (!level.addFreshEntity(mob)) throw new IllegalStateException("AF_COURSE husk spawn failed");
            mob.setTarget(player);
            Infection.grab(player, mob, level.getGameTime());
            LogUtils.getLogger().info("AF_COURSE live husk={} player={}", pos, player.blockPosition());
            return mob;
        }
        throw new IllegalStateException("AF_COURSE no room for a visible attacker at " + player.blockPosition());
    }
}
