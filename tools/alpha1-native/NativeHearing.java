package dev.afterfall;

import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.VanillaGameEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Opt-in single-player trial. A route stores only the last audible position and the navigation it owns. */
final class NativeHearing {
    enum Cue {
        SNEAK(3), WALK(8), SPRINT(14), BREAK(16), GLASS(22), CONTAINER(16), BLAST(28), SHOT(28);
        final int base;
        ModConfigSpec.IntValue blocks;
        Cue(int base) { this.base = base; }
    }

    private static ModConfigSpec.BooleanValue enabled;
    private static ModConfigSpec.IntValue lifetime;
    private record Foot(Vec3 position, long tick, double steps) {}
    record Search(Vec3 point, Path path, long until) {}
    private static final Map<LivingEntity, Foot> feet = new WeakHashMap<>();
    private static final Map<Zombie, Search> active = new WeakHashMap<>();
    private static final Map<Zombie, Long> next = new WeakHashMap<>();
    private static final Map<ServerLevel, NoiseWindow> windows = new WeakHashMap<>();

    static void configure(ModConfigSpec.Builder builder) {
        builder.push("nativeHearing");
        enabled = builder.define("enabled", false);
        lifetime = builder.defineInRange("searchTicks", 100, 20, 200);
        for (var cue : Cue.values()) {
            cue.blocks = builder.defineInRange(cue.name().toLowerCase(java.util.Locale.ROOT), cue.base, 0, 32);
        }
        builder.pop();
    }

    static boolean owns(ServerLevel level) {
        var server = level.getServer();
        return server.isSameThread() && server.isSingleplayer() && !server.isPublished()
                && level.dimension() == Level.OVERWORLD && enabled.get() && AfterfallConfig.ALPHA1_OUTBREAK.get()
                && !ModList.get().isLoaded("zombieawareness");
    }

    static boolean source(LivingEntity actor) {
        if (!actor.isAlive() || actor.isRemoved() || !(actor.level() instanceof ServerLevel level)
                || !owns(level) || level.getEntity(actor.getId()) != actor) return false;
        if (actor instanceof ServerPlayer player) return !(player instanceof FakePlayer)
                && !player.isCreative() && !player.isSpectator() && player.connection != null
                && player.connection.getConnection().isMemoryConnection()
                && level.getServer().isSingleplayerOwner(player.getGameProfile());
        return actor instanceof AbstractVillager;
    }

    static void noise(VanillaGameEvent event) {
        if (event.isCanceled() || !(event.getLevel() instanceof ServerLevel level)) return;
        if (!enabled.get()) {
            ZombieHearing.onNoise(event);
            return;
        }
        if (!owns(level)) return;
        var type = event.getVanillaEvent();
        var at = event.getEventPosition();
        if (type.equals(GameEvent.EXPLODE)) {
            report(level, at, Cue.BLAST, 32);
            return;
        }
        if (!type.equals(GameEvent.BLOCK_DESTROY) && !type.equals(GameEvent.CONTAINER_CLOSE)) return;
        if (!(event.getCause() instanceof LivingEntity actor) || actor.level() != level || !source(actor)) return;
        var old = event.getContext().affectedState();
        var cue = type.equals(GameEvent.CONTAINER_CLOSE) ? Cue.CONTAINER
                : old != null && old.getSoundType() == SoundType.GLASS ? Cue.GLASS : Cue.BREAK;
        report(level, at, cue, 32);
    }

    static Cue gait(LivingEntity actor) {
        return actor.isShiftKeyDown() || actor.isCrouching() ? Cue.SNEAK : actor.isSprinting() ? Cue.SPRINT : Cue.WALK;
    }

