package dev.afterfall;

import java.util.Optional;
import java.util.function.IntPredicate;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;

/**
 * Stands in for a weapon mod in the checks without one. A gun is a crossbow with a size, rounds, chamber and sight in its data and
 * some wear, a round is paper with TaCZ's AmmoId text. The rest is the trial host as it is.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class FixturePackHost extends TrialPacks.Host {
    /** Set and cleared inside one check, which runs in one server tick. */
    static boolean locked;
    static IntPredicate refusedSlot = slot -> false;

    static ItemStack gun(PackMounts.Size size, String name, int rounds) {
        var gun = new ItemStack(Items.CROSSBOW);
        var data = new CompoundTag();
        data.putString("Size", size.name());
        data.putInt("GunCurrentAmmoCount", rounds);
        data.putBoolean("HasBulletInBarrel", true);
        data.putString("Sight", "test:sight_" + name);
        CustomData.set(DataComponents.CUSTOM_DATA, gun, data);
        gun.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        gun.setDamageValue(7);
        return gun;
    }

    static ItemStack rounds(String caliber, int count) {
        var rounds = new ItemStack(Items.PAPER, count);
        var data = new CompoundTag();
        data.putString("AmmoId", caliber);
        CustomData.set(DataComponents.CUSTOM_DATA, rounds, data);
        return rounds;
    }

    private static String text(ItemStack stack, String key) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString(key);
    }

    @Override
    public Optional<PackMounts.Size> size(ItemStack gun) {
        var size = text(gun, "Size");
        return gun.is(Items.CROSSBOW) && !size.isEmpty() ? Optional.of(PackMounts.Size.valueOf(size)) : Optional.empty();
    }

    @Override public boolean round(ItemStack stack) { return stack.is(Items.PAPER) && !text(stack, "AmmoId").isEmpty(); }

    @Override public boolean locked(ServerPlayer player) { return locked; }

    /** A slot that silently keeps what it has. Half a transfer would then double or lose the item. */
    @Override
    public void write(ServerPlayer player, int slot, ItemStack stack) {
        if (!refusedSlot.test(slot)) super.write(player, slot, stack);
    }

    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> PackHost.install(new FixturePackHost()));
    }
}
