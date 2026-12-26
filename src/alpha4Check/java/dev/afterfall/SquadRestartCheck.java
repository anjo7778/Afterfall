package dev.afterfall;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.util.FakePlayer;

/** Flat-world movement, combat and ownership checks using the registered server commands. */
final class SquadRestartCheck {
    private static final UUID OWNER = new UUID(42, 0);
    private final BlockPos bell;
    private FakePlayer leader;
    private Husk threat;
    private int elapsed;
    private int following;
    private boolean redirected;

    SquadRestartCheck(BlockPos bell) {
        this.bell = bell;
    }

    private FakePlayer actor(ServerLevel level, UUID id) {
        var player = new FakePlayer(level, new GameProfile(id, "OrderTest"));
        player.moveTo(bell.south(7), 0, 0);
        return player;
    }

    private static int command(FakePlayer player, String mode) {
        try {
            var dispatcher = player.serverLevel().getServer().getCommands().getDispatcher();
            return dispatcher.execute("afterfall squad " + mode, player.createCommandSourceStack());
        } catch (CommandSyntaxException error) {
            throw new IllegalStateException("AF4 command " + mode, error);
        }
    }

    private List<Responder> guards(ServerLevel level) {
        var team = level.getEntitiesOfClass(Responder.class, new AABB(bell).inflate(12));
        var guards = team.stream().filter(s -> s.role.defenseRange > 0).toList();
        require(team.size() == 4 && guards.size() == 2, "team size");
        for (var other : team) {
            if (!guards.contains(other)) require(other.order() == null, "ordered reserved personnel");
        }
        return guards;
    }

    boolean ready(ServerLevel level, int pass) {
        if (pass != 1) {
            check(level, SquadOrder.Mode.FOLLOW);
            if (pass == 2) {
                require(SquadOrder.issue(actor(level, OWNER), SquadOrder.Mode.HOLD) == 0, "disabled orders");
            } else {
                require(command(actor(level, OWNER), "defend") == 2, "defend before unload");
            }
            return true;
        }

        var guards = guards(level);
        if (++elapsed == 1) {
            leader = actor(level, OWNER);
            level.addNewPlayer(leader);
            require(command(actor(level, new UUID(42, 99)), "follow") == 0, "rival");
            var distant = actor(level, OWNER);
            distant.moveTo(bell.south(24), 0, 0);
            require(command(distant, "defend") == 0, "distance");
            require(command(leader, "hold") == 2, "hold");
            check(level, SquadOrder.Mode.HOLD);
            threat = new Husk(EntityType.HUSK, level);
            threat.setNoAi(true);
            threat.moveTo(bell.south(2), 0, 0);
            require(level.addFreshEntity(threat), "husk");
        }
        if (elapsed <= 45) {
            require(guards.stream().allMatch(g -> g.getTarget() == null
                    && g.order().anchor().closerToCenterThan(g.position(), 1.25)), "hold moved or attacked");
            require(threat.getHealth() == threat.getMaxHealth(), "hold hurt husk");
            return false;
        }
        if (elapsed == 46) {
            require(guards.stream().allMatch(Responder::alerted), "rescue warning missing");
            require(command(leader, "defend") == 2, "defend during alert");
            require(command(actor(level, new UUID(42, 99)), "hold") == 0, "rival changed order");
            check(level, SquadOrder.Mode.DEFEND);
        }
        if (following == 0) {
            require(elapsed < 245, "no melee hit");
            if (threat.getHealth() == threat.getMaxHealth()) return false;
            LogUtils.getLogger().info("AF4 defend hit at tick {} health={}", elapsed, threat.getHealth());
            threat.discard();
            require(command(leader, "follow") == 2, "follow");
            following = elapsed;
        }
        require(elapsed - following < 200, "follow timeout");
        if (guards.stream().anyMatch(g -> g.distanceToSqr(leader) > 9)) return false;
        require(guards.stream().allMatch(g -> g.getTarget() == null), "follow retained combat");
        if (!redirected) {
            leader.moveTo(bell.west(5), 0, 0);
            redirected = true;
            return false;
        }
        LogUtils.getLogger().info("AF4 both guards followed in {} ticks", elapsed - following);
        level.removePlayerImmediately(leader, Entity.RemovalReason.DISCARDED);
        return true;
    }

    void check(ServerLevel level, SquadOrder.Mode expected) {
        for (var guard : guards(level)) {
            var order = guard.order();
            require(order != null && order.issuer().equals(OWNER) && order.mode() == expected, "lost " + expected);
        }
        LogUtils.getLogger().info("AF4 squad {} confirmed on both guards", expected);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("AF4 squad " + message);
    }
}
