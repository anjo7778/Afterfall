package dev.afcity;

import com.mojang.logging.LogUtils;
import dev.afterfall.Investigation;
import dev.afterfall.Responder;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gameevent.GameEvent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.VanillaGameEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

/** Inspect one actual NPC break after both actors return from disk in the same generated city. */
@EventBusSubscriber(modid = "af_city_hearing", value = Dist.CLIENT)
public final class PavedProof {
    private enum Step { START, SETTLE, FIRST, DROP, RESTORE, WATCH, APPROACH, DONE }
    private static Step step = Step.START;
    private static ServerLevel world;
    private static ChunkPos cell;
    private static TicketType<ChunkPos> ticket;
    private static BlockPos from, point, anchor;
    private static Zombie zombie, oldZombie;
    private static Responder soldier, oldSoldier;
    private static long clock;
    private static boolean inBreak, observing;
    private static int joins, events, reports, commands, samples;
    private static double initial, closed;
    private static CompoundTag order;
    private static final String ORDER = "AfterfallSquadV1";

    private static void require(boolean ok, String why) {
        if (!ok) throw new IllegalStateException("AF_PAVED ERROR " + step + " " + why);
    }

    public static void report() {
        if (inBreak && world.getServer().isSameThread()) reports++;
    }

    public static void command(Object nav) {
        if (observing && world.getServer().isSameThread() && nav == zombie.getNavigation()) commands++;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void incoming(VanillaGameEvent event) {
        if (!inBreak || event.getLevel() != world || !event.getVanillaEvent().equals(GameEvent.BLOCK_DESTROY)) return;
        require(event.getCause() == soldier && point.equals(BlockPos.containing(event.getEventPosition()))
                && event.getContext().affectedState() != null && event.getContext().affectedState().is(Blocks.STONE),
                "unexpected source");
        events++;
    }

    private static void isolate(Zombie mob) {
        mob.goalSelector.removeAllGoals(g -> true);
        mob.targetSelector.removeAllGoals(g -> true);
    }

    @SubscribeEvent
    public static void joined(EntityJoinLevelEvent event) {
        if (oldZombie == null || event.getLevel() != world) return;
        var e = event.getEntity();
        if (e.getUUID().equals(oldZombie.getUUID())) {
            require(step == Step.RESTORE && event.loadedFromDisk() && e != oldZombie && zombie == oldZombie,
                    "replacement or duplicate listener");
            zombie = (Zombie) e;
            isolate(zombie);
            joins++;
        } else if (e.getUUID().equals(oldSoldier.getUUID())) {
            require(step == Step.RESTORE && event.loadedFromDisk() && e != oldSoldier && soldier == oldSoldier,
                    "replacement or duplicate soldier");
            soldier = (Responder) e;
            joins++;
        }
    }

    private static void checkOrder() {
        var stored = new CompoundTag();
        soldier.addAdditionalSaveData(stored);
        require(order.equals(stored.getCompound(ORDER)) && soldier.isAlive()
                && anchor.equals(soldier.blockPosition()), "changed saved HOLD order or post");
    }

    private static void populate(UUID issuer) {
        zombie = EntityType.ZOMBIE.create(world);
        isolate(zombie);
        zombie.moveTo(from.getBottomCenter());
        zombie.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(35);
        zombie.setPersistenceRequired();
        soldier = Responder.Role.SOLDIER.type.get().create(world);
        soldier.moveTo(anchor.getBottomCenter());
        soldier.setPersistenceRequired();
        // A pre-existing serialized order only. Do not issue commands or grant ownership.
        order = new CompoundTag();
        order.putUUID("Issuer", issuer);
        order.putString("Mode", "HOLD");
        order.putLong("Anchor", anchor.asLong());
        var state = new CompoundTag();
        soldier.addAdditionalSaveData(state);
        state.put(ORDER, order.copy());
        soldier.readAdditionalSaveData(state);
        require(world.addFreshEntity(zombie) && world.addFreshEntity(soldier), "admission");
        checkOrder();
    }

    private static boolean ready() {
        if (!world.isPositionEntityTicking(from) || !world.areEntitiesLoaded(cell.toLong())) return false;
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++)
            if (!world.getChunkSource().hasChunk(cell.x + x, cell.z + z)) return false;
        return true;
    }

