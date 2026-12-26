package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Properties;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** The fixture chooses two starting positions and causes one wound. Only the client handles supplies. */
final class VillageJourney {
    private enum Step { JOIN, REQUEST, LOOT, WATCH, ATTACK, DRESSING, DOSE }
    private Husk attacker;
    private int deadline;
    private int infectedAt;
    private int pausedAt;
    private Step step = Step.JOIN;
    private int joinTicks;

    boolean prepare(ServerLevel level, BlockPos bell, BlockPos chest, Properties snapshot) {
        var players = level.players();
        require(++joinTicks <= 1800, "client timeout at " + step);
        if (players.isEmpty()) {
            require(step == Step.JOIN, "disconnect at " + step);
            return false;
        }
        var player = players.getFirst();
        require(player.isAlive() && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && !player.createCommandSourceStack().hasPermission(2) && Infection.enabled(),
                "expected non-operator Survival with infection on");
        var bandage = Afterfall.BANDAGE.get();
        switch (step) {
            case JOIN -> {
                if (player.tickCount < 100) return false;
                require(player.getInventory().isEmpty(), "expected fresh player");
                snapshot.setProperty("player", player.getStringUUID());
                face(player, bell);
                step = Step.REQUEST;
            }
            case REQUEST -> {
                if (player.getInventory().countItem(Afterfall.SUPPRESSANT.get()) == 0) return false;
                var district = District.at(bell.getX(), bell.getZ());
                require(player.getMainHandItem().is(bandage) && player.getInventory().countItem(bandage) == 1
                        && player.getInventory().countItem(Afterfall.SUPPRESSANT.get()) == 1
                        && RegionalOutbreak.get(level).remaining(level.getSeed(), district, DistrictService.HOSPITAL) == 0,
                        "expected a bandage and a suppressant from two hospital orders");
                require(level.getBlockEntity(chest) instanceof ChestBlockEntity box && box.getLootTable() != null,
                        "expected unopened house chest");
                face(player, chest);
                step = Step.LOOT;
            }
            case LOOT -> {
                if (player.containerMenu != player.inventoryMenu
                        || !(level.getBlockEntity(chest) instanceof ChestBlockEntity box) || box.getLootTable() != null) return false;
                require(box.isEmpty(), "client left items in the chest");
                String items = cargo(player, 1);
                require(!items.equals("{}"), "no natural supplies collected");
                snapshot.setProperty("items", items);
                LogUtils.getLogger().info("AF_ROUTE hospital=0, bandage=1 dose=1 scavenged={} chest={}", items, chest);
                step = Step.WATCH;
                return true;
            }
            default -> throw new IllegalStateException("AF_ROUTE repeated collection");
        }
        return false;
    }

    void dawn(ServerPlayer player, long day) {
        int active = Infection.remaining(player);
        int reserve = Infection.reserve(player);
        if (day <= 5) {
            require(active == 0 && reserve == 0, "infection before contact");
        } else {
            // A hit may land either side of the player's once-per-second update.
            int elapsed = player.tickCount / 20 - infectedAt / 20;
            int expected = Infection.ONSET - elapsed + (day > 7 ? Infection.DOSE : 0);
            require(active > 0 && Math.abs(active + reserve - expected) <= 1, "incorrect time on day " + day);
            if (day == 8) require(reserve > 0 && active == pausedAt, "dose failed to pause progression");
            else require(reserve == 0, "unexpected suppression on day " + day);
            if (day == 9) require(active < pausedAt, "infection did not resume");
        }
        if (day == 5) {
            attacker = threat(player);
            deadline = player.tickCount + 60;
            step = Step.ATTACK;
        } else if (day == 7) {
            deadline = player.tickCount + 300;
            step = Step.DOSE;
        }
        LogUtils.getLogger().info("AF_COURSE day={} infection={} reserve={} next={}", day, active, reserve, step);
    }

    // Script the initial grab for a reproducible bite. Leave the actual damaging hit to melee AI.
    private Husk threat(ServerPlayer player) {
        var level = player.serverLevel();
        var mob = EntityType.HUSK.create(level);
        for (var pos : BlockPos.withinManhattan(player.blockPosition(), 1, 0, 1)) {
            if (pos.equals(player.blockPosition())) continue;
            mob.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            if (!level.noCollision(mob) || !mob.hasLineOfSight(player)
                    || level.getBlockState(pos.below()).getCollisionShape(level, pos.below()).isEmpty()) continue;
            require(level.addFreshEntity(mob), "husk spawn failed");
            mob.setTarget(player);
            Infection.grab(player, mob, level.getGameTime());
            LogUtils.getLogger().info("AF_COURSE live husk={} player={}", pos, player.blockPosition());
            return mob;
        }
        throw new IllegalStateException("AF_COURSE no room for a visible attacker at " + player.blockPosition());
    }

