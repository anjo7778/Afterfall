package dev.afterfall;

import com.mojang.logging.LogUtils;
import dev.afterfall.RoamCheck.Stage;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Observe normal spawns, actual movement and inventory on the integrated server. */
final class RoamWatch {
    private record Sample(int tick, Vec3 player, Vec3 mob, int cm) {}
    private final Map<UUID, ArrayDeque<Sample>> trails = new HashMap<>();
    private UUID id;
    private long seed;
    private BlockPos site;
    private Block block;
    private Item item;
    private int mined;
    private int picked;
    private int held;
    private int start;
    private int best;
    private int travel;
    private UUID pursuer;
    private int qualified;
    private int checkpoint;
    private int continued;
    private ListTag cargo;
    private long savedTime;
    private Vec3 savedPosition;
    private boolean reopened;

    void mined(BlockPos pos, BlockState state) {
        if (site != null || !harvestable(state)) return;
        site = pos.immutable();
        block = state.getBlock();
        item = state.is(Blocks.GRASS_BLOCK) ? Items.DIRT : block.asItem();
        LogUtils.getLogger().info("AF_ROAM break site={} block={} expected={}", site, block, item);
    }

    static boolean harvestable(BlockState state) {
        return state.is(BlockTags.LOGS) || state.is(Blocks.GRASS_BLOCK)
                || state.is(Blocks.DIRT) || state.is(Blocks.SAND);
    }

    Stage tick(ServerPlayer player, Stage stage) {
        var level = player.serverLevel();
        long time = level.getDayTime();
        if (id == null) {
            id = player.getUUID();
            seed = level.getSeed();
            LogUtils.getLogger().info("AF_ROAM start={} player={} seed={} time={}", player.position(), id, seed, time);
            if (!player.getInventory().isEmpty()) return fail(player, "supplied start");
        }
        if (!id.equals(player.getUUID()) || level.getSeed() != seed || !player.isAlive()
                || player.getFoodData().getFoodLevel() <= 0 || level.getDifficulty() != Difficulty.NORMAL
                || player.gameMode.getGameModeForPlayer() != GameType.SURVIVAL || !Infection.enabled()
                || !level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
                || OutbreakCalendar.day(time) != 1) return fail(player, "invalid survival state");
        return switch (stage) {
            case FORAGE -> forage(player, time);
            case WAIT -> {
                if (time < 13200 || level.getServer().tickRateManager().isSprinting()) yield stage;
                start = player.tickCount;
                travel = travelled(player);
                LogUtils.getLogger().info("AF_ROAM night pos={} time={} hp={} food={}", player.position(),
                        time, player.getHealth(), player.getFoodData().getFoodLevel());
                yield Stage.NIGHT;
            }
            case NIGHT -> night(player);
            case LOAD -> {
                if (!reopened) {
                    long delta = time - savedTime;
                    double shifted = player.position().distanceTo(savedPosition);
                    if (delta < 0 || delta > 40 || shifted > 2
                            || !cargo.equals(player.getInventory().save(new ListTag()))) {
                        yield fail(player, "position, time or inventory mismatch on entry");
                    }
                    LogUtils.getLogger().info("AF_ROAM rejoined clockDelta={} distance={} hp={} wounds={} infection={}",
                            delta, shifted, player.getHealth(), Wounds.remaining(player), Infection.remaining(player));
                    reopened = true;
                }
                if (player.tickCount < 100) yield stage;
                if (!retained(player) || !cargo.equals(player.getInventory().save(new ListTag()))) {
                    yield fail(player, "supply or site changed on reload");
                }
                LogUtils.getLogger().info("AF_ROAM reload verified player={} site={} item={} count={} hp={} food={} wounds={} infection={} tick={}",
                        id, site, item, held, player.getHealth(), player.getFoodData().getFoodLevel(),
                        Wounds.remaining(player), Infection.remaining(player), player.tickCount);
                yield Stage.DONE;
            }
            default -> stage;
        };
    }

    private Stage forage(ServerPlayer player, long time) {
        if (player.tickCount > 1400) return fail(player, "could not gather");
        if (site == null || !player.onGround() || player.isInWater()) return Stage.FORAGE;
        held = player.getInventory().countItem(item);
        if (held == 0) return Stage.FORAGE;
        mined = player.getStats().getValue(Stats.BLOCK_MINED.get(block));
        picked = player.getStats().getValue(Stats.ITEM_PICKED_UP.get(item));
        if (mined <= 0 || picked < held || !retained(player)) return fail(player, "unverified harvest");
        LogUtils.getLogger().info("AF_ROAM gathered item={} mined={} picked={} held={} time={} accelerated={}",
                item, mined, picked, held, time, 13200 - time);
        // Run every loaded daytime tick. Night travel, contact and reload run at normal speed.
        player.serverLevel().getServer().tickRateManager().requestGameToSprint((int) (13200 - time));
        return Stage.WAIT;
    }

