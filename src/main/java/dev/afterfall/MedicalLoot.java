package dev.afterfall;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;
import net.neoforged.neoforge.common.loot.IGlobalLootModifier;
import net.neoforged.neoforge.common.loot.LootModifier;

/** Vanilla containers unpack their table once. Never revisit a generated inventory. */
final class MedicalLoot extends LootModifier {
    static final MapCodec<MedicalLoot> CODEC = RecordCodecBuilder.mapCodec(instance ->
            codecStart(instance).and(instance.group(
                    ResourceLocation.CODEC.listOf().fieldOf("tables").forGetter(m -> m.tables),
                    Codec.floatRange(0, 1).fieldOf("chance").forGetter(m -> m.chance)
            )).apply(instance, MedicalLoot::new));

    private final List<ResourceLocation> tables;
    private final float chance;

    private MedicalLoot(LootItemCondition[] conditions, List<ResourceLocation> tables, float chance) {
        super(conditions);
        this.tables = tables;
        this.chance = chance;
    }

    @Override
    protected ObjectArrayList<ItemStack> doApply(ObjectArrayList<ItemStack> loot, LootContext context) {
        if (AfterfallConfig.ALPHA1_OUTBREAK.get() && tables.contains(context.getQueriedLootTableId())
                && context.getRandom().nextFloat() < chance) {
            loot.add(new ItemStack(Afterfall.BANDAGE.get()));
        }
        return loot;
    }

    @Override
    public MapCodec<? extends IGlobalLootModifier> codec() {
        return CODEC;
    }
}
