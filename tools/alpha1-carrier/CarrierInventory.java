package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingConversionEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Measure where a named stack is observable. This probe never recovers items or defines a drop rule. */
@GameTestHolder(Afterfall.MOD_ID)
public final class CarrierInventory {
    private static final String LABEL = "TrialDressingBatch";
    private CarrierInventory() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "dispatch")
    public static void fullBagAndTurn(GameTestHelper h) {
        var level = h.getLevel();
        var outbreak = AfterfallConfig.ALPHA1_OUTBREAK;
        var disease = AfterfallConfig.INFECTION;
        h.assertTrue(level.getServer() instanceof GameTestServer && level.players().isEmpty()
                && !outbreak.get() && !disease.get(), "fresh isolated GameTest required");
        try {
            outbreak.set(true);
            disease.set(true);
            var cell = new BlockPos(2, 1, 2);
            h.setBlock(cell, Blocks.CHEST);
            var box = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(cell));
            var v = h.spawnWithNoFreeWill(EntityType.VILLAGER, 4, 2, 4);
            var sample = new ItemStack(Afterfall.BANDAGE.get());
            sample.set(DataComponents.CUSTOM_NAME, Component.literal(LABEL));
            var bag = v.getInventory();
            h.assertTrue(bag.isEmpty() && sample.getMaxStackSize() == 8, "unexpected inventory");
            for (int i = 1; i < bag.getContainerSize(); i++) bag.setItem(i, new ItemStack(Items.SHEARS));
            bag.setItem(0, sample.copyWithCount(6));
            box.setItem(0, sample.copyWithCount(5));
            box.setItem(1, new ItemStack(Afterfall.BANDAGE.get()));
            // A different component must not merge into a nearly filled slot.
            box.setItem(1, bag.addItem(box.removeItem(1, 1)));
            h.assertTrue(ItemStack.matches(box.getItem(1), new ItemStack(Afterfall.BANDAGE.get()))
                    && matching(bag, sample) == 6, "merged unrelated batch");
            box.setItem(0, bag.addItem(box.removeItem(0, 5)));
            h.assertTrue(matching(bag, sample) == 8 && matching(box, sample) == 3, "partial pickup");
            v.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.PAPER, 2));
            var frozen = v.saveWithoutId(new CompoundTag());
            h.assertTrue(frozen.toString().contains(LABEL), "cannot observe tag on carrier");
            v.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            var restored = EntityType.VILLAGER.create(level);
            restored.load(frozen);
            h.assertTrue(level.addFreshEntity(restored) && restored.getUUID().equals(v.getUUID())
                    && matching(restored.getInventory(), sample) == 8
                    && restored.getInventory().countItem(Items.SHEARS) == bag.getContainerSize() - 1
                    && matching(box, sample) == 3, "carrier restore");
            LogUtils.getLogger().info("AF_BAG RESTORED stored=8 left=3 baseline=11");
            observe(h, restored, sample, box);
            h.succeed();
        } finally {
            disease.set(false);
            outbreak.set(false);
        }
    }

    private static int matching(Container box, ItemStack example) {
        int count = 0;
        for (int k = 0; k < box.getContainerSize(); k++) {
            var stack = box.getItem(k);
            if (ItemStack.isSameItemSameComponents(stack, example)) count += stack.getCount();
        }
        return count;
    }

    private static void observe(GameTestHelper h, Villager source, ItemStack sample, Container box) {
        var level = h.getLevel();
        var area = new AABB(source.blockPosition()).inflate(5);
        h.assertTrue(Infection.expose(source, Exposure.BITE, EquipmentSlot.HEAD, 0), "exposure");
        for (int i = 1; i < Infection.ONSET; i++) Infection.second(source);
        h.assertTrue(Infection.remaining(source) == 1, "missing final second");
        var pairs = new ArrayList<LivingConversionEvent.Post>();
        Consumer<LivingConversionEvent.Post> post = event -> {
            if (event.getEntity() != source) return;
            pairs.add(event);
            LogUtils.getLogger().info("AF_BAG POST discarded={} sourceBag={} outcomeTagged={}",
                    source.getRemovalReason() == Entity.RemovalReason.DISCARDED,
                    matching(source.getInventory(), sample),
                    event.getOutcome().saveWithoutId(new CompoundTag()).toString().contains(LABEL));
        };
        NeoForge.EVENT_BUS.addListener(LivingConversionEvent.Post.class, post);
        try {
            Infection.second(source);
        } finally {
            NeoForge.EVENT_BUS.unregister(post);
        }
        h.assertTrue(pairs.size() == 1 && level.getEntity(source.getUUID()) == null
                && source.getRemovalReason() == Entity.RemovalReason.DISCARDED, "missing committed pair");
        var result = pairs.getFirst().getOutcome();
        h.assertTrue(result instanceof ZombieVillager && level.getEntity(result.getUUID()) == result
                && ItemStack.matches(result.getOffhandItem(), new ItemStack(Items.PAPER, 2))
                && source.getOffhandItem().isEmpty() && matching(box, sample) == 3, "equipment or cache changed");
        var snapshot = result.saveWithoutId(new CompoundTag());
        result.discard();
        var reopened = EntityType.ZOMBIE_VILLAGER.create(level);
        reopened.load(snapshot);
        h.assertTrue(level.addFreshEntity(reopened) && reopened.getUUID().equals(result.getUUID())
                && ItemStack.matches(reopened.getOffhandItem(), new ItemStack(Items.PAPER, 2)), "lost equipment");
        int drops = level.getEntitiesOfClass(ItemEntity.class, area).stream().map(ItemEntity::getItem)
                .filter(item -> ItemStack.isSameItemSameComponents(item, sample)).mapToInt(ItemStack::getCount).sum();
        h.assertTrue(drops <= 8 && level.getEntitiesOfClass(Villager.class, area).isEmpty(), "duplicate items or carrier");
        LogUtils.getLogger().info("AF_BAG OBSERVED sourceBag={} sourceLive=false paper=2 outcomeTagged={} restoredTagged={} nearbyDrops={} chest=3",
                matching(source.getInventory(), sample), snapshot.toString().contains(LABEL),
                reopened.saveWithoutId(new CompoundTag()).toString().contains(LABEL), drops);
    }
}
