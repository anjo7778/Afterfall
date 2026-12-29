package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Optional integrated-world provider. Never add this listener to a build with another day spawner. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class DaylightCycle {
    private DaylightCycle() {}

    public static boolean enabled(ServerLevel world) {
        var server = world.getServer();
        return !server.isDedicatedServer() && !server.isPublished() && world == server.overworld()
                && AfterfallConfig.ALPHA1_OUTBREAK.get();
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var world = event.getServer().overworld();
        if (world.getGameTime() % 100 != 0 || !enabled(world) || !world.isDay()
                || world.getDifficulty() == Difficulty.PEACEFUL
                || !world.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)) return;
        for (var player : world.players()) {
            if (!player.isAlive() || player.isSpectator() || player.tickCount < 20
                    || !event.getServer().isSingleplayerOwner(player.getGameProfile())) continue;
            offer(world, player);
            return;
        }
    }

    // Use an explicit spawn cycle. Normal dark-surface rules and mob walk scores stay untouched.
    private static void offer(ServerLevel world, ServerPlayer player) {
        var cycle = new DaylightAdmission(world, player.getBoundingBox());
        if (!cycle.available()) return;
        var ranking = DaylightChoice.forObserver(player.blockPosition());
        var random = world.getRandom();
        double phase = random.nextDouble() * 2 * Math.PI;
        for (int i = 0; i < 12; i++) {
            // Sample around the observer instead of repeatedly testing the same blocked street corner.
            double angle = phase + i * Math.PI / 6;
            int radius = 28 + random.nextInt(18);
            var column = BlockPos.containing(player.getX() + radius * Math.cos(angle), player.getY(),
                    player.getZ() + radius * Math.sin(angle));
            if (!world.hasChunksAt(column.offset(-1, 0, -1), column.offset(1, 0, 1))) continue;
            var site = world.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
            if (!eligible(world, player, site)) continue;
            var zombie = EntityType.ZOMBIE.create(world);
            if (zombie == null) return;
            zombie.moveTo(site.getX() + 0.5, site.getY(), site.getZ() + 0.5, random.nextFloat() * 360, 0);
            if (!world.noCollision(zombie) || !zombie.checkSpawnObstruction(world)) continue;
            if (ranking == null) {
                if (cycle.admit(zombie) || !cycle.available()) return;
            } else if (ranking.consider(world, zombie)) {
                break;
            }
        }
        // One finalization at most in preference mode. A veto or late cap cannot trigger a second choice.
        if (ranking != null) ranking.finish(cycle);
    }

    private static boolean eligible(ServerLevel world, ServerPlayer player, BlockPos site) {
        var floor = site.below();
        return Math.abs(site.getY() - player.getY()) <= 12 && !site.closerToCenterThan(player.position(), 24)
                && world.getWorldBorder().isWithinBounds(site) && world.isPositionEntityTicking(site)
                && !world.isOutsideBuildHeight(site.above()) && world.canSeeSky(site)
                && world.getBrightness(LightLayer.BLOCK, site) == 0 && !world.isVillage(site)
                && world.getFluidState(site).isEmpty() && world.getFluidState(site.above()).isEmpty()
                && world.getBlockState(floor).isValidSpawn(world, floor, EntityType.ZOMBIE);
    }
}
