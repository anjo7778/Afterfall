package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayDeque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Keep bounded histories of the six enrolled actors. Time is relative to the same test clock. */
public final class RimTrace {
    private static final IdentityHashMap<Entity, RimTrace> actors = new IdentityHashMap<>();
    private static final Consumer<EntityTickEvent.Pre> pre = e -> tick(e.getEntity(), "PRE");
    private static final Consumer<EntityTickEvent.Post> post = e -> tick(e.getEntity(), "POST");
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private final Zombie mob;
    private final BlockPos deck;
    private final int lane;
    private final double lip;
    private final long start;
    private Vec3 beforePush, beforeMove;
    private double pendingPushX, pendingPushZ, maxX = Double.NEGATIVE_INFINITY;
    private int moves, commands, contacts, impulses, overhang, unsupported;
    private List<String> closest = List.of();

    RimTrace(Zombie mob, int lane, BlockPos deck, int first) {
        this.mob = mob;
        this.deck = deck;
        this.lane = lane;
        lip = deck.getX() + first;
        start = mob.level().getGameTime();
        actors.put(mob, this);
    }

    static void watch() {
        NeoForge.EVENT_BUS.addListener(EntityTickEvent.Pre.class, pre);
        NeoForge.EVENT_BUS.addListener(EntityTickEvent.Post.class, post);
    }

    private static void tick(Entity entity, String phase) {
        var actor = actors.get(entity);
        if (actor != null) actor.add("%s %s", phase, actor.state());
    }

    private void add(String format, Object... args) {
        if (history.size() == 56) history.removeFirst();
        history.addLast("t=" + (mob.level().getGameTime() - start) + " age=" + mob.tickCount + " "
                + String.format(Locale.ROOT, format, args));
    }

    public static void contact(Entity a, Entity b, boolean before) {
        var first = actors.get(a);
        var second = actors.get(b);
        if (first == null || second == null || first == second) return;
        first.impulse(second, before);
        second.impulse(first, before);
    }

    private void impulse(RimTrace peer, boolean before) {
        var velocity = mob.getDeltaMovement();
        if (before) {
            beforePush = velocity;
            return;
        }
        contacts++;
        var change = velocity.subtract(beforePush);
        beforePush = null;
        if (change.lengthSqr() == 0) return;
        impulses++;
        pendingPushX += change.x;
        pendingPushZ += change.z;
        add("PUSH peer=%d overlap=%s peerDx=%.5f vxBefore=%.6f vxAfter=%.6f impulseX=%.6f impulseZ=%.6f",
                peer.lane, mob.getBoundingBox().intersects(peer.mob.getBoundingBox()), peer.mob.getX() - mob.getX(),
                velocity.x - change.x, velocity.x, change.x, change.z);
    }

    public static void move(Entity who, MoverType cause, Vec3 request, boolean before) {
        var actor = actors.get(who);
        if (actor == null) return;
        if (before) {
            actor.moves++;
            actor.beforeMove = who.position();
            actor.add("MOVE cause=%s x=%.6f requestX=%.6f requestY=%.6f requestZ=%.6f pushesSinceMoveX=%.6f pushesZ=%.6f forward=%.4f strafe=%.4f",
                    cause, who.getX() - actor.deck.getX(), request.x, request.y, request.z,
                    actor.pendingPushX, actor.pendingPushZ, actor.mob.zza, actor.mob.xxa);
            actor.pendingPushX = actor.pendingPushZ = 0;
        } else {
            var delta = who.position().subtract(actor.beforeMove);
            actor.beforeMove = null;
            actor.add("MOVED dx=%.6f dy=%.6f dz=%.6f %s", delta.x, delta.y, delta.z, actor.footing());
        }
    }

    public static void wanted(MoveControl controller, double x, double y, double z) {
        for (var a : actors.values()) {
            if (a.mob.getMoveControl() != controller) continue;
            a.commands++;
            var p = BlockPos.containing(x, y, z).below();
            var world = a.mob.level();
            a.add("COMMAND x=%.5f y=%.5f z=%.5f deckSupport=%s",
                    x - a.deck.getX(), y - a.deck.getY(), z - a.deck.getZ(),
                    world.hasChunkAt(p) && world.getBlockState(p).isCollisionShapeFullBlock(world, p));
            return;
        }
    }

    boolean support() {
        var box = mob.getBoundingBox();
        var feet = new AABB(box.minX, box.minY - 0.001, box.minZ, box.maxX, box.minY, box.maxZ);
        return mob.level().getBlockCollisions(mob, feet).iterator().hasNext();
    }

    private String footing() {
        var box = mob.getBoundingBox();
        return String.format(Locale.ROOT,
                "x=%.6f z=%.6f rearFromLip=%.6f frontFromLip=%.6f dy=%.6f support=%s grounded=%s fall=%.4f",
                mob.getX() - deck.getX(), mob.getZ() - deck.getZ(), box.minX - lip, box.maxX - lip,
                box.minY - deck.getY() - 1, support(), mob.onGround(), mob.fallDistance);
    }

    private String state() {
        var nav = mob.getNavigation().getPath();
        var move = mob.getMoveControl();
        var v = mob.getDeltaMovement();
        var next = nav == null ? "none" : nav.isDone() ? "done"
                : nav.getNodePos(nav.getNextNodeIndex()).subtract(deck).toString();
        return String.format(Locale.ROOT,
                "%s vx=%.6f vy=%.6f vz=%.6f aggressive=%s next=%s wanted=%s wantedX=%.5f",
                footing(), v.x, v.y, v.z, mob.isAggressive(), next, move.hasWanted(), move.getWantedX() - deck.getX());
    }

    void sample(boolean bridged) {
        add("SAMPLE %s", state());
        if (!bridged) {
            if (!support()) unsupported++;
            else if (mob.getBoundingBox().maxX > lip) overhang++;
            double x = mob.getX() - deck.getX();
            if (x > maxX) {
                maxX = x;
                closest = List.copyOf(history);
            }
        }
    }

    boolean active() {
        return moves > 0 && commands > 0;
    }

    void report(boolean detail) {
        LogUtils.getLogger().info("AF_RIM TRACK lane={} moves={} commands={} pushes={} impulses={} supportedOverhangTicks={} noSupportTicks={} closestX={}",
                lane, moves, commands, contacts, impulses, overhang, unsupported, maxX);
        if (detail) {
            for (var line : history) LogUtils.getLogger().info("AF_RIM HISTORY lane={} {}", lane, line);
        }
    }

    void follow(int elapsed) {
        LogUtils.getLogger().info("AF_RIM FOLLOW lane={} elapsed={} {}", lane, elapsed, state());
    }

    static void closestApproach() {
        var actor = actors.values().stream().max(java.util.Comparator.comparingDouble((RimTrace a) -> a.maxX)).orElseThrow();
        for (var line : actor.closest) LogUtils.getLogger().info("AF_RIM CLOSEST lane={} {}", actor.lane, line);
    }

    static void clear() {
        NeoForge.EVENT_BUS.unregister(post);
        NeoForge.EVENT_BUS.unregister(pre);
        actors.clear();
    }
}
