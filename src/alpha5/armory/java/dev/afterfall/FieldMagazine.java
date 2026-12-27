package dev.afterfall;

import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.SimpleContainer;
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
 * Carries rounds of one kind. Handled in the inventory like a bundle: right-click it with rounds to fill it, or with an
 * empty cursor to take them out. The weapon mod then reloads from the loose rounds with its own controls.
 *
 * <p>Magazine and rounds stay in the same inventory, so Minecraft saves both together.
 */
public final class FieldMagazine extends Item {
    static final int CAPACITY = 30;
    /** Rounds of the supported weapon mods. */
    static final TagKey<Item> ROUNDS = ItemTags.create(id("magazine_rounds"));

    private FieldMagazine() {
        super(new Properties().stacksTo(1));
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, path);
    }

    private static ItemStack contents(ItemStack magazine) {
        return magazine.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne();
    }

    /** Rounds that stack to less fill a magazine earlier. One loaded before its rounds' limit dropped counts as full. */
    private static int limit(ItemStack loaded) {
        if (loaded.isEmpty()) return CAPACITY;
        return Math.max(loaded.getCount(), Math.min(CAPACITY, loaded.getMaxStackSize()));
    }

    private Armory armory(ItemStack magazine, ItemStack rounds) {
        // The stacks themselves, not copies. Unlike setItem, this constructor never cuts a stack down.
        var tray = new SimpleContainer(ItemStack.EMPTY, magazine, rounds);
        return new Armory(tray, this, rounds.getItem(), CAPACITY);
    }

    @Override
    public boolean overrideOtherStackedOnMe(ItemStack magazine, ItemStack cursor, Slot slot, ClickAction action,
                                            Player player, SlotAccess access) {
        if (action != ClickAction.SECONDARY || !AfterfallConfig.ALPHA5_LOGISTICS.get()
                || !slot.allowModification(player)) return false;
        if (cursor.isEmpty()) {
            var loaded = contents(magazine);
            // An empty magazine is picked up as usual. So is one holding a magazine, which only commands can make.
            if (loaded.isEmpty() || loaded.is(this)) return false;
            var taken = armory(magazine, loaded).unpack(loaded.getCount());
            if (taken.isEmpty()) return false;
            access.set(taken);
            player.playSound(SoundEvents.BUNDLE_REMOVE_ONE, 0.8F, 1);
            return true;
        }
        if (!cursor.is(ROUNDS) || cursor.is(this)) return false;
        if (armory(magazine, cursor).fill(CAPACITY) > 0) player.playSound(SoundEvents.BUNDLE_INSERT, 0.8F, 1);
        // Also when nothing fits, so a full magazine is not swapped with the rounds by accident.
        return true;
    }

    @Override
    public void appendHoverText(ItemStack magazine, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        var loaded = contents(magazine);
        if (!loaded.isEmpty()) lines.add(loaded.getHoverName());
        lines.add(Component.translatable("tooltip.afterfall.field_magazine.count", loaded.getCount(), limit(loaded)));
        lines.add(Component.translatable("tooltip.afterfall.field_magazine.use"));
    }

    @Override
    public boolean isBarVisible(ItemStack magazine) {
        return !contents(magazine).isEmpty();
    }

    @Override
    public int getBarWidth(ItemStack magazine) {
        var loaded = contents(magazine);
        return Math.clamp(Math.round(13F * loaded.getCount() / limit(loaded)), 1, 13);
    }

    @Override
    public int getBarColor(ItemStack magazine) {
        return 0xC9A227;
    }

    @EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        private static FieldMagazine item;

        private Setup() {}

        @SubscribeEvent
        public static void register(RegisterEvent event) {
            event.register(Registries.ITEM, id("field_magazine"), () -> item = new FieldMagazine());
        }

        @SubscribeEvent
        public static void tab(BuildCreativeModeTabContentsEvent event) {
            if (event.getTabKey() == CreativeModeTabs.COMBAT) event.accept(item);
        }
    }
}
