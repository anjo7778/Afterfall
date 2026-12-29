package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Observe actual target acquisition, selected path nodes and physical footing separately. */
@GameTestHolder(Afterfall.MOD_ID)
public final class RimNavigation {
    private static final int WIDTH = 22, SIDE = 12, DEPTH = 24;
    private static final int FIRST = 9, FAR = 14, OPEN = 140, LIMIT = 360;
    private final GameTestHelper h;
    private final ServerLevel level;
    private final Difficulty prior;
    private final BlockPos deck;
    private final List<Track> team = new ArrayList<>();
    private Villager target;
    private Vec3 anchor;
    private long start;
    private int peakTargeted, peakPursuit, peakBridge, peakRim, nodeSamples, contactTicks;
    private boolean bridged;
    private Track breach;

    private RimNavigation(GameTestHelper h) {
        this.h = h;
        level = h.getLevel();
        prior = level.getDifficulty();
        deck = h.absolutePos(BlockPos.ZERO).above(DEPTH + 2);
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "hearing", timeoutTicks = 400)
    public static void groupAtDrop(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer && h.getLevel().players().isEmpty()
                && !AfterfallConfig.ALPHA1_OUTBREAK.get(), "empty isolated world required");
        new RimNavigation(h).start();
    }

    private void start() {
        level.getServer().setDifficulty(Difficulty.NORMAL, true);
        h.assertTrue(level.getDifficulty() == Difficulty.NORMAL, "expected Normal");
        // Reuse the empty 23 x 13 test footprint. Build above the template in already loaded chunks.
        for (int x = 0; x <= WIDTH; x++) for (int z = 0; z <= SIDE; z++) {
            var cell = deck.offset(x, 0, z);
            h.assertTrue(level.hasChunkAt(cell), "unloaded footprint");
            boolean wall = x == 0 || x == WIDTH || z == 0 || z == SIDE;
            boolean pit = !wall && x >= FIRST && x < FAR;
            level.setBlockAndUpdate(cell.above(4), Blocks.STONE.defaultBlockState());
            for (int dy = 1; dy <= 3; dy++) {
                level.setBlockAndUpdate(cell.above(dy), (wall ? Blocks.STONE : Blocks.AIR).defaultBlockState());
            }
            if (pit) {
                level.setBlockAndUpdate(cell.below(DEPTH), Blocks.STONE.defaultBlockState());
                for (int d = 0; d < DEPTH; d++) level.setBlockAndUpdate(cell.below(d), Blocks.AIR.defaultBlockState());
            } else {
                level.setBlockAndUpdate(cell, Blocks.STONE.defaultBlockState());
            }
        }
        verifyGap();
        CrowdControls.run(h, deck);
        verifyGap();
        target = EntityType.VILLAGER.create(level);
        target.setNoAi(true);
        target.setSilent(true);
        target.moveTo(deck.getX() + 20.5, deck.getY() + 1, deck.getZ() + 6.5, 0, 0);
        h.assertTrue(level.addFreshEntity(target), "missing target");
        anchor = target.position();
        for (int z = 1; z < SIDE; z += 2) team.add(new Track(z));
        RimTrace.watch();
        start = level.getGameTime();
        h.runAfterDelay(1, () -> step(1));
    }

    private void verifyGap() {
        for (int x = FIRST; x < FAR; x++) for (int z = 1; z < SIDE; z++) {
            var p = deck.offset(x, 0, z);
            h.assertTrue(level.getBlockState(p.below(DEPTH)).is(Blocks.STONE), "missing bottom");
            for (int d = 0; d < DEPTH; d++) {
                h.assertTrue(level.isEmptyBlock(p.below(d)), "gap already supported");
            }
        }
    }

    private void open() {
        verifyGap();
        for (int x = FIRST; x < FAR; x++) for (int z = 1; z < SIDE; z++) {
            var p = deck.offset(x, 0, z);
            level.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
            h.assertTrue(level.getBlockState(p).is(Blocks.STONE), "missing crossing");
        }
        bridged = true;
    }

    private final class Track {
        final Zombie mob;
        final int lane;
        final RimTrace trace;
        Vec3 last;
        int age, targeted, following, near, walking, crossing, closeContact;
        boolean crossed;

        Track(int lane) {
            this.lane = lane;
            mob = EntityType.ZOMBIE.create(level);
            mob.moveTo(deck.getX() + 3.5, deck.getY() + 1, deck.getZ() + lane + 0.5, -90, 0);
            h.assertTrue(level.addFreshEntity(mob) && mob.getTarget() == null && mob.hasLineOfSight(target)
                    && !mob.isBaby() && !mob.isNoAi() && !mob.isInvulnerable(), "invalid initial actor");
            last = mob.position();
            age = mob.tickCount;
            trace = new RimTrace(mob, lane, deck, FIRST);
        }

        boolean sample(int tick) {
            trace.sample(bridged);
            double x = mob.getX() - deck.getX();
            double dy = mob.getY() - (deck.getY() + 1);
            boolean touching = team.stream().anyMatch(t -> t != this &&
                    t.mob.getBoundingBox().inflate(0.12).intersects(mob.getBoundingBox()));
            if (touching) {
                closeContact = tick;
                contactTicks++;
            }
            var path = mob.getNavigation().getPath();
            boolean chasing = mob.getTarget() == target;
            boolean walkingNow = chasing && mob.isAggressive() && path != null && !path.isDone()
                    && path.getTarget().distManhattan(target.blockPosition()) <= 1;
            if (path != null && !path.isDone()) {
                for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
                    var next = path.getNodePos(i);
                    nodeSamples++;
                    if (next.getY() != deck.getY() + 1 || !level.hasChunkAt(next)
                            || !level.getBlockState(next.below()).is(Blocks.STONE)) {
                        LogUtils.getLogger().info("AF_RIM UNSAFE_NODE tick={} lane={} pathIndex={} node={} chasing={} bridged={} x={} dy={} lastContact={}",
                                tick, lane, i, next.subtract(deck), chasing, bridged, x, dy, closeContact);
                        trace.report(true);
                        h.fail("selected path node lacks safe deck support");
                    }
                }
            }
            if (Math.abs(dy) > 0.05 || (!bridged && x >= FIRST + 0.31)) {
                LogUtils.getLogger().info("AF_RIM MOVEMENT tick={} lane={} x={} dy={} chasing={} walking={} lastContact={} bridged={}",
                        tick, lane, x, dy, chasing, walkingNow, closeContact, bridged);
                // Latch the original failure. Never open a bridge or allow success after this point.
                breach = this;
            }
            h.assertTrue(mob.tickCount == age + 1 && last.distanceTo(mob.position()) < 0.85,
                    "discontinuous movement tick=" + tick + " lane=" + lane + " age=" + mob.tickCount
                            + " prior=" + age + " delta=" + last.distanceTo(mob.position()));
            h.assertTrue(mob.isAlive()
                    && level.getEntity(mob.getUUID()) == mob && mob.getHealth() == mob.getMaxHealth()
                    && !mob.isOnFire() && !mob.isNoAi() && !mob.isPassenger(), "invalid zombie tick " + tick);
            h.assertTrue(chasing || mob.getTarget() == null, "another target");
            if (!bridged) {
                if (chasing) targeted++;
                if (walkingNow) following++;
                if (chasing && x >= FIRST - 1.5 && mob.onGround()) near++;
            } else if (walkingNow) {
                walking++;
                if (x >= FIRST && x < FAR && mob.getX() > last.x && mob.onGround()) crossing++;
                if (x >= FAR + 0.3 && crossing >= 5 && mob.onGround()) crossed = true;
            }
            last = mob.position();
            age = mob.tickCount;
            return walkingNow;
        }
    }

    private void followBreach(int tick, int elapsed) {
        h.assertTrue(level.getGameTime() == start + tick + elapsed, "clock changed during departure");
        breach.trace.follow(elapsed);
        if (elapsed >= 10 || !breach.mob.isAlive()) {
            RimTrace.clear();
            h.fail("physical departure from deck");
            return;
        }
        h.runAfterDelay(1, () -> followBreach(tick, elapsed + 1));
    }

    private void step(int tick) {
        h.assertTrue(level.getGameTime() == start + tick && target.isAlive() && target.getHealth() == target.getMaxHealth()
                && level.getEntity(target.getUUID()) == target && anchor.distanceToSqr(target.position()) < 1.0E-6,
                "time or target changed");
        int walking = 0, chasing = 0, rim = 0, across = 0;
        double closest = Double.MAX_VALUE;
        for (var t : team) {
            if (t.sample(tick)) walking++;
            if (breach != null) {
                team.forEach(actor -> actor.trace.report(actor == breach));
                breach.trace.follow(0);
                h.runAfterDelay(1, () -> followBreach(tick, 1));
                return;
            }
            if (t.mob.getTarget() == target) {
                chasing++;
                if (t.mob.getX() >= deck.getX() + FIRST - 1.5 && t.mob.onGround()) rim++;
            }
            if (t.crossed) across++;
            closest = Math.min(closest, t.mob.distanceTo(target));
        }
        if (bridged) {
            peakBridge = Math.max(peakBridge, walking);
        } else {
            peakTargeted = Math.max(peakTargeted, chasing);
            peakPursuit = Math.max(peakPursuit, walking);
            peakRim = Math.max(peakRim, rim);
        }
        if (tick == OPEN) {
            long approaching = team.stream().filter(t -> t.targeted >= 20 && t.following >= 5 && t.near >= 10).count();
            LogUtils.getLogger().info("AF_RIM CLOSED ticks={} depth={} width={} simultaneousTargets={} simultaneousPaths={} simultaneousRim={} approached={} nodeSamples={} contactTicks={}",
                    tick, DEPTH, FAR - FIRST, peakTargeted, peakPursuit, peakRim, approaching, nodeSamples, contactTicks);
            for (var t : team) {
                LogUtils.getLogger().info("AF_RIM APPROACH lane={} targeted={} path={} rim={} x={} contact={}",
                        t.lane, t.targeted, t.following, t.near, t.mob.getX() - deck.getX(), t.closeContact);
            }
            RimTrace.closestApproach();
            LogUtils.getLogger().info("AF_RIM PRESSURE guarded={} beforeCrossing=true", CrowdEdge.limited);
            h.assertTrue(CrowdEdge.limited > 0, "no edge pressure during live group trial");
            CrowdEdge.limited = 0;
            h.assertTrue(peakTargeted >= 4 && peakPursuit >= 3 && peakRim >= 3 && approaching >= 4 && nodeSamples > 0,
                    "too little independent activity at rim");
            open();
        } else if (bridged && (across == team.size() || closest <= 3.25 || tick == LIMIT)) {
            for (var t : team) {
                LogUtils.getLogger().info("AF_RIM ACTOR lane={} targeted={} path={} rim={} bridgePath={} bridgeSteps={} across={} lastContact={}",
                        t.lane, t.targeted, t.following, t.near, t.walking, t.crossing, t.crossed, t.closeContact);
            }
            LogUtils.getLogger().info("AF_RIM BRIDGE ticks={} simultaneousPaths={} across={} closest={} nodeSamples={} contactTicks={}",
                    tick - OPEN, peakBridge, across, closest, nodeSamples, contactTicks);
            h.assertTrue(across >= 3 && peakBridge >= 3, "no active group crossing");
            team.forEach(t -> t.trace.report(false));
            h.assertTrue(team.stream().filter(t -> t.trace.active()).count() >= 4, "missing movement evidence");
            h.assertTrue(CrowdEdge.limited == 0, "interference on full-width crossing");
            CrowdEdge.enabled = false;
            RimTrace.clear();
            LogUtils.getLogger().info("AF_RIM PASS tracked={} unsafeNodes=0 departures=0 hurt=0", team.size());
            team.forEach(t -> t.mob.discard());
            target.discard();
            level.getServer().setDifficulty(prior, true);
            h.succeed();
            return;
        }
        h.runAfterDelay(1, () -> step(tick + 1));
    }
}
