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
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.common.loot.IGlobalLootModifier;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

@Mod(Afterfall.MOD_ID)
public final class Afterfall {
    public static final String MOD_ID = "afterfall";

    private static final DeferredRegister<net.minecraft.world.level.block.Block> LIGHTS = DeferredRegister.create(Registries.BLOCK, MOD_ID);
    static final Supplier<Beam> BEAM = LIGHTS.register("beam", Beam::new);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD_ID);
    private static final DeferredRegister<RecipeSerializer<?>> RECIPES =
            DeferredRegister.create(Registries.RECIPE_SERIALIZER, MOD_ID);
    private static final DeferredRegister<MapCodec<? extends IGlobalLootModifier>> LOOT =
            DeferredRegister.create(NeoForgeRegistries.Keys.GLOBAL_LOOT_MODIFIER_SERIALIZERS, MOD_ID);
    static final Supplier<FieldTerminal> TERMINAL = ITEMS.register("field_terminal", FieldTerminal::new);
    static final Supplier<GasMask> GAS_MASK = ITEMS.register("gas_mask", GasMask::new);
    static final Supplier<BandageItem> BANDAGE = ITEMS.register("bandage", BandageItem::new);
    static final Supplier<RecipeSerializer<?>> CLOTH_SALVAGE = RECIPES.register("cloth_salvage",
            () -> new SimpleCraftingRecipeSerializer<>(ClothSalvage::new));

    static final Supplier<SuppressantItem> SUPPRESSANT = ITEMS.register("suppressant", SuppressantItem::new);
    static final Supplier<RecipeSerializer<?>> SUPPRESSANT_RECIPE = RECIPES.register("suppressant",
            () -> new SimpleCraftingRecipeSerializer<>(SuppressantRecipe::new));

    public Afterfall(IEventBus bus, ModContainer container) {
        Population.register(bus);
        bus.addListener(PlateSync::register);
        bus.addListener(RescueSync::register);
        NeoForge.EVENT_BUS.addListener(RescueSync::tracking);
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> RescueSync.self(event.getEntity()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerRespawnEvent event) -> RescueSync.self(event.getEntity()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> RescueSync.self(event.getEntity()));
        NeoForge.EVENT_BUS.addListener(PlateSync::tracking);
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> PlateSync.self(event.getEntity()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerRespawnEvent event) -> PlateSync.self(event.getEntity()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> PlateSync.self(event.getEntity()));
        LOOT.register("medical_supplies", () -> MedicalLoot.CODEC);
        LOOT.register(bus);
        LIGHTS.register(bus);
        RoadBed.register(bus,ITEMS);
        Rover.register(ITEMS);
        PlateItem.register(ITEMS);
        Firearm.register(ITEMS);
        ITEMS.register(bus);
        NeoForge.EVENT_BUS.addListener(ArmorRig::damage);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, InfectedAnatomy::adjust);
        NeoForge.EVENT_BUS.addListener(InfectedAnatomy::recordHit);
        NeoForge.EVENT_BUS.addListener(BloomAnatomy::hit);
        NeoForge.EVENT_BUS.addListener(PlantAnatomy::hit);
        NeoForge.EVENT_BUS.addListener(GutmawAnatomy::hit);
        NeoForge.EVENT_BUS.addListener(CarrionHound::hit);
        NeoForge.EVENT_BUS.addListener(Pallbearer::hit);
        NeoForge.EVENT_BUS.addListener(KnellbackAnatomy::damage);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH,KnellbackAnatomy::lastBeat);
        NeoForge.EVENT_BUS.addListener(ArmorRig::drops);
        RECIPES.register(bus);
        NeoForge.EVENT_BUS.addListener(Wounds::onDamage);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, ZombieHearing::onNoise);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, Knellback::onNoise);
        NeoForge.EVENT_BUS.addListener(Infection::onDamage);
        NeoForge.EVENT_BUS.addListener(Infection::releaseBrokenGrabs);
        NeoForge.EVENT_BUS.addListener(Infection::tickVillager);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, Infection::onKill);
        NeoForge.EVENT_BUS.addListener(SuppressantItem::interact);
        NeoForge.EVENT_BUS.addListener(CivilianAlerts::onDamage);
        NeoForge.EVENT_BUS.addListener(SurvivalNeeds::tick);
        container.registerConfig(ModConfig.Type.COMMON, AfterfallConfig.SPEC);
        NeoForge.EVENT_BUS.addListener(OutbreakBroadcasts::tick);
        NeoForge.EVENT_BUS.addListener(OutbreakBroadcasts::register);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, EmergencyCare::villagerDeath);
        NeoForge.EVENT_BUS.addListener(EmergencyCare::interact);
    }
}