    // Measure grounded displacement once. STEP is deliberately ignored, including for quiet crouched movement.
    static void tick(EntityTickEvent.Post event) {
        var actor = event.getEntity();
        if (!(actor.level() instanceof ServerLevel level)) return;
        if (actor instanceof Zombie zombie) {
            var search = active.get(zombie);
            if (search == null) return;
            var nav = zombie.getNavigation();
            var investigation = (Investigation) nav;
            if (!zombie.isAlive() || ZombieHearing.busy(zombie) || nav.isDone() || !investigation.afterfall$owns()) {
                active.remove(zombie);
                investigation.afterfall$release();
            } else if (level.getGameTime() >= search.until() || !owns(level)
                    || !level.hasChunkAt(BlockPos.containing(search.point()))) {
                active.remove(zombie);
                nav.stop();
            }
            return;
        }
        if (!(actor instanceof ServerPlayer || actor instanceof AbstractVillager)
                || !(actor instanceof LivingEntity walker)) return;
        if (!walker.onGround() || walker.isPassenger() || walker.isInWater() || !source(walker)) {
            feet.remove(walker);
            return;
        }
        var pos = walker.position();
        long now = level.getGameTime();
        var last = feet.get(walker);
        double distance = 0;
        if (last != null && last.tick() == now - 1 && last.position().distanceToSqr(pos) <= 2.25) {
            distance = last.steps() + pos.subtract(last.position()).horizontalDistance();
        }
        if (distance >= 1.6) {
            report(level, pos, gait(walker), 32);
            distance = 0;
        }
        feet.put(walker, new Foot(pos, now, distance));
    }

    static void leave(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel)) return;
        if (event.getEntity() instanceof LivingEntity actor) feet.remove(actor);
        if (event.getEntity() instanceof Zombie mob) {
            if (active.remove(mob) != null) {
                var claim = (Investigation) mob.getNavigation();
                if (claim.afterfall$owns() && !ZombieHearing.busy(mob)) mob.getNavigation().stop();
                else claim.afterfall$release();
            }
            // Tracking can resume for this same object without a join event. Keep its weak cooldown.
            if (mob.isRemoved()) next.remove(mob);
        }
    }

    static Search search(Zombie mob) { return active.get(mob); }

    // At most eight positions per five ticks and eight potential paths per admitted position.
    static void report(ServerLevel level, Vec3 point, Cue cue, int limit) {
        if (!owns(level)) return;
        int range = Math.min(limit, cue.blocks.get());
        var origin = BlockPos.containing(point);
        if (range <= 0 || !level.hasChunkAt(origin)) return;
        if (level.isRainingAt(origin)) range = range * 4 / 5;
        long now = level.getGameTime();
        if (range <= 0 || !windows.computeIfAbsent(level, ignored -> new NoiseWindow()).admit(point, range, now)) return;
        var group = new ArrayList<Zombie>(8);
        final int radius = range;
        level.getEntities(net.minecraft.world.level.entity.EntityTypeTest.forClass(Zombie.class),
                new AABB(point, point).inflate(radius), mob -> ZombieHearing.eligible(mob, point, radius, now)
                        && now >= next.getOrDefault(mob, 0L), group, 8);
        for (var mob : group) {
            if (!loaded(level, mob) || !audible(level, mob, point, radius)) continue;
            next.put(mob, now + 60);
            var nav = mob.getNavigation();
            if (nav.moveTo(point.x, point.y, point.z, 1.0) && nav.getPath() != null) {
                ((Investigation) nav).afterfall$claim();
                active.put(mob, new Search(point, nav.getPath(), now + lifetime.get()));
            }
        }
    }

    // The vanilla path region extends beyond the destination. Skip the attempt at loaded chunk boundaries.
    private static boolean loaded(ServerLevel level, Zombie mob) {
        int pad = (int) Math.ceil(mob.getAttributeValue(Attributes.FOLLOW_RANGE)) + 9;
        if (pad < 9 || pad > 64) return false;
        var p = mob.blockPosition();
        for (int x = (p.getX() - pad) >> 4; x <= (p.getX() + pad) >> 4; x++) {
            for (int z = (p.getZ() - pad) >> 4; z <= (p.getZ() + pad) >> 4; z++) {
                if (!level.getChunkSource().hasChunk(x, z)) return false;
            }
        }
        return true;
    }

    private static boolean audible(ServerLevel level, Zombie mob, Vec3 point, int radius) {
        int walls = obstacles(level, mob, point);
        return walls >= 0 && mob.position().distanceToSqr(point) <= Math.pow(Math.max(0, radius - 4 * walls), 2);
    }

    static int obstacles(ServerLevel level, Zombie mob, Vec3 point) {
        var start = mob.getEyePosition();
        int n = (int) Math.ceil(start.distanceTo(point));
        int walls = 0;
        BlockPos previous = null;
        for (int i = 1; i < n && walls < 3; i++) {
            var p = BlockPos.containing(start.lerp(point, (double) i / n));
            if (p.equals(previous)) continue;
            if (!level.hasChunkAt(p)) return -1;
            if (level.getBlockState(p).canOcclude()) walls++;
            previous = p;
        }
        return walls;
    }
}
