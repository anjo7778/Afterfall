package dev.afterfall;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.registries.DeferredRegister;

final class PlateItem extends Item {
    enum Rating {
        REINFORCED(18, 1, 25, 15, Items.LEATHER),
        SOFT(28, 2, 38, 23, Items.RABBIT_HIDE),
        TACTICAL(40, 3, 52, 34, Items.COPPER_INGOT),
        CERAMIC(54, 4, 67, 42, Items.BRICK),
        ADVANCED(72, 5, 80, 55, Items.DIAMOND),
        COMPOSITE(94, 6, 90, 68, Items.NETHERITE_SCRAP);

        final int durability, weight, coverage, blunt;
        final Item repair;
        Supplier<PlateItem> item;

        Rating(int durability, int weight, int coverage, int blunt, Item repair) {
            this.durability = durability;
            this.weight = weight;
            this.coverage = coverage;
            this.blunt = blunt;
            this.repair = repair;
        }

        int level() { return ordinal() + 1; }
        ItemStack stack() { return new ItemStack(item.get()); }
    }

    static void register(DeferredRegister.Items items) {
        for (Rating rating : Rating.values())
            rating.item = items.register("plate_" + rating.level(), () -> new PlateItem(rating));
    }

    final Rating rating;
    private PlateItem(Rating rating) {
        super(new Properties().durability(rating.durability));
        this.rating = rating;
    }

    static ArmorZone selected(ItemStack stack) {
        return ArmorZone.read(stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString("Zone"));
    }

    static void select(ItemStack stack, ArmorZone zone) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString("Zone", zone.name()));
    }

    @Override public boolean isValidRepairItem(ItemStack stack, ItemStack ingredient) {
        return ingredient.is(rating.repair);
    }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.literal(selected(stack).label + " • " + (stack.getMaxDamage()-stack.getDamageValue())
                + "/" + stack.getMaxDamage() + " HP • Load " + rating.weight));
        lines.add(Component.literal("Coverage " + rating.coverage + "% • Blunt " + rating.blunt + "%"));
        lines.add(Component.literal("Usually stops (75%+): "+Ballistics.stops(rating,stack.getMaxDamage()-stack.getDamageValue())));
        lines.add(Component.literal("Crouch-use to cycle • Use to fit • /afterfall armor"));
        lines.add(Component.literal("Repair with ").append(rating.repair.getDescription()));
    }

    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (!AfterfallConfig.ALPHA1_OUTBREAK.get() || player.isSpectator()) return InteractionResultHolder.pass(stack);
        if (!level.isClientSide) {
            if (player.isShiftKeyDown()) {
                ArmorZone zone = selected(stack).next();
                select(stack, zone);
                player.displayClientMessage(Component.literal("Fit to " + zone.label), true);
            } else {
                ArmorRig.fit(player, player, selected(stack), stack);
            }
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    @Override public InteractionResult interactLivingEntity(ItemStack stack, Player player, LivingEntity target, InteractionHand hand) {
        if (!(target instanceof Survivor) || !AfterfallConfig.ALPHA1_OUTBREAK.get()) return InteractionResult.PASS;
        if (!player.level().isClientSide) ArmorRig.fit(player, target, selected(stack), stack);
        return InteractionResult.sidedSuccess(player.level().isClientSide);
    }
}
