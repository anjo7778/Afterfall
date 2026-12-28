package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.config.common.GunConfig;
import java.util.ArrayList;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;

/** Single NPC, single server. Dispatch only at the actual paid post. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class ShotListener {
    private record Sound(int distance, boolean quiet) {}
    private static final WeakHashMap<GunFirePostEvent, Sound> pending = new WeakHashMap<>();
    private static final NoiseWindow staffWindow = new NoiseWindow();
    static final ShotAudit audit = new ShotAudit();
    static int staffRequests, staffSearches, alerted, paths;

    static void capture(GunFirePostEvent post, int distance, boolean quiet) {
        audit.capture(post);
        audit.inserted(post, pending.putIfAbsent(post, new Sound(distance, quiet)) == null);
    }

    @SubscribeEvent
    public static void hear(GunFirePostEvent post) {
        if (post.getLogicalSide() != LogicalSide.SERVER) return;
        // A real guard must have a matched debit and an unconsumed sound from the original post.
        if (!NpcShot.isGunner(post.getShooter()) && (!pending.containsKey(post)
                || !GuardRoute.eligible(post.getShooter(), post.getGunItemStack()))) return;
        audit.enter(post, NpcShot.requests, staffRequests);
        var sound = pending.remove(post);
        audit.consume(post, sound != null);
        var shooter = post.getShooter();
        if (sound == null || !AfterfallConfig.ALPHA1_OUTBREAK.get() || !shooter.isAlive()
                || !(shooter.level() instanceof ServerLevel level) || !level.getServer().isSameThread()) return;
        var stack = post.getGunItemStack();
        var id = IGun.getIGunOrNull(stack).getGunId(stack);
        var data = TimelessAPI.getCommonGunIndex(id).orElseThrow().getGunData();
        int hostile = Math.round(data.getFireSound().getFireMultiplier()
                * GunConfig.DEFAULT_GUN_SOUND_HOSTILE_MOB_ANGER_DISTANCE.get());
        int range = Math.min(24, Math.min(sound.distance(), hostile));
        var owner = ShotResponse.choose(sound.quiet(), range, GunConfig.ENABLE_GUN_SOUND_ANGER.get(),
                ModList.get().isLoaded("zombieawareness"), false);
        if (sound.distance() != 64 || owner != ShotResponse.LOCAL_NPC) return;
        var pos = shooter.position();
        paths += ZombieHearing.investigate(level, pos, range);
        staffRequests++;
        int radius = Math.min(range, CivilianAlerts.RANGE);
        long now = level.getGameTime();
        if (!Responder.enabled() || !staffWindow.admit(pos, radius, now)) return;
        staffSearches++;
        var staff = new ArrayList<Responder>();
        level.getEntities(EntityTypeTest.forClass(Responder.class), new AABB(pos, pos).inflate(radius),
                r -> r != shooter && r.onDuty() && r.distanceToSqr(pos) <= radius * radius, staff, CivilianAlerts.MAX_LISTENERS);
        for (var listener : staff) listener.alert(now + CivilianAlerts.SHELTER_TICKS);
        alerted += staff.size();
    }
}
