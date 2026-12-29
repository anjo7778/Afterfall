package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("afterfall_provenance")
public final class ProvenanceCheck {
    private static List<ItemStack> roll(ServerLevel level, Cow cow) {
        var params = new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, cow.position())
                .withParameter(LootContextParams.THIS_ENTITY, cow)
                .withParameter(LootContextParams.DAMAGE_SOURCE, level.damageSources().generic())
                .create(LootContextParamSets.ENTITY);
        LogUtils.getLogger().info("AF_ORIGIN_ROLL tick={} dying={} baby={} burning={}",
                level.getGameTime(), cow.isDeadOrDying(), cow.isBaby(), cow.isOnFire());
        var result = level.getServer().reloadableRegistries().getLootTable(EntityType.COW.getDefaultLootTable())
                .getRandomItems(params, 71273L);
        for (var stack : result)
            LogUtils.getLogger().info("AF_ORIGIN_OUTPUT tick={} id={} count={} tracked={}",
                    level.getGameTime(), BuiltInRegistries.ITEM.getKey(stack.getItem()), stack.getCount(), tagged(stack));
        return result;
    }

    private static boolean tagged(ItemStack item) {
        return item.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag()
                .contains("afterfall:trial_food_v1");
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 35)
    public static void freshDrop(GameTestHelper h) {
        var level = h.getLevel();
        var table = level.getServer().reloadableRegistries().getLootTable(EntityType.COW.getDefaultLootTable());
        var ops = level.registryAccess().createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE);
        LogUtils.getLogger().info("AF_ORIGIN_TABLE ready={}", NewBeef.shape(
                net.minecraft.world.level.storage.loot.LootTable.DIRECT_CODEC.encodeStart(ops, table)));
        NewBeef.diagnose(level.registryAccess(), table);
        var cow = EntityType.COW.create(level);
        var baseline = roll(level, cow);
        h.assertTrue(baseline.stream().noneMatch(ProvenanceCheck::tagged), "Live context marked");
        cow.setHealth(0);
        long birth = level.getGameTime();
        var drops = roll(level, cow);
        h.assertTrue(baseline.size() == drops.size(), "Changed drop count");
        for (int i = 0; i < drops.size(); i++) {
            var item = drops.get(i);
            var expected = baseline.get(i);
            h.assertTrue(item.is(expected.getItem()), "Item ID mismatch at " + i);
            h.assertTrue(item.getCount() == expected.getCount(), "Item count mismatch at " + i);
            h.assertTrue(tagged(item) == item.is(Items.BEEF), "Provenance mismatch at " + i);
        }
        var meat = drops.stream().filter(s -> s.is(Items.BEEF)).findFirst().orElseThrow();
        var fresh = FridgeAging.read(meat);
        LogUtils.getLogger().info("AF_ORIGIN_CLOCK birth={} start={} through={} age={}",
                birth, fresh.history().startTick(), fresh.history().throughTick(), fresh.entryAge());
        h.assertTrue(fresh.entryAge() == 0, "Wrong initial age");
        h.assertTrue(fresh.history().equals(ColdStorageExposure.start(birth)), "Wrong initial clock");
        cow.igniteForSeconds(10);
        var cooked = roll(level, cow);
        h.assertTrue(cooked.stream().anyMatch(s -> s.is(Items.COOKED_BEEF))
                && cooked.stream().noneMatch(ProvenanceCheck::tagged), "Cooked loot changed");

        var pos = h.absolutePos(BlockPos.ZERO);
        var block = FridgeBlock.INSTANCE;
        level.setBlockAndUpdate(pos, block.defaultBlockState());
        block.setPlacedBy(level, pos, block.defaultBlockState(), null, new ItemStack(block));
        var store = (BarrelBlockEntity) level.getBlockEntity(pos);
        var legacy = new ItemStack(Items.BEEF, 2);
        var old = new ItemStack(Items.BEEF, 3);
        FridgeAging.enroll(old, 480, birth);
        var part = old.split(1);
        h.runAtTickTime(6, () -> {
            store.setItem(0, meat);
            store.setItem(1, legacy.copy());
            store.setItem(2, old);
            store.setItem(3, part);
        });
        h.runAtTickTime(11, () -> {
            var observed = FridgeAging.read(store.getItem(0));
            var history = observed.history();
            h.assertTrue(observed.entryAge() == 0 && history.startTick() == birth && history.unknownTicks() >= 4
                    && history.coldTicks() == 0 && history.warmTicks() > 0 && observed.age().minimumAge() > 0,
                    "Gap or warm exposure lost");
            var prior = FridgeAging.read(store.getItem(2));
            h.assertTrue(prior.entryAge() == 480 && prior.history().equals(history)
                    && FridgeAging.read(store.getItem(3)).equals(prior)
                    && ItemStack.matches(store.getItem(1), legacy), "Legacy or split stack changed");
            LogUtils.getLogger().info("AF_ORIGIN new={} gap={} warm={} prior={} unknown=untouched cooked=untouched",
                    meat.getCount(), history.unknownTicks(), history.warmTicks(), prior.entryAge());
            h.succeed();
        });
    }
}
