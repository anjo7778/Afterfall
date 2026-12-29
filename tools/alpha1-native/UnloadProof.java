package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Comparator;
import java.util.UUID;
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

/** Ticket control belongs only to this isolated test. Neither witness follows the player. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class UnloadProof {
    private enum Step { START, NARROW, WIDE, DROP, RETURN, QUIET, EXPIRE, DONE }
    private static final ChunkPos CELL = new ChunkPos(400, 400);
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_hearing_test", Comparator.comparingLong(ChunkPos::toLong));
    private static Step step = Step.START;
    private static BlockPos site, ownerStart;
    private static UUID id, sourceId;
    private static Husk listener, previous;
    private static Villager source;
    private static long clock;
    private static int entered, departed, restored;

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_UNLOAD ERROR " + step + " " + reason);
    }

    static boolean tracks(Entity mob) { return mob == listener; }

    @SubscribeEvent
    public static void joined(EntityJoinLevelEvent event) {
        if (id == null || !(event.getLevel() instanceof ServerLevel)
                || !(event.getEntity() instanceof Husk mob) || !id.equals(mob.getUUID())) return;
        require(mob.chunkPosition().equals(CELL), "unexpected position");
        if (step == Step.RETURN) {
            require(event.loadedFromDisk() && mob != previous && ++restored == 1, "not the saved listener");
        } else {
            require(step == Step.NARROW && !event.loadedFromDisk() && ++entered == 1, "extra listener");
        }
        listener = mob;
        mob.goalSelector.removeAllGoals(g -> true);
        mob.targetSelector.removeAllGoals(g -> true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void leaving(EntityLeaveLevelEvent event) {
        if (step != Step.DROP || event.getEntity() != listener) return;
        var investigation = NativeHearing.search(listener);
        require(investigation != null && ((Investigation) listener.getNavigation()).afterfall$owns()
                && listener.level().getGameTime() < investigation.until(), "search was not active at departure");
        departed++;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void left(EntityLeaveLevelEvent event) {
        if (step != Step.DROP || event.getEntity() != listener) return;
        require(departed == 1 && NativeHearing.search(listener) == null
                && !((Investigation) listener.getNavigation()).afterfall$owns(), "claim retained");
        LogUtils.getLogger().info("AF_UNLOAD LEFT activeBefore=1 activeAfter=0 oldDone={}", listener.getNavigation().isDone());
    }

    private static boolean ready(ServerLevel level) {
        return level.areEntitiesLoaded(CELL.toLong()) && level.isPositionEntityTicking(site);
    }

    private static final long FULL = (1L << 49) - 1;

    private static long margin(ServerLevel level) {
        // A centered witness with 35-block follow range needs three further chunks on each side.
        long area = 0;
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
            area = area << 1 | (level.getChunkSource().hasChunk(CELL.x + x, CELL.z + z) ? 1 : 0);
        }
        return area;
    }

    private static void populate(ServerLevel level) {
        var mob = EntityType.HUSK.create(level);
        id = mob.getUUID();
        mob.moveTo(site.getBottomCenter());
        mob.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        mob.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(35);
        mob.setPersistenceRequired();
        source = EntityType.VILLAGER.create(level);
        sourceId = source.getUUID();
        source.moveTo(site.offset(-6, 0, 1).getBottomCenter());
        source.setNoAi(true);
        source.setPersistenceRequired();
        require(level.addFreshEntity(mob) && level.addFreshEntity(source) && listener == mob, "population");
    }

    private static void disturb(ServerLevel level, int reports, int starts) {
        var point = site.west(6);
        require(listener.isAlive() && listener.onGround() && listener.getTarget() == null && !listener.isNoAi()
                && listener.blockPosition().equals(site) && listener.getAttributeValue(Attributes.FOLLOW_RANGE) == 35
                && listener.getNavigation().isDone() && NativeHearing.search(listener) == null
                && NativeHearing.source(source) && source.blockPosition().equals(point.south()), "invalid actors");
        require(level.setBlockAndUpdate(point, Blocks.STONE.defaultBlockState())
                && level.destroyBlock(point, false, source), "real break");
        var search = NativeHearing.search(listener);
        require(NativeCheck.count(NativeHearing.Cue.BREAK) == reports && NativeCheck.routeCount() == starts
                && NativeCheck.expiryCount() == 0, "response totals");
        if (starts == 0) {
            require(search == null && listener.getNavigation().isDone(), "path through missing margin");
        } else {
            require(search != null && search.until() == level.getGameTime() + 40
                    && BlockPos.containing(search.point()).equals(point)
                    && ((Investigation) listener.getNavigation()).afterfall$owns(), "wrong new search");
        }
    }

    static boolean tick(ServerLevel level, ServerPlayer player) {
        long now = level.getGameTime();
        if (step == Step.START) {
            if (player.tickCount < 100 || !player.onGround()) return false;
            ownerStart = player.blockPosition();
            site = new BlockPos(CELL.getMinBlockX() + 8, ownerStart.getY(), CELL.getMinBlockZ() + 8);
            require(!level.hasChunkAt(site) && NativeHearing.source(player), "not isolated");
            level.getChunkSource().addRegionTicket(TICKET, CELL, 2, CELL);
            step = Step.NARROW;
            return false;
        }
        require(player.blockPosition().equals(ownerStart) && NativeHearing.owns(level), "owner moved or disabled");
        switch (step) {
            case NARROW -> {
                if (!ready(level)) return false;
                if (id == null) {
                    populate(level);
                    return false;
                }
                if (!listener.onGround()) return false;
                long area = margin(level);
                require(area != FULL, "missing edge control");
                disturb(level, 1, 0);
                require(margin(level) == area, "forced chunks");
                LogUtils.getLogger().info("AF_UNLOAD EDGE reports=1 paths=0 changedChunks=0");
                clock = now;
                level.getChunkSource().addRegionTicket(TICKET, CELL, 4, CELL);
                level.getChunkSource().removeRegionTicket(TICKET, CELL, 2, CELL);
                step = Step.WIDE;
            }
            case WIDE -> {
                if (now - clock < 65 || !ready(level) || margin(level) != FULL) return false;
                disturb(level, 2, 1);
                previous = listener;
                step = Step.DROP;
                level.getChunkSource().removeRegionTicket(TICKET, CELL, 4, CELL);
            }
            case DROP -> {
                if (level.hasChunkAt(site) || level.areEntitiesLoaded(CELL.toLong()) || !previous.isRemoved()) return false;
                require(previous.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK && departed == 1
                        && level.getEntity(id) == null && level.getEntity(sourceId) == null
                        && NativeCheck.expiryCount() == 0, "hidden or expired instead of unloaded");
                step = Step.RETURN;
                level.getChunkSource().addRegionTicket(TICKET, CELL, 4, CELL);
            }
            case RETURN -> {
                if (!ready(level) || margin(level) != FULL || restored != 1 || level.getEntity(sourceId) == null) return false;
                require(level.getEntity(id) == listener && listener != previous && level.getEntity(sourceId) != source,
                        "wrong entity identity");
                source = (Villager) level.getEntity(sourceId);
                clock = now;
                step = Step.QUIET;
            }
            case QUIET -> {
                require(NativeHearing.search(listener) == null && listener.getNavigation().isDone()
                        && !((Investigation) listener.getNavigation()).afterfall$pending()
                        && NativeCheck.routeCount() == 1 && NativeCheck.expiryCount() == 0, "stale search");
                if (now - clock < 65) return false;
                LogUtils.getLogger().info("AF_UNLOAD RESTORED disk=1 sameUUID=true newInstance=true quietTicks=65");
                disturb(level, 3, 2);
                clock = now;
                step = Step.EXPIRE;
            }
            case EXPIRE -> {
                if (now - clock < 40) return false;
                require(NativeCheck.expiryCount() == 1 && NativeHearing.search(listener) == null
                        && listener.getNavigation().isDone() && NativeCheck.routeCount() == 2, "renewal expiry");
                if (now - clock < 45) return false;
                step = Step.DONE;
                level.getChunkSource().removeRegionTicket(TICKET, CELL, 4, CELL);
                return true;
            }
            default -> throw new IllegalStateException("AF_UNLOAD ERROR phase");
        }
        return false;
    }
}
