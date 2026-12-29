package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.google.gson.JsonObject;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryCodecs;
import net.minecraft.core.Registry;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import java.util.Optional;
import net.minecraft.resources.RegistryFixedCodec;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.storage.loot.LootPool;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.entries.LootPoolEntryType;
import net.minecraft.world.level.storage.loot.entries.LootPoolSingletonContainer;
import net.minecraft.world.level.storage.loot.functions.LootItemFunction;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.LootTableLoadEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/** Optional source module. Only this entry's own new stack may acquire an initial age. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class NewBeef extends LootPoolSingletonContainer {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, "new_beef");
    private static final ResourceLocation COW = ResourceLocation.withDefaultNamespace("entities/cow");
    private static final MapCodec<NewBeef> CODEC = RecordCodecBuilder.mapCodec(
            instance -> singletonFields(instance).apply(instance, NewBeef::new));
    private static final LootPoolEntryType TYPE = new LootPoolEntryType(CODEC);
    private static final Set<String> VANILLA = Set.of("minecraft:set_count", "minecraft:furnace_smelt",
            "minecraft:enchanted_count_increase");

    private static void trace(String stage) {
        if ("github-hosted".equals(System.getenv("AF_ORIGIN")))
            LogUtils.getLogger().info("AF_ORIGIN_TABLE {}", stage);
    }

    // Never print decoder messages, partial results, registry values or encoded loot.
    private static String category(DataResult<?> result) {
        if (result.error().isEmpty()) return "ok";
        var message = result.error().get().message().toLowerCase(java.util.Locale.ROOT);
        String reason = message.contains("not valid in current registry set") || message.contains("not valid in current")
                ? "foreign-owner" : message.contains("unbound") ? "unbound"
                : message.contains("can't access registry") || message.contains("cannot access registry")
                ? "missing-registry" : message.contains("unknown registry") ? "unknown-registry-key"
                : message.contains("not registered") || message.contains("unregistered") ? "unregistered"
                : message.contains("direct holder") || message.contains("reference") ? "holder-reference"
                : message.contains("conditional") ? "conditional" : "other";
        String binding = message.contains("smelts_loot") ? "smelts-tag"
                : message.contains("looting") ? "looting" : message.contains("minecraft:enchantment") ? "enchantment"
                : message.contains("minecraft:beef") ? "beef" : message.contains("minecraft:leather") ? "leather"
                : message.contains("minecraft:item") ? "item" : message.contains("holder") ? "holder" : "unspecified";
        return reason + "/" + binding;
    }

    static void diagnose(HolderLookup.Provider provider, LootTable table) {
        if (!"github-hosted".equals(System.getenv("AF_ORIGIN"))) return;
        var ops = provider.createSerializationContext(JsonOps.INSTANCE);
        for (var name : List.of("pool0", "pool1")) {
            var pool = table.getPool(name);
            trace(name + "=" + (pool == null ? "absent" : category(LootPool.CODEC.encodeStart(ops, pool))));
        }
        var lookup = provider.lookup(Registries.ENCHANTMENT);
        var looting = lookup.flatMap(reg -> reg.get(Enchantments.LOOTING));
        var smelts = lookup.flatMap(reg -> reg.get(EnchantmentTags.SMELTS_LOOT));
        trace("enchantments=" + (lookup.isPresent() ? "present" : "absent")
                + " looting=" + looting.map(ref -> category(RegistryFixedCodec.create(Registries.ENCHANTMENT)
                        .encodeStart(ops, ref))).orElse("absent")
                + " smelts=" + smelts.map(set -> category(RegistryCodecs.homogeneousList(Registries.ENCHANTMENT)
                        .encodeStart(ops, set))).orElse("absent"));
        trace("beef=" + category(RegistryFixedCodec.create(Registries.ITEM).encodeStart(ops, Items.BEEF.builtInRegistryHolder()))
                + " leather=" + category(RegistryFixedCodec.create(Registries.ITEM).encodeStart(ops, Items.LEATHER.builtInRegistryHolder())));
    }

    static String shape(DataResult<com.google.gson.JsonElement> result) {
        if (result.error().isPresent()) return "codec-error/" + category(result);
        var value = result.result().orElse(null);
        return value == null ? "missing" : value.isJsonObject() ? "object" : value.isJsonArray() ? "array"
                : value.isJsonNull() ? "null" : "primitive";
    }

    private static boolean hasFunctions(JsonObject object) {
        return object.has("functions") && (!object.get("functions").isJsonArray()
                || object.getAsJsonArray("functions").size() != 0);
    }

    private NewBeef(int weight, int quality, List<LootItemCondition> conditions, List<LootItemFunction> functions) {
        super(weight, quality, conditions, functions);
    }

    @EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
    public static final class Registration {
        @SubscribeEvent
        public static void register(RegisterEvent event) {
            event.register(Registries.LOOT_POOL_ENTRY_TYPE, ID, () -> TYPE);
        }
    }

    @Override public LootPoolEntryType getType() { return TYPE; }

    @Override
    protected void createItemStack(Consumer<ItemStack> output, LootContext context) {
        var beef = new ItemStack(Items.BEEF);
        var source = context.getParamOrNull(LootContextParams.DAMAGE_SOURCE);
        if (context.getParamOrNull(LootContextParams.THIS_ENTITY) instanceof Cow cow
                && cow.getType() == EntityType.COW && cow.isDeadOrDying() && !cow.isBaby()
                && !cow.isOnFire() && source != null && !source.is(DamageTypeTags.IS_FIRE))
            FridgeAging.enroll(beef, 0, context.getLevel().getGameTime());
        if ("github-hosted".equals(System.getenv("AF_ORIGIN")))
            LogUtils.getLogger().info("AF_ORIGIN_ENTRY tick={} source={} fire={} enrolled={}",
                    context.getLevel().getGameTime(), source != null,
                    source != null && source.is(DamageTypeTags.IS_FIRE), beef.has(net.minecraft.core.component.DataComponents.CUSTOM_DATA));
        output.accept(beef);
    }

    // Reload delegates can resolve pending tags but the parent owns the referenced holders.
    // Keep the event getter and its lifecycle for both directions of the exact round trip.
    private record LoadLookup(HolderLookup.Provider provider) implements RegistryOps.RegistryInfoLookup {
        @Override
        public <T> Optional<RegistryOps.RegistryInfo<T>> lookup(ResourceKey<? extends Registry<? extends T>> key) {
            return provider.<T>lookup(key).map(getter -> {
                HolderLookup.RegistryLookup<T> owner = getter;
                for (int depth = 0; depth < 8 && owner instanceof HolderLookup.RegistryLookup.Delegate<T> delegate; depth++) {
                    var parent = delegate.parent();
                    if (!key.equals(parent.key()) || parent == owner) break;
                    owner = parent;
                }
                return new RegistryOps.RegistryInfo<>(owner, getter, getter.registryLifecycle());
            });
        }
    }

    @SubscribeEvent
    public static void loaded(LootTableLoadEvent event) {
        if (!COW.equals(event.getName())) return;
        trace("cow load");
        var original = event.getTable();
        if (original.isFrozen()) { trace("frozen"); return; }
        var ops = RegistryOps.create(JsonOps.INSTANCE, new LoadLookup(event.getRegistries()));
        var encoded = LootTable.DIRECT_CODEC.encodeStart(ops, original);
        var json = encoded.result().orElse(null);
        if (json == null || !json.isJsonObject()) {
            if ("github-hosted".equals(System.getenv("AF_ORIGIN"))) {
                trace("load=" + shape(encoded));
                diagnose(event.getRegistries(), original);
            }
            return;
        }
        var table = json.getAsJsonObject();
        if (!table.has("pools") || hasFunctions(table)) { trace("table shape"); return; }
        JsonObject target = null;
        for (var value : table.getAsJsonArray("pools")) {
            var pool = value.getAsJsonObject();
            if (!pool.has("entries")) continue;
            for (var element : pool.getAsJsonArray("entries")) {
                var entry = element.getAsJsonObject();
                if (!entry.has("name") || !entry.get("name").isJsonPrimitive()
                        || !"minecraft:beef".equals(entry.get("name").getAsString())) continue;
                if (target != null || hasFunctions(pool) || !"minecraft:item".equals(entry.get("type").getAsString())) {
                    trace("duplicate, pool functions or non-item");
                    return;
                }
                if (entry.has("functions")) for (var function : entry.getAsJsonArray("functions")) {
                    if (!function.isJsonObject() || !function.getAsJsonObject().has("function")
                            || !function.getAsJsonObject().get("function").isJsonPrimitive()) {
                        trace("function shape");
                        return;
                    }
                    String id = function.getAsJsonObject().get("function").getAsString();
                    if (!VANILLA.contains(id)) { trace("unsupported function"); return; }
                }
                target = entry;
            }
        }
        if (target == null) { trace("no beef entry"); return; }
        // Keep conditions, rolls, counts, smelting and random sequence exactly as encoded.
        target.remove("name");
        target.addProperty("type", ID.toString());
        var updated = LootTable.DIRECT_CODEC.parse(ops, table).result().orElse(null);
        if (updated == null) { trace("decode failed"); return; }
        if (!table.equals(LootTable.DIRECT_CODEC.encodeStart(ops, updated).result().orElse(null))) {
            trace("round trip changed");
            return;
        }
        if (original.getLootTableId() != null) updated.setLootTableId(original.getLootTableId());
        event.setTable(updated);
        trace("installed");
    }
}
