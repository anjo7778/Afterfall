package dev.afreach;

import com.mojang.logging.LogUtils;
import dev.afterfall.AfterfallConfig;
import dev.afterfall.DaylightCycle;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.ModConfigSpec;

/** One call after ArrivalHost freezes one candidate and rechecks its street evidence. */
public final class ArrivalHandoff {
    private ArrivalHandoff() {}

    public static void locationVerified(ServerLevel level, ServerPlayer player, List<BlockPos> orderedSixFeet) {
        require(ArrivalObserver.accepting() && level.getServer().isSameThread(), "context");
        try {
            accept(level, player, orderedSixFeet);
        } catch (IllegalStateException rejected) {
            LogUtils.getLogger().error("AF_ARRIVAL REJECTED");
            throw rejected;
        }
    }

    private static void accept(ServerLevel level, ServerPlayer player, List<BlockPos> orderedSixFeet) {
        require(session(level, player) && player.tickCount >= 20, "owner or world");
        require(orderedSixFeet.size() == 6, "length");
        List<BlockPos> lane = orderedSixFeet.stream().map(BlockPos::immutable).toList();
        var start = lane.getFirst();
        int dx = lane.get(1).getX() - start.getX(), dz = lane.get(1).getZ() - start.getZ();
        require(start.getY() == player.blockPosition().getY()
                && ((dx == 1 && dz == 0) || (dx == 0 && dz == 1)), "elevation or axis");
        for (int i = 0; i < 6; i++) {
            var cell = lane.get(i);
            require(start.offset(i * dx, 0, i * dz).equals(cell), "lane order");
            // ResidentStreet uses the owner's block for its own annulus. Preserve both coordinate checks.
            long x = (long) cell.getX() - player.blockPosition().getX();
            long z = (long) cell.getZ() - player.blockPosition().getZ();
            long square = x * x + z * z;
            require(square >= 28 * 28 && square <= 45 * 45, "host ring");
        }
        int overlap = verifyLane(level, player, lane);
        // A host site proves a common start across its street pattern. Include the actual owner as well.
        var home = references(level, player.blockPosition());
        var street = references(level, start);
        var shared = home.stream().filter(street::contains).toList();
        require(!shared.isEmpty(), "no common resident city reference");
        ArrivalObserver.arm(level, player, lane, overlap, shared);
    }

    private static List<String> references(ServerLevel level, BlockPos at) {
        var chunk = level.getChunkSource().getChunkNow(at.getX() >> 4, at.getZ() >> 4);
        require(chunk != null, "resident city reference");
        var structures = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        var refs = chunk.getAllReferences().entrySet().stream()
                .filter(row -> String.valueOf(structures.getKey(row.getKey())).startsWith("zct_cities:"))
                .flatMap(row -> row.getValue().longStream().mapToObj(start -> structures.getKey(row.getKey()) + "@" + start))
                .limit(65).sorted().toList();
        require(refs.size() <= 64, "city reference bound");
        return refs;
    }

    static boolean session(ServerLevel level, ServerPlayer player) {
        var server = level.getServer();
        var rules = level.getGameRules();
        return server.isSingleplayer() && !server.isPublished() && level == server.overworld()
                && level.getSeed() == 3770L && level.getForcedChunks().isEmpty()
                && level.players().size() == 1 && level.players().getFirst() == player
                && player.serverLevel() == level && player.isAlive()
                && server.isSingleplayerOwner(player.getGameProfile())
                && player.gameMode.getGameModeForPlayer() == GameType.CREATIVE
                && level.getDifficulty() == Difficulty.NORMAL && level.isDay() && !level.isRaining()
                && rules.getBoolean(GameRules.RULE_DOMOBSPAWNING) && rules.getBoolean(GameRules.RULE_DAYLIGHT)
                && rules.getInt(GameRules.RULE_SPAWN_RADIUS) == 10
                && AfterfallConfig.SPEC.isLoaded() && DaylightCycle.enabled(level)
                && AfterfallConfig.ALPHA1_OUTBREAK.get();
    }

    // The street proof is Phase 3's. Recheck the fixed mask without looking for a replacement lane.
    static int verifyLane(ServerLevel level, ServerPlayer player, List<BlockPos> lane) {
        require(AfterfallConfig.SPEC.isLoaded() && System.getProperty("afterfall.preferReachableDaylight") == null,
                "profile");
        Object value = AfterfallConfig.SPEC.getValues().get("preferReachableDaylight");
        require(value instanceof ModConfigSpec.BooleanValue choice && choice.get(), "reachable preference");
        var spawn = level.getSharedSpawnPos();
        int overlap = 0;
        boolean opportunity = false;
        for (var feet : lane) {
            require(paved(level, feet) && level.isPositionEntityTicking(feet)
                    && level.getBrightness(LightLayer.BLOCK, feet) == 0, "street changed");
            // Match the host's three-dimensional distance gate only on the survey mask.
            var point = new Vec3(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
            require(!spawn.closerToCenterThan(point, 24.0), "shared spawn clearance");
            double dx = feet.getX() + 0.5 - player.getX(), dz = feet.getZ() + 0.5 - player.getZ();
            double square = dx * dx + dz * dz;
            if (square < 28 * 28 || square > 45 * 45) continue;
            overlap++;
            var floor = feet.below();
            if (level.hasChunksAt(feet.offset(-1, 0, -1), feet.offset(1, 0, 1))
                    && level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, feet).equals(feet)
                    && Math.abs(feet.getY() - player.getY()) <= 12 && !feet.closerToCenterThan(player.position(), 24)
                    && !level.isVillage(feet) && level.getFluidState(feet).isEmpty()
                    && level.getFluidState(feet.above()).isEmpty()
                    && level.getBlockState(floor).isValidSpawn(level, floor, EntityType.ZOMBIE)) {
                opportunity = true;
            }
        }
        require(opportunity, "no eligible overlap");
        return overlap;
    }

    static boolean paved(ServerLevel level, BlockPos feet) {
        if (!level.getWorldBorder().isWithinBounds(feet) || level.isOutsideBuildHeight(feet.below())
                || level.isOutsideBuildHeight(feet.above())
                || level.getChunkSource().getChunkNow(feet.getX() >> 4, feet.getZ() >> 4) == null) return false;
        var floor = feet.below();
        var state = level.getBlockState(floor);
        return state.is(Blocks.GRAY_CONCRETE) && state.isCollisionShapeFullBlock(level, floor)
                && level.isEmptyBlock(feet) && level.isEmptyBlock(feet.above()) && level.canSeeSky(feet);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_ARRIVAL ERROR " + reason);
    }
}
