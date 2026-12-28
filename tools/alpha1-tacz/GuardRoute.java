package dev.afterfall;

import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.item.IGun;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;

/** Trial only. Match one synchronous main-hand firing cycle to its debit. Never pay or post here. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class GuardRoute {
    private record Before(ItemStack stack, long tick, int rounds) {}
    private static final WeakHashMap<Responder, Before> cycles = new WeakHashMap<>();

    static boolean eligible(LivingEntity actor, ItemStack stack) {
        return Boolean.getBoolean("afterfall.guardHearing") && actor instanceof Responder r
                && r.role == Responder.Role.SOLDIER && r.level() instanceof ServerLevel level
                && level.getServer().isSameThread() && !ModList.get().isLoaded("zombieawareness")
                && r.onDuty() && stack == r.getMainHandItem() && IGun.getIGunOrNull(stack) != null;
    }

    static int rounds(ItemStack stack) {
        var gun = IGun.getIGunOrNull(stack);
        return gun.getCurrentAmmoCount(stack) + (gun.hasBulletInBarrel(stack) ? 1 : 0);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void before(GunFireEvent event) {
        if (event.getLogicalSide() != LogicalSide.SERVER || !(event.getShooter() instanceof Responder guard)
                || !eligible(guard, event.getGunItemStack())) return;
        cycles.remove(guard);
        var stack = event.getGunItemStack();
        var gun = IGun.getIGunOrNull(stack);
        var operator = IGunOperator.fromLivingEntity(guard);
        if (event.isCanceled() || !operator.needCheckAmmo() || !operator.consumesAmmoOrNot()
                || gun.useDummyAmmo(stack) || gun.useInventoryAmmo(stack)) return;
        cycles.put(guard, new Before(stack, guard.level().getGameTime(), rounds(stack)));
    }

    static boolean paid(GunFirePostEvent post) {
        if (post.getLogicalSide() != LogicalSide.SERVER || !(post.getShooter() instanceof Responder guard)
                || !eligible(guard, post.getGunItemStack())) return false;
        var before = cycles.remove(guard);
        return before != null && before.stack == post.getGunItemStack()
                && before.tick == guard.level().getGameTime() && before.rounds == rounds(before.stack) + 1;
    }
}
