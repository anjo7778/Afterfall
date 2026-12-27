package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.pathfinder.Path;
import net.neoforged.neoforge.event.VanillaGameEvent;

/** Continue the two-husk retreat behind an intact obstruction in the disposable flat world. */
final class ClientCover {
    private enum Leg { WAIT, NORTH, WEST, SOUTH, HOLD }
    private final BlockPos wall;
    private final BlockPos chest;
    private int holding;
    private boolean requested;
    private int closeTick = -1;
    private int afterSound;
    private volatile boolean openChest;
    private final Track first;
    private final Track second;
    private final int start;
    private volatile Leg leg = Leg.WAIT;

    ClientCover(ServerPlayer player, Zombie north, Zombie south) {
        start = player.tickCount;
        first = new Track(north);
        second = new Track(south);
        wall = player.blockPosition().west(4);
        chest = wall.west(6);
        var level = player.serverLevel();
        require(level.isEmptyBlock(chest), "occupied chest site");
        level.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
        for (var pos : BlockPos.betweenClosed(wall.north(2), wall.south(2).above(2))) {
            require(level.isEmptyBlock(pos), "occupied wall site");
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        }
    }

    void input(Minecraft client) {
        if (client.player == null) return;
        if (openChest) {
            client.options.keyUp.setDown(false);
            if (client.player.containerMenu instanceof ChestMenu) {
                client.options.keyUse.setDown(false);
                client.player.closeContainer();
                openChest = false;
            } else if (client.screen == null) {
                client.player.lookAt(EntityAnchorArgument.Anchor.EYES, chest.getCenter());
                client.options.keyUse.setDown(true);
            }
            return;
        }
        var motion = leg;
        var direction = switch (motion) {
            case NORTH -> Direction.NORTH;
            case WEST -> Direction.WEST;
            case SOUTH -> Direction.SOUTH;
            default -> Direction.EAST;
        };
        client.player.setYRot(direction.toYRot());
        client.player.setXRot(0);
        client.options.keyUp.setDown(motion != Leg.WAIT && motion != Leg.HOLD);
    }

    void sound(VanillaGameEvent event) {
        if (!event.getVanillaEvent().equals(GameEvent.CONTAINER_CLOSE)
                || !(event.getCause() instanceof ServerPlayer player)
                || !BlockPos.containing(event.getEventPosition()).equals(chest)) return;
        require(closeTick < 0 && holding >= 100, "unexpected chest sound");
        closeTick = player.tickCount;
        first.beforeNoise();
        second.beforeNoise();
        LogUtils.getLogger().info("AF_COVER close hold={} quietArrivals={}", holding,
                (first.arrived ? 1 : 0) + (second.arrived ? 1 : 0));
    }

    boolean check(ServerPlayer player) {
        int elapsed = player.tickCount - start;
        require(elapsed < 520 && player.isAlive() && Wounds.remaining(player) == 0,
                "timeout or wound at " + leg + " after " + elapsed);
        if (elapsed % 50 == 0) LogUtils.getLogger().info("AF_COVER leg={} ticks={} player={} wall={} first={} second={}",
                leg, elapsed, player.position(), wall, first.mob.position(), second.mob.position());
        // Let both close before entering cover. Never set their target, velocity or path.
        switch (leg) {
            case WAIT -> {
                if (first.mob.distanceTo(player) <= 9 && second.mob.distanceTo(player) <= 9) leg = Leg.NORTH;
            }
            case NORTH -> {
                if (player.getZ() <= wall.getZ() - 3.1) leg = Leg.WEST;
            }
            case WEST -> {
                if (player.getX() <= wall.getX() - 3.25) leg = Leg.SOUTH;
            }
            case SOUTH -> {
                if (player.getZ() >= wall.getZ() + 0.25) leg = Leg.HOLD;
            }
            case HOLD -> {}
        }
        first.sample(player);
        second.sample(player);
        // Vanilla can lose a hidden target and abandon a route. Try a single real noise
        // after five seconds at rest, keeping the silent and post-noise outcomes distinct.
        if (leg == Leg.HOLD && ++holding == 100 && (!first.arrived || !second.arrived)) {
            requested = true;
            openChest = true;
        }
        if (requested && closeTick < 0) {
            require(holding < 150, "no chest-close event");
            return false;
        }
        if (!first.arrived || !second.arrived) return false;
        var level = player.serverLevel();
        for (var pos : BlockPos.betweenClosed(wall.north(2), wall.south(2).above(2))) {
            require(level.getBlockState(pos).is(Blocks.STONE), "wall changed");
        }
        // The next independent approach needs the original clear ground.
        for (var pos : BlockPos.betweenClosed(wall.north(2), wall.south(2).above(2))) {
            level.removeBlock(pos, false);
        }
        level.removeBlock(chest, false);
        LogUtils.getLogger().info("AF_COVER PASS arrivals=2 hiddenTicks={},{} targetGaps={},{} ticks={} closes={} afterSound={} chestPaths={}",
                first.longest, second.longest, first.gaps, second.gaps, elapsed, closeTick < 0 ? 0 : 1,
                afterSound, (first.toChest ? 1 : 0) + (second.toChest ? 1 : 0));
        return true;
    }

    private final class Track {
        private final Zombie mob;
        private int hidden;
        private int longest;
        private int gaps;
        private boolean rounded;
        private boolean arrived;
        private boolean toChest;
        private boolean untargeted;
        private Path priorPath;

        private Track(Zombie mob) {
            this.mob = mob;
        }

        private void beforeNoise() {
            if (arrived) return;
            untargeted = mob.getTarget() == null;
            priorPath = mob.getNavigation().getPath();
        }

        private void sample(ServerPlayer player) {
            if (arrived) return;
            require(mob.isAlive(), "pursuer died");
            boolean visible = mob.hasLineOfSight(player);
            if (leg == Leg.WAIT) require(visible && mob.getTarget() == player, "lost contact before cover");
            if (closeTick >= 0 && !toChest && player.tickCount - closeTick <= 1) {
                var nav = mob.getNavigation();
                // Ground navigation can route to the free block immediately above a solid goal.
                var goal = nav.getTargetPos();
                toChest = untargeted && !nav.isDone() && nav.getPath() != priorPath
                        && (chest.equals(goal) || chest.above().equals(goal));
                LogUtils.getLogger().info("AF_COVER route untargeted={} newPath={} chest={} actual={} matched={}",
                        untargeted, nav.getPath() != priorPath, chest, goal, toChest);
            }
            if (mob.getTarget() != player) gaps++;
            hidden = visible ? 0 : hidden + 1;
            longest = Math.max(longest, hidden);
            if (mob.getX() >= wall.getX() && mob.getX() < wall.getX() + 1) {
                require(mob.getZ() < wall.getZ() - 2 || mob.getZ() >= wall.getZ() + 3, "crossed wall");
                rounded = true;
            }
            if (leg == Leg.HOLD && rounded && mob.getX() < wall.getX() && mob.distanceTo(player) <= 5
                    && mob.getTarget() == player && visible) {
                require(longest >= 10, "insufficient time behind cover: " + longest);
                if (closeTick >= 0) afterSound++;
                arrived = true;
                mob.discard();
            }
        }
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_COVER " + reason);
    }
}