    private boolean retained(ServerPlayer player) {
        return player.getInventory().countItem(item) == held
                && player.getStats().getValue(Stats.BLOCK_MINED.get(block)) == mined
                && player.getStats().getValue(Stats.ITEM_PICKED_UP.get(item)) == picked
                && player.serverLevel().isEmptyBlock(site);
    }

    private Stage night(ServerPlayer player) {
        int ticks = player.tickCount - start;
        int cm = travelled(player) - travel;
        if (ticks % 200 == 0) {
            LogUtils.getLogger().info("AF_ROAM night ticks={} pos={} cm={} window={} hp={} food={} wounds={} infection={}",
                    ticks, player.position(), cm, best, player.getHealth(), player.getFoodData().getFoodLevel(),
                    Wounds.remaining(player), Infection.remaining(player));
        }
        if (pursuer == null) track(player);
        else if (player.serverLevel().getEntity(pursuer) instanceof Zombie mob && mob.isAlive()
                && mob.getTarget() == player && mob.hasLineOfSight(player)) continued++;
        if (ticks > 3200) return fail(player, "no qualifying journey");
        // Stay in the world after the first qualifying pursuit instead of exiting on contact.
        if (pursuer == null || player.tickCount - qualified < 200 || travelled(player) - checkpoint < 2000
                || cm < 4000 || !player.onGround() || player.isInWater()) return Stage.NIGHT;
        LogUtils.getLogger().info("AF_ROAM after pursuit ticks={} cm={} additionalVisibleTargetTicks={}",
                player.tickCount - qualified, travelled(player) - checkpoint, continued);
        if (!retained(player)) return fail(player, "supply or site changed before exit");
        savedPosition = player.position();
        savedTime = player.serverLevel().getDayTime();
        cargo = player.getInventory().save(new ListTag());
        LogUtils.getLogger().info("AF_ROAM exit ticks={} cm={} pos={} inventory={} hp={} food={} wounds={} infection={}",
                ticks, cm, player.position(), cargo, player.getHealth(), player.getFoodData().getFoodLevel(),
                Wounds.remaining(player), Infection.remaining(player));
        return Stage.LEAVE;
    }

    private void track(ServerPlayer player) {
        int now = player.tickCount;
        for (var mob : player.serverLevel().getEntitiesOfClass(Zombie.class, player.getBoundingBox().inflate(48))) {
            if (mob.getType() != EntityType.ZOMBIE && mob.getType() != EntityType.HUSK
                    && mob.getType() != EntityType.ZOMBIE_VILLAGER && mob.getType() != EntityType.DROWNED) continue;
            if (mob.getSpawnType() != MobSpawnType.NATURAL || !mob.isAlive() || mob.getTarget() != player
                    || !mob.hasLineOfSight(player)) continue;
            var trail = trails.computeIfAbsent(mob.getUUID(), key -> new ArrayDeque<>());
            if (trail.isEmpty() || trail.getLast().tick() != now - 1) {
                trail.clear();
                LogUtils.getLogger().info("AF_ROAM acquired type={} id={} pos={} player={} tick={}",
                        mob.getType(), mob.getUUID(), mob.position(), player.position(), now);
            }
            trail.addLast(new Sample(now, player.position(), mob.position(), travelled(player)));
            best = Math.max(best, trail.size());
            if (trail.size() <= 40) continue;
            // Endpoints 40 ticks apart. Both must have moved along the original line of pursuit.
            Sample first = trail.removeFirst();
            Vec3 away = first.player().subtract(first.mob()).multiply(1, 0, 1).normalize();
            double retreat = player.position().subtract(first.player()).dot(away);
            double follow = mob.position().subtract(first.mob()).dot(away);
            int walked = travelled(player) - first.cm();
            if (retreat >= 5 && follow >= 3 && walked >= 300) {
                pursuer = mob.getUUID();
                qualified = now;
                checkpoint = travelled(player);
                LogUtils.getLogger().info("AF_ROAM pursuit NATURAL type={} id={} from={} to={} retreat={} follow={} walkedCm={} range={}",
                        mob.getType(), mob.getUUID(), first.tick(), now, retreat, follow, walked, mob.distanceTo(player));
                return;
            }
        }
    }

    private static int travelled(ServerPlayer player) {
        var stats = player.getStats();
        return stats.getValue(Stats.CUSTOM.get(Stats.WALK_ONE_CM))
                + stats.getValue(Stats.CUSTOM.get(Stats.SPRINT_ONE_CM));
    }

    private Stage fail(ServerPlayer player, String reason) {
        LogUtils.getLogger().warn("AF_ROAM failed reason={} tick={} pos={} window={} hp={} cargo={}", reason,
                player.tickCount, player.position(), best, player.getHealth(), player.getInventory().save(new ListTag()));
        return Stage.FAILED;
    }
}
