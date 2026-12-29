package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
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

    @SubscribeEvent
    public static void loaded(LootTableLoadEvent event) {
        if (!COW.equals(event.getName())) return;
        trace("cow load");
        var ops = event.getRegistries().createSerializationContext(JsonOps.INSTANCE);
        var original = event.getTable();
        var json = LootTable.DIRECT_CODEC.encodeStart(ops, original).result().orElse(null);
        if (json == null || !json.isJsonObject()) { trace("encode failed"); return; }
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
                    if (!VANILLA.contains(id)) { trace("unsupported " + id); return; }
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
