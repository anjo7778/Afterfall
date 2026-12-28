package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingConversionEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Synthetic equipment and a request marker. No guard adapter or gun provider is loaded. */
@GameTestHolder(Afterfall.MOD_ID)
public final class RejectedSoldierGameTest {
    private static final String MARKER = "AfterfallTestRequest";

    private static List<ItemStack> inventory(Responder soldier) {
        var items = new ArrayList<ItemStack>();
        for (var slot : EquipmentSlot.values()) items.add(soldier.getItemBySlot(slot).copy());
        var bag = soldier.getInventory();
        for (int i = 0; i < bag.getContainerSize(); i++) items.add(bag.getItem(i).copy());
        return items;
    }

    private record Snapshot(UUID id, UUID request, float health, List<ItemStack> items) {
        void check(GameTestHelper h, Responder soldier) {
            h.assertTrue(h.getLevel().getEntity(id) == soldier && soldier.getUUID().equals(id)
                    && soldier.isAlive() && soldier.getHealth() == health
                    && Infection.remaining(soldier) == 1 && Infection.offDuty(soldier), "lost original soldier");
            h.assertTrue(soldier.getPersistentData().hasUUID(MARKER)
                    && request.equals(soldier.getPersistentData().getUUID(MARKER)), "changed request marker");
            var now = inventory(soldier);
            h.assertTrue(items.size() == now.size(), "inventory size changed");
            for (int i = 0; i < items.size(); i++) {
                h.assertTrue(ItemStack.matches(items.get(i), now.get(i)), "changed stack or components at " + i);
            }
        }
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "dispatch")
    public static void vetoKeepsSoldierAndAllStacks(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "disposable server required");
        var flags = List.of(AfterfallConfig.ALPHA1_OUTBREAK, AfterfallConfig.PERSONNEL, AfterfallConfig.INFECTION);
        var saved = flags.stream().map(flag -> flag.get()).toList();
        var source = Responder.Role.SOLDIER.type.get().create(level);
        var back = Responder.Role.SOLDIER.type.get().create(level);
        var post = new BlockPos(4, 1, 4);
        h.setBlock(post, Blocks.BELL);
        source.station(h.absolutePos(post));
        source.moveTo(h.absolutePos(post.east()).getBottomCenter());
        var area = source.getBoundingBox().inflate(2);
        var refused = new ArrayList<UUID>();
        var drops = new ArrayList<UUID>();
        var completed = new ArrayList<UUID>();
        Consumer<EntityJoinLevelEvent> deny = event -> {
            var candidate = event.getEntity();
            if (event.getLevel() != level || !area.contains(candidate.position())) return;
            if (candidate instanceof ItemEntity) drops.add(candidate.getUUID());
            if (candidate.getType() == EntityType.ZOMBIE && candidate.position().equals(source.position())) {
                refused.add(candidate.getUUID());
                event.setCanceled(true);
            }
        };
        Consumer<LivingConversionEvent.Post> notify = event -> {
            if (event.getEntity() == source || event.getEntity() == back) completed.add(event.getOutcome().getUUID());
        };
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, deny);
        NeoForge.EVENT_BUS.addListener(LivingConversionEvent.Post.class, notify);
        try {
            flags.forEach(flag -> flag.set(true));
            h.assertTrue(level.addFreshEntity(source) && Infection.expose(source, Exposure.BITE, EquipmentSlot.HEAD, 0),
                    "could not infect soldier");
            for (int i = 1; i < Infection.ONSET; i++) Infection.second(source);
            var weapon = new ItemStack(Items.CROSSBOW);
            weapon.setDamageValue(13);
            var rounds = new ItemStack(Items.PAPER, 25);
            rounds.set(DataComponents.CUSTOM_NAME, Component.literal("Reserved batch"));
            source.setItemSlot(EquipmentSlot.MAINHAND, weapon);
            source.setItemSlot(EquipmentSlot.OFFHAND, rounds);
            source.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            source.getInventory().setItem(0, new ItemStack(Items.BREAD, 3));
            source.getInventory().setItem(1, new ItemStack(Items.STRING, 9));
            var request = UUID.randomUUID();
            source.getPersistentData().putUUID(MARKER, request);
            var before = new Snapshot(source.getUUID(), request, source.getHealth(), inventory(source));
            Infection.second(source);
            before.check(h, source);
            h.assertTrue(refused.size() == 1 && level.getEntity(refused.getFirst()) == null, "first veto failed");

            // An unrelated same-tick storage discard must not imply a successful conversion.
            var state = source.saveWithoutId(new CompoundTag());
            source.discard();
            back.load(state);
            h.assertTrue(level.addFreshEntity(back) && back.assignedTo(h.absolutePos(post)), "lost saved soldier");
            before.check(h, back);
            Infection.second(back);
            before.check(h, back);
            h.assertTrue(refused.size() == 2 && level.getEntity(refused.getLast()) == null
                    && completed.isEmpty() && drops.isEmpty(), "replacement, notification or drop on rejection");
            LogUtils.getLogger().info("AF_SOLDIER PASS vetoes=2 rejoin=1 intact=all request=kept drops=0 post=0");
            h.succeed();
        } finally {
            NeoForge.EVENT_BUS.unregister(notify);
            NeoForge.EVENT_BUS.unregister(deny);
            source.discard();
            back.discard();
            for (int i = 0; i < flags.size(); i++) flags.get(i).set(saved.get(i));
        }
    }
}
