package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.config.common.GunConfig;
import com.tacz.guns.resource.modifier.custom.SilenceModifier;
import com.tacz.guns.util.AttachmentDataUtils;
import java.util.IdentityHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** One original server post per paid main-hand cycle, including burst rounds and pellet groups. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class PaidNoise {
    private record Cycle(ServerLevel world, ItemStack gun, int rounds, long tick) {}
    private record Sound(Cycle before, int distance, boolean quiet) {}
    private static final IdentityHashMap<LivingEntity, Cycle> cycles = new IdentityHashMap<>();
    private static final IdentityHashMap<GunFirePostEvent, Sound> sounds = new IdentityHashMap<>();

    private static boolean eligible(LivingEntity actor, ItemStack stack) {
        if (!NativeHearing.source(actor) || actor.getMainHandItem() != stack || stack.getCount() != 1) return false;
        // The provider's pre-fire player targeting and this post-debit player route must never both own a shot.
        if (actor instanceof ServerPlayer && GunConfig.ENABLE_GUN_SOUND_ANGER.get()) return false;
        var gun = IGun.getIGunOrNull(stack);
        var op = IGunOperator.fromLivingEntity(actor);
        return gun != null && !gun.useInventoryAmmo(stack) && !gun.useDummyAmmo(stack)
                && op.needCheckAmmo() && op.consumesAmmoOrNot()
                && TimelessAPI.getCommonGunIndex(gun.getGunId(stack))
                        .map(i -> !i.getGunData().getReloadData().isInfinite()).orElse(false);
    }

    static int rounds(ItemStack stack) {
        var gun = IGun.getIGunOrNull(stack);
        return gun.getCurrentAmmoCount(stack) + (gun.hasBulletInBarrel(stack) ? 1 : 0);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void before(GunFireEvent event) {
        if (event.getLogicalSide() != LogicalSide.SERVER) return;
        var actor = event.getShooter();
        if (!(actor.level() instanceof ServerLevel level) || !level.getServer().isSameThread()) return;
        cycles.remove(actor);
        var stack = event.getGunItemStack();
        if (event.isCanceled() || !eligible(actor, stack)) return;
        cycles.put(actor, new Cycle(level, stack, rounds(stack), level.getGameTime()));
    }

    // Read final playback distance and suppression from the existing pinned post probe. No sound is sent.
    public static void capture(GunFirePostEvent post, int distance, boolean quiet) {
        if (post.getLogicalSide() != LogicalSide.SERVER || !(post.getShooter().level() instanceof ServerLevel level)
                || !level.getServer().isSameThread()) return;
        var before = cycles.remove(post.getShooter());
        if (before != null && before.world() == level && before.tick() == level.getGameTime()
                && before.gun() == post.getGunItemStack() && eligible(post.getShooter(), before.gun())
                && before.rounds() == rounds(before.gun()) + 1) {
            sounds.putIfAbsent(post, new Sound(before, distance, quiet));
        }
    }

    @SubscribeEvent
    public static void hear(GunFirePostEvent post) {
        if (post.getLogicalSide() != LogicalSide.SERVER || !(post.getShooter().level() instanceof ServerLevel level)
                || !level.getServer().isSameThread()) return;
        var sound = sounds.remove(post);
        if (sound == null || sound.before().world() != level || sound.before().tick() != level.getGameTime()
                || sound.distance() <= 0 || sound.quiet() || !eligible(post.getShooter(), post.getGunItemStack())) return;
        var stack = post.getGunItemStack();
        var id = IGun.getIGunOrNull(stack).getGunId(stack);
        var data = TimelessAPI.getCommonGunIndex(id).orElseThrow().getGunData();
        boolean[] silenced = {false};
        AttachmentDataUtils.getAllAttachmentData(stack, data, a -> {
            if (a.getModifier().containsKey(SilenceModifier.ID)) silenced[0] = true;
        });
        if (silenced[0]) return;
        int loud = Math.round(data.getFireSound().getFireMultiplier()
                * GunConfig.DEFAULT_GUN_SOUND_HOSTILE_MOB_ANGER_DISTANCE.get());
        NativeHearing.report(level, post.getShooter().position(), NativeHearing.Cue.SHOT, Math.min(loud, sound.distance()));
    }

    @SubscribeEvent
    public static void clear(ServerTickEvent.Post event) {
        cycles.clear();
        sounds.clear();
    }
}
