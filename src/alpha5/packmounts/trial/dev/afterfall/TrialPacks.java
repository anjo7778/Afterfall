package dev.afterfall;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Equipable;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * Packs for the trial, worn in the ordinary chest slot. Minecraft then saves and drops them and shows them to everyone nearby, for
 * players and mobs alike. Leave this folder out of a private build, which has its own packs. The names differ from its names on
 * purpose.
 */
public final class TrialPacks extends Item implements Equipable {
    private static final Map<PackMounts.Pack, Item> ITEMS = new EnumMap<>(PackMounts.Pack.class);

    private final PackMounts.Pack kind;

    private TrialPacks(PackMounts.Pack kind) {
        super(new Properties().stacksTo(1));
        this.kind = kind;
    }

    static ItemStack create(PackMounts.Pack kind) {
        return new ItemStack(ITEMS.get(kind));
    }

    /** For a guard. The pack always drops with it, otherwise its guns would be gone. */
    static void wear(Mob mob, ItemStack pack) {
        mob.setItemSlot(EquipmentSlot.CHEST, pack);
        mob.setGuaranteedDrop(EquipmentSlot.CHEST);
    }

    @Override
    public EquipmentSlot getEquipmentSlot() {
        return EquipmentSlot.CHEST;
    }

    /** Not Minecraft's own swap, which leaves a copy in the hand in creative mode, here with the guns. Never replaces armor. */
    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        var held = player.getItemInHand(hand);
        if (!player.getItemBySlot(EquipmentSlot.CHEST).isEmpty()) return InteractionResultHolder.fail(held);
        player.setItemSlot(EquipmentSlot.CHEST, held.copyAndClear());
        return InteractionResultHolder.sidedSuccess(ItemStack.EMPTY, level.isClientSide());
    }

    /** A loaded pack does not go into bundles or shulker boxes. */
    @Override
    public boolean canFitInsideContainerItems(ItemStack stack) {
        return !PackMounts.loaded(stack);
    }

    @Override
    public void appendHoverText(ItemStack pack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.translatable("tooltip.afterfall.trial_pack.mounts", kind.mounts));
        for (var gun : PackMounts.guns(pack)) if (!gun.isEmpty()) lines.add(gun.getHoverName());
    }

    /** Vanilla slots and field magazines. Only what a gun and a round are is left to the weapon mod. */
    abstract static class Host implements PackHost {
        /** Inventory counts the armor from the feet, after 36 ordinary slots. */
        private static final int CHEST = 36 + EquipmentSlot.CHEST.getIndex(), OFFHAND = 40;

        @Override public ItemStack worn(LivingEntity wearer) { return wearer.getItemBySlot(EquipmentSlot.CHEST); }

        @Override public boolean drawsPack() { return false; }

        @Override public int packSlot() { return CHEST; }

        @Override public ItemStack read(ServerPlayer player, int slot) { return player.getInventory().getItem(slot); }

        @Override public void write(ServerPlayer player, int slot, ItemStack stack) { player.getInventory().setItem(slot, stack); }

        /** The open menu and the equipment are compared in every tick anyway. */
        @Override public void sync(ServerPlayer player) { player.getInventory().setChanged(); }

        @Override
        public Optional<PackMounts.Pack> kind(ItemStack pack) {
            return pack.getItem() instanceof TrialPacks item ? Optional.of(item.kind) : Optional.empty();
        }

        /** The trial has no rig. This stands for a swap of one second. */
        @Override public int rigSwapTicks() { return 20; }

        @Override public IntStream storage(ServerPlayer player) {
            return IntStream.concat(IntStream.range(0, 36), IntStream.of(OFFHAND));
        }

        @Override public boolean round(ItemStack stack) { return stack.is(FieldMagazine.ROUNDS); }

        @Override public boolean magazine(ItemStack stack) { return stack.getItem() instanceof FieldMagazine; }

        /** Armory unchanged, on the stacks themselves, as the field magazine does it. */
        @Override
        public void load(ItemStack magazine, ItemStack loose) {
            new Armory(new SimpleContainer(ItemStack.EMPTY, magazine, loose), magazine.getItem(), loose.getItem(),
                    FieldMagazine.CAPACITY).fill(1);
        }

        /** Placeholders that only show that the sum is right. No measured weight and no balance. */
        @Override
        public long grams(ItemStack stack) {
            if (round(stack)) return 12L * stack.getCount();
            return size(stack).map(size -> switch (size) {
                case COMPACT -> 1_000L;
                case LONG -> 3_500L;
                case HEAVY -> 7_000L;
            }).orElse(500L) * stack.getCount();
        }
    }

    @EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        private Setup() {}

        @SubscribeEvent
        public static void register(RegisterEvent event) {
            event.register(Registries.ITEM, helper -> {
                for (var kind : PackMounts.Pack.values()) {
                    var item = new TrialPacks(kind);
                    ITEMS.put(kind, item);
                    helper.register(PackMounts.id("trial_" + kind.id), item);
                }
            });
        }

        @SubscribeEvent
        public static void tab(BuildCreativeModeTabContentsEvent event) {
            if (event.getTabKey() == CreativeModeTabs.COMBAT) ITEMS.values().forEach(event::accept);
        }
    }
}