    private static void disturb() {
        checkOrder();
        require(world.getBlockState(point).is(Blocks.AIR)
                && world.setBlockAndUpdate(point, Blocks.STONE.defaultBlockState()), "test stone");
        inBreak = true;
        try {
            require(world.destroyBlock(point, false, soldier), "break");
        } finally {
            inBreak = false;
        }
        var nav = zombie.getNavigation();
        var path = nav.getPath();
        LogUtils.getLogger().info("AF_PAVED SAMPLE events={} reports={} commands={} owns={} path={} reachable={}",
                events, reports, commands, ((Investigation) nav).afterfall$owns(), path, path != null && path.canReach());
        require(events == 1 && reports == 1 && commands == 1 && ((Investigation) nav).afterfall$owns()
                && path != null && point.equals(path.getTarget()) && path.canReach()
                && path.getNodeCount() >= 4 && path.getNodeCount() <= 18, "single response or route");
        for (int i = 0; i < path.getNodeCount(); i++) {
            var at = path.getNodePos(i);
            require(onRoad(at), "off-street path node " + at);
        }
        require(world.getBlockState(point).is(Blocks.AIR), "test block retained");
        LogUtils.getLogger().info("AF_URBAN NOISE events={} reports={} commands={} nodes={} origin={} goal={}",
                events, reports, commands, path.getNodeCount(), from, point);
    }

    private static UUID issuer;
    private static final int Z = -1856;
    private static final int Y = 68;

    private static boolean floor(int x, int z, net.minecraft.world.level.block.Block material) {
        var p = new BlockPos(x, Y - 1, z);
        return world.hasChunkAt(p) && world.getBlockState(p).is(material)
                && world.getBlockState(p).isCollisionShapeFullBlock(world, p);
    }

    private static boolean onRoad(BlockPos at) {
        return at.getY() == Y && at.getZ() == Z && at.getX() >= from.getX() && at.getX() <= anchor.getX()
                && floor(at.getX(), Z, Blocks.GRAY_CONCRETE)
                && world.getBlockState(at).isAir() && world.getBlockState(at.above()).isAir()
                && world.canSeeSky(at);
    }

    private static void checkLane() {
        for (int i = 0; i <= 7; i++) require(onRoad(from.east(i)), "blocked pavement " + from.east(i));
    }

    static void begin(ServerLevel level, ServerPlayer owner, ChunkPos center, TicketType<ChunkPos> type) {
        require(step == Step.START, "duplicate initialization");
        world = level;
        issuer = owner.getUUID();
        ticket = type;
        from = new BlockPos(3153, Y, Z);
        point = from.east(6);
        anchor = point.east();
        cell = new ChunkPos(from);
        require(cell.equals(new ChunkPos(anchor)), "split fixture");

        // Calvale on seed 3770 only. Check long parallel strips, flanking walks and curb segments.
        // A single gray block, street elevation or a city chunk reference is insufficient.
        for (int x = 3136; x <= 3185; x++) {
            require(floor(x, Z, Blocks.GRAY_CONCRETE) && floor(x, Z + 2, Blocks.GRAY_CONCRETE),
                    "broken 50-block corridor at " + x);
        }
        for (int x = 3141; x <= 3176; x++) {
            require(floor(x, Z - 2, Blocks.GRAY_CONCRETE), "narrow corridor at " + x);
        }
        for (int x = 3152; x <= 3162; x++) {
            require(floor(x, Z - 8, Blocks.LIGHT_GRAY_CONCRETE) && floor(x, Z + 8, Blocks.LIGHT_GRAY_CONCRETE),
                    "missing flanking pavement " + x);
        }
        for (int x = 3152; x <= 3155; x++) {
            require(floor(x, Z + 6, Blocks.POLISHED_ANDESITE) && floor(x + 16, Z + 6, Blocks.POLISHED_ANDESITE),
                    "missing edge " + x);
        }
        checkLane();
        LogUtils.getLogger().info("AF_URBAN PAVEMENT city=Calvale shop=zct:tier/common/shop floor={} strips=50,50,36 flanks=11,11 edges=4,4 from={} to={}",
                BuiltInRegistries.BLOCK.getKey(level.getBlockState(from.below()).getBlock()), from, point);
        if (!cell.equals(center)) {
            var chunks = world.getChunkSource();
            chunks.addRegionTicket(ticket, cell, 4, cell);
            chunks.removeRegionTicket(ticket, center, 4, center);
        }
        step = Step.SETTLE;
    }

