package dev.afterfall;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.SlotAccess;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickAction;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * A finite reserve of one kind of round, handled in the inventory like the field magazine. It starts empty and only ever holds
 * rounds that were loose before.
 *
 * <p>It is deliberately no ammo box of the weapon mod: TaCZ reloads from items that implement its own IAmmo and IAmmoBox. This one
 * implements neither, so a reload in combat cannot use it past the magazines.
 */
public final class ReserveBox extends Item {
    static final int LIMIT = 100_000;

    /** One round as it was, and how many of them. A slot cannot cut the number down like an oversized stack. */
    record Reserve(ItemContainerContents sample, int count) {
        static final Codec<Reserve> CODEC = RecordCodecBuilder.create(fields -> fields.group(
                ItemContainerContents.CODEC.fieldOf("round").forGetter(Reserve::sample),
                Codec.intRange(1, LIMIT).fieldOf("count").forGetter(Reserve::count)).apply(fields, Reserve::new));
        static final StreamCodec<RegistryFriendlyByteBuf, Reserve> STREAM = StreamCodec.composite(
                ItemContainerContents.STREAM_CODEC, Reserve::sample, ByteBufCodecs.VAR_INT, Reserve::count, Reserve::new);
    }

    private static DataComponentType<Reserve> type;
    private static final ReserveBox[] BOXES = new ReserveBox[PackConfig.PROPOSED.length];

    private final int size;

    private ReserveBox(int size) {
        super(new Properties().stacksTo(1));
        this.size = size;
    }

    int capacity() {
        return PackConfig.CAPACITY[size].get();
    }

    static ItemStack empty(int size) {
        return new ItemStack(BOXES[size]);
    }

    static int count(ItemStack box) {
        var held = box.get(type);
        return held == null ? 0 : held.count;
    }

    /** One round of the kind inside, or an empty stack. */
    static ItemStack round(ItemStack box) {
        var held = box.get(type);
        return held == null ? ItemStack.EMPTY : held.sample.copyOne();
    }

    /** Moves as many of the loose rounds as fit and returns their number. Another kind needs an empty box. */
    static int put(ItemStack box, ItemStack loose) {
        var host = PackHost.current();
        if (host == null || !(box.getItem() instanceof ReserveBox item) || box.getCount() != 1 || loose.isEmpty()
                || !host.round(loose)) return 0;
        var round = round(box);
        if (!round.isEmpty() && !ItemStack.isSameItemSameComponents(round, loose)) return 0;
        int have = count(box);
        int moved = Math.min(loose.getCount(), item.capacity() - have);
        if (moved <= 0) return 0;
        set(box, loose, have + moved);
        loose.shrink(moved);
        return moved;
    }

    /** At most one ordinary stack at a time. */
    static ItemStack take(ItemStack box, int wanted) {
        var round = round(box);
        if (round.isEmpty() || wanted <= 0 || box.getCount() != 1) return ItemStack.EMPTY;
        int have = count(box), taken = Math.min(have, Math.min(wanted, round.getMaxStackSize()));
        set(box, round, have - taken);
        return round.copyWithCount(taken);
    }

    private static void set(ItemStack box, ItemStack round, int count) {
        // Without the component an emptied box is equal to a new one and takes any kind.
        if (count == 0) box.remove(type);
        else box.set(type, new Reserve(ItemContainerContents.fromItems(List.of(round.copyWithCount(1))), count));
    }

    @Override
    public boolean overrideOtherStackedOnMe(ItemStack box, ItemStack cursor, Slot slot, ClickAction action, Player player,
                                            SlotAccess access) {
        if (action != ClickAction.SECONDARY || !AfterfallConfig.ALPHA5_LOGISTICS.get() || !slot.allowModification(player))
            return false;
        if (cursor.isEmpty()) {
            var taken = take(box, Integer.MAX_VALUE);
            // An empty box is picked up as usual.
            if (taken.isEmpty()) return false;
            access.set(taken);
            player.playSound(SoundEvents.BUNDLE_REMOVE_ONE, 0.8F, 1);
            return true;
        }
        var host = PackHost.current();
        if (host == null || !host.round(cursor)) return false;
        if (put(box, cursor) > 0) player.playSound(SoundEvents.BUNDLE_INSERT, 0.8F, 1);
        // Also when nothing fits, so a full box is not swapped with the rounds by accident.
        return true;
    }

    /** The label. Only here, because the weapon mod may look up the name of a round on the client. */
    @Override
    public void appendHoverText(ItemStack box, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        var round = round(box);
        lines.add(round.isEmpty() ? Component.translatable("tooltip.afterfall.reserve_box.empty") : round.getHoverName());
        // The first tooltips are built for the search before the settings are certain to be there.
        int capacity = PackConfig.SPEC.isLoaded() ? capacity() : PackConfig.PROPOSED[size];
        lines.add(Component.translatable("tooltip.afterfall.reserve_box.count", count(box), capacity));
        lines.add(Component.translatable("tooltip.afterfall.reserve_box.use"));
    }

    @Override
    public boolean isBarVisible(ItemStack box) {
        return count(box) > 0;
    }

    @Override
    public int getBarWidth(ItemStack box) {
        return Math.clamp(Math.round(13F * count(box) / capacity()), 1, 13);
    }

    @Override
    public int getBarColor(ItemStack box) {
        return 0xC9A227;
    }

    @EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        private Setup() {}

        @SubscribeEvent
        public static void register(RegisterEvent event) {
            event.register(Registries.DATA_COMPONENT_TYPE, PackMounts.id("reserve"), () -> type =
                    DataComponentType.<Reserve>builder().persistent(Reserve.CODEC).networkSynchronized(Reserve.STREAM).build());
            event.register(Registries.ITEM, helper -> {
                for (int size = 0; size < BOXES.length; size++)
                    helper.register(PackMounts.id("reserve_box_" + (size + 1)), BOXES[size] = new ReserveBox(size));
            });
        }

        /** Empty ones. No recipe and no loot holds them. */
        @SubscribeEvent
        public static void tab(BuildCreativeModeTabContentsEvent event) {
            if (event.getTabKey() == CreativeModeTabs.COMBAT) for (var box : BOXES) event.accept(box);
        }
    }
}
