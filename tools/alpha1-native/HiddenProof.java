package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;

/** Three witnesses of the same real break. Only the test handles chunk tickets. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class HiddenProof {
    private enum Step { START, LOAD, READY, STILL, HIDDEN, BACK, COOLDOWN, FINAL, DONE }
    private static final ChunkPos CELL = new ChunkPos(400, 400);
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_hearing_return", Comparator.comparingLong(ChunkPos::toLong));
    private static Step step = Step.START;
    private static BlockPos site, ownerStart, point;
    private static Husk old, fixed, ordinary;
    private static List<Husk> witnesses = List.of();
    private static Villager source;
    private static long start;
    private static int leaves, joins;

    private static void require(boolean ok, String why) {
        if (!ok) throw new IllegalStateException("AF_HIDDEN ERROR " + step + " " + why);
    }

    static boolean tracks(Entity mob) { return mob == fixed; }
    static boolean legacy(Entity mob) { return mob == old; }

    private static boolean owned(Husk mob) {
        return ((Investigation) mob.getNavigation()).afterfall$owns();
    }

    private static boolean movingToPoint(Husk mob) {
        var nav = mob.getNavigation();
        return !nav.isDone() && nav.getPath() != null && point.equals(nav.getPath().getTarget());
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void leave(EntityLeaveLevelEvent event) {
        if (step != Step.HIDDEN) return;
        for (var mob : witnesses) if (mob == event.getEntity()) {
            require(!mob.isRemoved() && movingToPoint(mob) && owned(mob) == (mob != ordinary),
                    "unexpected navigation before departure");
            if (mob != ordinary) require(NativeHearing.search(mob) != null, "lost search early");
            leaves++;
        }
    }

    @SubscribeEvent
    public static void join(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel) || step.ordinal() < Step.STILL.ordinal() || step == Step.DONE) return;
        for (var mob : witnesses) if (mob.getUUID().equals(event.getEntity().getUUID())) joins++;
    }

    private static Husk witness(ServerLevel level, int z) {
        var h = EntityType.HUSK.create(level);
        h.goalSelector.removeAllGoals(g -> true);
        h.targetSelector.removeAllGoals(g -> true);
        h.moveTo(site.offset(0, 0, z).getBottomCenter());
        h.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        h.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(35);
        h.setPersistenceRequired();
        require(level.addFreshEntity(h), "could not add witness");
        return h;
    }

    private static boolean ready(ServerLevel level) {
        if (!level.isPositionEntityTicking(site)) return false;
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
            if (!level.getChunkSource().hasChunk(CELL.x + x, CELL.z + z)) return false;
        }
        return true;
    }

    private static void disturb(ServerLevel level, int reports) {
        // Keep the two live controls' destination free when probing the cooldown.
        var at = reports == 2 ? point.north() : point;
        require(NativeHearing.source(source) && source.blockPosition().equals(point.south())
                && level.setBlockAndUpdate(at, Blocks.STONE.defaultBlockState())
                && level.destroyBlock(at, false, source), "villager break");
        require(NativeCheck.count(NativeHearing.Cue.BREAK) == reports, "report count");
    }

    // Use the guard return fixture's timing. Process chunk work only, never another level tick.
    private static void await(ServerLevel level, BooleanSupplier ready) {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!ready.getAsBoolean()) {
            require(System.nanoTime() - end < 0, "ticket transition timeout, leaves=" + leaves);
            if (!level.getChunkSource().pollTask()) LockSupport.parkNanos(100_000);
        }
    }

    private static void returnSame(ServerLevel level) {
        var chunks = level.getChunkSource();
        long tick = level.getGameTime();
        step = Step.HIDDEN;
        chunks.removeRegionTicket(TICKET, CELL, 0, CELL);
        await(level, () -> witnesses.stream().allMatch(h -> level.getEntity(h.getUUID()) == null));
        require(leaves == 3 && witnesses.stream().allMatch(h -> !h.isRemoved()
                && NativeHearing.search(h) == null && !owned(h)), "not temporarily hidden");
        chunks.addRegionTicket(TICKET, CELL, 4, CELL);
        await(level, () -> level.isPositionEntityTicking(site)
                && witnesses.stream().allMatch(h -> level.getEntity(h.getUUID()) == h));
        require(level.getGameTime() == tick && leaves == 3 && joins == 0 && level.getEntity(source.getUUID()) == source
                && witnesses.stream().allMatch(h -> h.isAlive() && !h.isRemoved()), "replacement or rejoin");
        require(movingToPoint(old) && movingToPoint(ordinary) && fixed.getNavigation().isDone(),
                "departure failed to isolate investigation");
        LogUtils.getLogger().info("AF_HIDDEN RETURN same=3 leaves=3 joins=0 removed=0");
        step = Step.BACK;
    }

    static boolean tick(ServerLevel level, ServerPlayer player) {
        long now = level.getGameTime();
        if (step == Step.START) {
            if (player.tickCount < 100 || !player.onGround()) return false;
            ownerStart = player.blockPosition();
            site = new BlockPos(CELL.getMinBlockX() + 8, ownerStart.getY(), CELL.getMinBlockZ() + 8);
            point = site.west(6);
            require(!level.hasChunkAt(site) && NativeHearing.source(player), "unexpected profile");
            level.getChunkSource().addRegionTicket(TICKET, CELL, 4, CELL);
            step = Step.LOAD;
            return false;
        }
        require(player.blockPosition().equals(ownerStart) && NativeHearing.owns(level) && joins == 0, "session or join");
        switch (step) {
            case LOAD -> {
                if (!ready(level)) return false;
                old = witness(level, -2);
                fixed = witness(level, 2);
                ordinary = witness(level, 0);
                witnesses = List.of(old, fixed, ordinary);
                source = EntityType.VILLAGER.create(level);
                source.moveTo(point.south().getBottomCenter());
                source.setNoAi(true);
                source.setPersistenceRequired();
                require(level.addFreshEntity(source), "source");
                step = Step.READY;
            }
            case READY -> {
                if (!witnesses.stream().allMatch(Entity::onGround)) return false;
                disturb(level, 1);
                for (var h : witnesses) require(owned(h) && movingToPoint(h) && NativeHearing.search(h).until() == now + 40,
                        "missing initial investigation");
                var nav = ordinary.getNavigation();
                var original = nav.getPath();
                require(nav.moveTo(original, 1.0) && original == nav.getPath() && !owned(ordinary), "ordinary takeover");
                start = now;
                level.getChunkSource().addRegionTicket(TICKET, CELL, 0, CELL);
                level.getChunkSource().removeRegionTicket(TICKET, CELL, 4, CELL);
                step = Step.STILL;
            }
            case STILL -> {
                if (now - start < 5) return false;
                require(!level.isPositionEntityTicking(site) && now < start + 40, "not standing still");
                returnSame(level);
            }
            case BACK -> {
                require(fixed.getNavigation().isDone() && !((Investigation) fixed.getNavigation()).afterfall$pending()
                        && NativeHearing.search(fixed) == null && NativeCheck.expiryCount() == 0
                        && movingToPoint(ordinary) && !owned(ordinary), "stale path or damaged ordinary goal");
                if (now - start < 45 || !ready(level)) return false;
                LogUtils.getLogger().info("AF_HIDDEN DEADLINE oldActive={} fixedActive={} ordinaryActive={}",
                        movingToPoint(old), movingToPoint(fixed), movingToPoint(ordinary));
                require(now - start < 60 && movingToPoint(old) && NativeHearing.search(old) == null,
                        "original defect not demonstrated inside cooldown");
                disturb(level, 2);
                LogUtils.getLogger().info("AF_HIDDEN COOLDOWN oldRestart={} fixedRestart={} ordinaryActive={}",
                        owned(old), owned(fixed), movingToPoint(ordinary));
                require(owned(old) && !owned(fixed) && !owned(ordinary) && movingToPoint(ordinary)
                        && NativeHearing.search(fixed) == null && NativeCheck.routeCount() == 1, "cooldown reset");
                step = Step.COOLDOWN;
            }
            case COOLDOWN -> {
                require(movingToPoint(ordinary) && !owned(ordinary) && fixed.getNavigation().isDone(), "control interrupted");
                if (now - start < 70) return false;
                ordinary.getNavigation().stop();
                disturb(level, 3);
                require(owned(fixed) && movingToPoint(fixed) && NativeCheck.routeCount() == 2
                        && NativeHearing.search(fixed).until() == now + 40, "fresh disturbance missed");
                start = now;
                step = Step.FINAL;
            }
            case FINAL -> {
                if (now - start < 40) return false;
                require(fixed.getNavigation().isDone() && !owned(fixed) && NativeHearing.search(fixed) == null
                        && NativeCheck.expiryCount() == 1 && NativeCheck.routeCount() == 2, "renewal expiry");
                if (now - start < 45) return false;
                step = Step.DONE;
                level.getChunkSource().removeRegionTicket(TICKET, CELL, 4, CELL);
                return true;
            }
            default -> throw new IllegalStateException("AF_HIDDEN ERROR phase");
        }
        return false;
    }
}