    void awaitAction(ServerPlayer player, long now, Properties snapshot) {
        if (step == Step.WATCH) return;
        require(player.tickCount <= deadline, "timed out at " + step);
        switch (step) {
            case ATTACK -> {
                if (Wounds.remaining(player) == 0) return;
                require(Infection.remaining(player) >= Infection.ONSET - 1, "bite did not infect");
                infectedAt = player.tickCount;
                attacker.discard();
                attacker = null;
                step = Step.DRESSING;
                deadline = player.tickCount + 300;
            }
            case DRESSING -> {
                if (Wounds.remaining(player) > 0) return;
                require(player.getCooldowns().isOnCooldown(Afterfall.BANDAGE.get()) && Infection.remaining(player) > 0
                        && Infection.reserve(player) == 0, "bandage did not treat bleeding independently");
                checkPlayer(player, snapshot, 6);
                LogUtils.getLogger().info("AF_COURSE dressing applied, infection={}", Infection.remaining(player));
                resume(player, 144040, now);
            }
            case DOSE -> {
                if (Infection.reserve(player) == 0) return;
                pausedAt = Infection.remaining(player);
                require(Infection.reserve(player) >= Infection.DOSE - 1 && pausedAt > 0 && pausedAt < Infection.ONSET,
                        "dose reset or cured infection");
                checkPlayer(player, snapshot, 8);
                LogUtils.getLogger().info("AF_COURSE dose taken, infection={} reserve={}", pausedAt, Infection.reserve(player));
                resume(player, 192040, now);
            }
            default -> throw new IllegalStateException("AF_ROUTE unexpected step " + step);
        }
    }

    private void resume(ServerPlayer player, int until, long now) {
        step = Step.WATCH;
        player.serverLevel().getServer().tickRateManager().requestGameToSprint(until - (int) now);
    }

    static void checkPlayer(ServerPlayer player, Properties snapshot, long day) {
        require(player.getStringUUID().equals(snapshot.getProperty("player")) && player.isAlive() && player.getHealth() > 0
                && player.getFoodData().getFoodLevel() > 0 && Wounds.remaining(player) == 0
                && cargo(player, day).equals(snapshot.getProperty("items")), "lost character or inventory");
    }

    // Subtract exactly the unspent orders from the comparison, keeping any matching natural loot.
    private static String cargo(ServerPlayer player, long day) {
        var counts = new TreeMap<String, Integer>();
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (!stack.isEmpty()) counts.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),
                    stack.getCount(), Integer::sum);
        }
        if (day <= 5) excludeOrder(counts, Afterfall.BANDAGE.get());
        if (day <= 7) excludeOrder(counts, Afterfall.SUPPRESSANT.get());
        return counts.toString();
    }

    private static void excludeOrder(TreeMap<String, Integer> counts, Item item) {
        var key = BuiltInRegistries.ITEM.getKey(item).toString();
        require(counts.containsKey(key), "missing order " + key);
        counts.computeIfPresent(key, (unused, count) -> count == 1 ? null : count - 1);
    }

    // Find standing room and a visible face in the generated village without altering terrain.
    private static void face(ServerPlayer player, BlockPos target) {
        var level = player.serverLevel();
        Vec3 center = Vec3.atCenterOf(target);
        for (var feet : BlockPos.withinManhattan(target, 3, 2, 3)) {
            if (feet.getX() == target.getX() && feet.getZ() == target.getZ()) continue;
            var ground = feet.below();
            var floor = level.getBlockState(ground);
            if (!floor.is(Blocks.DIRT_PATH) && !floor.isFaceSturdy(level, ground, Direction.UP)) continue;
            if (!level.getFluidState(feet).isEmpty()
                    || !level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
                    || !level.isEmptyBlock(feet.above())) continue;
            Vec3 position = Vec3.atBottomCenterOf(feet);
            Vec3 eyes = position.add(0, player.getEyeHeight(), 0);
            Vec3 delta = center.subtract(eyes);
            if (delta.lengthSqr() > 15 || !level.noCollision(player,
                    player.getBoundingBox().move(position.subtract(player.position())))) continue;
            var hit = level.clip(new ClipContext(eyes, center, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(target)) continue;
            float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
            float pitch = (float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance()));
            player.connection.teleport(position.x, position.y, position.z, yaw, pitch);
            LogUtils.getLogger().info("AF_ROUTE standing={} facing={}", feet, target);
            return;
        }
        throw new IllegalStateException("AF_ROUTE no clear standing room near " + target);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("AF_ROUTE " + message);
    }
}
