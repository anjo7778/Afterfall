package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;

/** TaCZ as the weapon mod of the trial. Only reads from it. The two static methods serve a private host as well. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class TaczPackHost extends TrialPacks.Host {
    /** The class the gun pack itself gives the gun, the text TaCZ sorts its creative tabs by. Empty for everything unknown to TaCZ. */
    static Optional<String> classOf(ItemStack stack) {
        if (!(stack.getItem() instanceof AbstractGunItem gun)) return Optional.empty();
        return TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).map(index -> String.valueOf(index.getType()));
    }

    /**
     * Only pistols count as compact. Any other gun needs its ID in the settings. An unknown class is refused, not guessed.
     *
     * <p>PM2 showed that this TaCZ has a class besides the first seven, for tacz:sks_tactical. That it is called "dmr", marksman
     * rifles, is not proven yet. Under another name the gun is still refused, and PackTaczCheck prints the name.
     */
    static Optional<PackMounts.Size> sizeOf(ItemStack stack) {
        var kind = classOf(stack);
        if (kind.isEmpty()) return Optional.empty();
        var id = ((AbstractGunItem) stack.getItem()).getGunId(stack);
        if (PackConfig.COMPACT_GUNS.get().contains(id.toString())) return Optional.of(PackMounts.Size.COMPACT);
        return switch (kind.get()) {
            case "pistol" -> Optional.of(PackMounts.Size.COMPACT);
            case "smg", "rifle", "dmr", "sniper", "shotgun", "mg" -> Optional.of(PackMounts.Size.LONG);
            case "rpg" -> Optional.of(PackMounts.Size.HEAVY);
            default -> Optional.empty();
        };
    }

    /** TaCZ is changing the gun right now. */
    static boolean busy(LivingEntity shooter) {
        var operator = IGunOperator.fromLivingEntity(shooter);
        return operator.getSynReloadState().getStateType().isReloading() || operator.getSynIsBolting();
    }

    @Override public Optional<PackMounts.Size> size(ItemStack gun) { return sizeOf(gun); }

    @Override public boolean locked(ServerPlayer player) { return busy(player); }

    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> PackHost.install(new TaczPackHost()));
    }
}
