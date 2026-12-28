package dev.afterfall;

import com.mojang.serialization.MapCodec;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.loot.IGlobalLootModifier;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

@Mod(Afterfall.MOD_ID)
public final class Afterfall {
    public static final String MOD_ID = "afterfall";

    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD_ID);
    private static final DeferredRegister<RecipeSerializer<?>> RECIPES =
            DeferredRegister.create(Registries.RECIPE_SERIALIZER, MOD_ID);
    private static final DeferredRegister<MapCodec<? extends IGlobalLootModifier>> LOOT =
            DeferredRegister.create(NeoForgeRegistries.Keys.GLOBAL_LOOT_MODIFIER_SERIALIZERS, MOD_ID);
    static final Supplier<BandageItem> BANDAGE = ITEMS.register("bandage", BandageItem::new);
    static final Supplier<RecipeSerializer<?>> CLOTH_SALVAGE = RECIPES.register("cloth_salvage",
            () -> new SimpleCraftingRecipeSerializer<>(ClothSalvage::new));

    public Afterfall(IEventBus bus, ModContainer container) {
        RoxyWardrobe.register(bus);
        ArmedSurvivors.register(bus);
        CommandBoard.register(bus,ITEMS);
        NeoForge.EVENT_BUS.addListener(BuildingSweep::register);
        NeoForge.EVENT_BUS.addListener(SupplyRuns::register);
        NeoForge.EVENT_BUS.addListener(RunRoster::register);
        NeoForge.EVENT_BUS.addListener(SupplyRuns::tick);
        LOOT.register("medical_supplies", () -> MedicalLoot.CODEC);
        LOOT.register(bus);
        ITEMS.register(bus);
        RECIPES.register(bus);
        NeoForge.EVENT_BUS.addListener(ArmedSurvivors::tick);
        NeoForge.EVENT_BUS.addListener(BulletImpact::knockback);
        NeoForge.EVENT_BUS.addListener(BulletImpact::damage);
        NeoForge.EVENT_BUS.addListener(Wounds::onDamage);
        NeoForge.EVENT_BUS.addListener(CivilianAlerts::onDamage);
        NeoForge.EVENT_BUS.addListener(SurvivalNeeds::tick);
        container.registerConfig(ModConfig.Type.COMMON, AfterfallConfig.SPEC);
        NeoForge.EVENT_BUS.addListener(OutbreakBroadcasts::tick);
        NeoForge.EVENT_BUS.addListener(OutbreakBroadcasts::register);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, EmergencyCare::villagerDeath);
        NeoForge.EVENT_BUS.addListener(EmergencyCare::interact);
    }
}
