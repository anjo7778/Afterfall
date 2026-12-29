package dev.afterfall;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;

/**
 * Test only. The trial's slots and four more inside a pouch that lies loose in the inventory. The pouch is a saddle with Minecraft's
 * container data, so nothing new is registered. It says nothing about private pouches and their rules.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class PouchHost extends TrialPacks.Host {
    /** The first slot number inside the pouch, and how many there are. */
    static final int INSIDE = 100, SLOTS = 4;
    /** A slot that silently keeps what it has, or -1. Set and cleared inside one check. */
    static int refused = -1;

    static ItemStack pouch(ItemStack... contents) {
        var pouch = new ItemStack(Items.SADDLE);
        pouch.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(contents)));
        return pouch;
    }

    /** A round is paper with TaCZ's AmmoId text, as in PM1. */
    static ItemStack rounds(String caliber, int count) {
        var rounds = new ItemStack(Items.PAPER, count);
        var data = new CompoundTag();
        data.putString("AmmoId", caliber);
        CustomData.set(DataComponents.CUSTOM_DATA, rounds, data);
        return rounds;
    }

    /** Copies of all four slots. */
    static List<ItemStack> contents(ItemStack pouch) {
        var all = new ArrayList<>(pouch.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).stream().toList());
        while (all.size() < SLOTS) all.add(ItemStack.EMPTY);
        return all;
    }

    /** The stack itself. Looked up every time, because the player may move or drop the pouch. */
    private static ItemStack find(ServerPlayer player) {
        for (int slot = 0; slot < 36; slot++)
            if (player.getInventory().getItem(slot).is(Items.SADDLE)) return player.getInventory().getItem(slot);
        return ItemStack.EMPTY;
    }

    @Override
    public IntStream storage(ServerPlayer player) {
        return find(player).isEmpty() ? super.storage(player)
                : IntStream.concat(super.storage(player), IntStream.range(INSIDE, INSIDE + SLOTS));
    }

    @Override
    public ItemStack read(ServerPlayer player, int slot) {
        return slot < INSIDE ? super.read(player, slot) : contents(find(player)).get(slot - INSIDE);
    }

    @Override
    public void write(ServerPlayer player, int slot, ItemStack stack) {
        if (slot == refused) return;
        if (slot < INSIDE) {
            super.write(player, slot, stack);
            return;
        }
        var pouch = find(player);
        if (pouch.isEmpty()) return;
        var all = contents(pouch);
        all.set(slot - INSIDE, stack);
        pouch.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(all));
    }

    @Override public Optional<PackMounts.Size> size(ItemStack gun) { return Optional.empty(); }

    @Override public boolean locked(ServerPlayer player) { return false; }

    @Override
    public boolean round(ItemStack stack) {
        return stack.is(Items.PAPER) && stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().contains("AmmoId");
    }

    /** The opened pouch, then the 36 ordinary slots. */
    static final class Menu extends AbstractContainerMenu {
        /** @param copies the mistake of the control: a slot that hands out copies, as the container data does by itself */
        Menu(Player player, ItemStack pouch, boolean copies) {
            super(null, 1);
            var tray = new SimpleContainer(contents(pouch).toArray(ItemStack[]::new)) {
                @Override
                public ItemStack getItem(int slot) {
                    return copies ? super.getItem(slot).copy() : super.getItem(slot);
                }

                /** A click on a box changes the box itself. Minecraft reports that here and nowhere else. */
                @Override
                public void setChanged() {
                    super.setChanged();
                    pouch.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(getItems()));
                }
            };
            for (int slot = 0; slot < SLOTS; slot++) addSlot(new Slot(tray, slot, 0, 0) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    return stack.getItem() instanceof ReserveBox || stack.getItem() instanceof FieldMagazine;
                }
            });
            for (int slot = 0; slot < 36; slot++) addSlot(new Slot(player.getInventory(), slot, 0, 0));
        }

        @Override public ItemStack quickMoveStack(Player player, int slot) { return ItemStack.EMPTY; }

        @Override public boolean stillValid(Player player) { return true; }
    }

    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> PackHost.install(new PouchHost()));
    }
}