    private static boolean idle() {
        var nav = zombie.getNavigation();
        var claim = (Investigation) nav;
        return nav.isDone() && !claim.afterfall$owns() && !claim.afterfall$pending();
    }

    private static void intact() {
        require(joins == 2 && world.getEntity(oldZombie.getUUID()) == zombie && zombie.isAlive()
                && world.getEntity(oldSoldier.getUUID()) == soldier && soldier.isAlive()
                && zombie.getTarget() == null && soldier.getTarget() == null, "lost actor or unexpected target");
        checkOrder();
    }

    static boolean tick() {
        long now = world.getGameTime();
        switch (step) {
            case SETTLE -> {
                if (!ready()) return false;
                checkLane();
                populate(issuer);
                step = Step.FIRST;
            }
            case FIRST -> {
                if (!zombie.onGround() || !soldier.onGround()) return false;
                checkOrder();
                require(idle() && from.equals(zombie.blockPosition()), "initial position or path");
                oldZombie = zombie;
                oldSoldier = soldier;
                step = Step.DROP;
                world.getChunkSource().removeRegionTicket(ticket, cell, 4, cell);
            }
            case DROP -> {
                if (world.hasChunkAt(from) || world.areEntitiesLoaded(cell.toLong())
                        || !oldZombie.isRemoved() || !oldSoldier.isRemoved()) return false;
                require(oldZombie.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK
                        && oldSoldier.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK
                        && world.getEntity(oldZombie.getUUID()) == null && world.getEntity(oldSoldier.getUUID()) == null,
                        "expected full unload of both actors");
                LogUtils.getLogger().info("AF_URBAN OUT cell={} removedToChunk=2", cell);
                step = Step.RESTORE;
                world.getChunkSource().addRegionTicket(ticket, cell, 4, cell);
            }
            case RESTORE -> {
                if (!ready() || joins != 2 || !zombie.onGround() || !soldier.onGround()) return false;
                intact();
                checkLane();
                require(idle() && from.equals(zombie.blockPosition()), "restored moving");
                LogUtils.getLogger().info("AF_URBAN IN disk=2 sameUUID=2 newObjects=2 order=HOLD");
                observing = true;
                clock = now;
                step = Step.WATCH;
            }
            case WATCH -> {
                intact();
                require(idle() && commands == 0 && from.equals(zombie.blockPosition()), "not quiet");
                if (now - clock < 65) return false;
                require(ready(), "lost navigation margin");
                initial = zombie.position().distanceTo(point.getBottomCenter());
                require(Math.abs(initial - 6) < 0.01, "wrong distance");
                disturb();
                clock = now;
                step = Step.APPROACH;
            }
            case APPROACH -> {
                intact();
                long age = now - clock;
                require(onRoad(zombie.blockPosition()), "left street");
                require(commands == 1 && events == 1 && reports == 1, "duplicate response");
                var nav = zombie.getNavigation();
                if (((Investigation) nav).afterfall$owns()) {
                    require(age < 40 && !nav.isDone() && point.equals(nav.getPath().getTarget()), "wrong goal");
                    closed = Math.max(closed, initial - zombie.position().distanceTo(point.getBottomCenter()));
                    samples++;
                }
                if (age >= 40) require(idle(), "investigation outlived search");
                if (age < 65) return false;
                require(closed >= 2 && samples > 0, "no observed approach on pavement");
                checkLane();
                LogUtils.getLogger().info("AF_URBAN PASS closed={} movingTicks={} quietBefore=65 age={} events={} reports={} commands={} order=HOLD target=none",
                        closed, samples, age, events, reports, commands);
                observing = false;
                step = Step.DONE;
                world.getChunkSource().removeRegionTicket(ticket, cell, 4, cell);
                return true;
            }
            default -> throw new IllegalStateException("AF_PAVED ERROR phase");
        }
        return false;
    }
}
