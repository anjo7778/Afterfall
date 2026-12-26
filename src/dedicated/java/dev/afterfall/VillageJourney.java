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
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** The fixture chooses two starting positions and causes one wound. Only the client handles supplies. */
final class VillageJourney {
    private enum Step { JOIN, REQUEST, TREAT, LOOT, WATCH }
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
                && !player.createCommandSourceStack().hasPermission(2) && !Infection.enabled(),
                "expected non-operator Survival with infection off");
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
                if (!player.getMainHandItem().is(bandage)) return false;
                var district = District.at(bell.getX(), bell.getZ());
                require(player.getInventory().countItem(bandage) == 1
                        && RegionalOutbreak.get(level).remaining(level.getSeed(), district, DistrictService.HOSPITAL) == 1,
                        "expected one hospital order");
                var zombie = EntityType.ZOMBIE.create(level);
                zombie.moveTo(player.getX(), player.getY(), player.getZ() + 1);
                require(player.hurt(level.damageSources().mobAttack(zombie), 4) && Wounds.remaining(player) > 0,
                        "controlled zombie hit did not open wound");
                step = Step.TREAT;
            }
            case TREAT -> {
                if (Wounds.remaining(player) > 0) return false;
                require(player.getCooldowns().isOnCooldown(bandage) && player.getInventory().isEmpty(),
                        "bleeding ended without consuming the bandage");
                require(level.getBlockEntity(chest) instanceof ChestBlockEntity box && box.getLootTable() != null,
                        "expected unopened house chest");
                face(player, chest);
                step = Step.LOOT;
            }
            case LOOT -> {
                if (player.containerMenu != player.inventoryMenu || player.getInventory().isEmpty()) return false;
                require(level.getBlockEntity(chest) instanceof ChestBlockEntity box && box.getLootTable() == null && box.isEmpty(),
                        "client left items in the chest");
                String items = inventory(player);
                snapshot.setProperty("items", items);
                LogUtils.getLogger().info("AF_ROUTE treated, hospital=1, scavenged={} chest={}", items, chest);
                step = Step.WATCH;
                return true;
            }
            case WATCH -> throw new IllegalStateException("AF_ROUTE repeated collection");
        }
        return false;
    }

    static void checkPlayer(ServerPlayer player, Properties snapshot) {
        require(player.getStringUUID().equals(snapshot.getProperty("player")) && player.isAlive() && player.getHealth() > 0
                && player.getFoodData().getFoodLevel() > 0 && Wounds.remaining(player) == 0
                && inventory(player).equals(snapshot.getProperty("items")), "lost character or inventory");
    }

    private static String inventory(ServerPlayer player) {
        var counts = new TreeMap<String, Integer>();
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (!stack.isEmpty()) counts.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),
                    stack.getCount(), Integer::sum);
        }
        return counts.toString();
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
