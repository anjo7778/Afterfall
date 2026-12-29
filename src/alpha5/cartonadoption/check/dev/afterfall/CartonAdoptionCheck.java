package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The adoption source set with a host that knows nothing of the trial. The equipped utility pouch is a saddle in the leg slot, the
 * magazine a bottle and a round a piece of paper, so nothing is registered. Each case runs in one server tick.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class CartonAdoptionCheck {
    private static final int HAND = 0, SPARE = 5, LOOSE = 6, UTILITY = 36 + EquipmentSlot.LEGS.getIndex();
    private static final int BOXED = 40, STARTED = 3, SPARES = 20, FULL = 30;

    private static int writes;

    /** The whole private side of the pouch: one equipped slot, and only if a pouch is in it. */
    private static final class Pouch implements WornGear {
        @Override public int pieces() { return 1; }

        @Override
        public ItemStack read(ServerPlayer player, int piece) {
            var worn = player.getInventory().getItem(UTILITY);
            return worn.is(Items.SADDLE) ? worn.copy() : ItemStack.EMPTY;
        }

        @Override
        public void write(ServerPlayer player, int piece, ItemStack stack) {
            writes++;
            player.getInventory().setItem(UTILITY, stack);
        }
    }

    /** What a build without gun mounts has to provide, and no more. */
    private static final class Host implements PackHost {
        private static final int NO_PACK = -1;

        @Override public ItemStack worn(LivingEntity wearer) { return ItemStack.EMPTY; }

        @Override public boolean drawsPack() { return true; }

        @Override public int packSlot() { return NO_PACK; }

        @Override
        public ItemStack read(ServerPlayer player, int slot) {
            return slot == NO_PACK ? ItemStack.EMPTY : player.getInventory().getItem(slot);
        }

        @Override
        public void write(ServerPlayer player, int slot, ItemStack stack) {
            if (slot != NO_PACK) player.getInventory().setItem(slot, stack);
        }

        @Override public void sync(ServerPlayer player) { player.getInventory().setChanged(); }

        @Override public Optional<PackMounts.Pack> kind(ItemStack pack) { return Optional.empty(); }

        @Override public Optional<PackMounts.Size> size(ItemStack gun) { return Optional.empty(); }

        @Override public boolean locked(ServerPlayer player) { return false; }

        @Override public int rigSwapTicks() { return 20; }

        @Override public IntStream storage(ServerPlayer player) { return IntStream.range(0, 36); }

        @Override public boolean round(ItemStack stack) { return stack.is(Items.PAPER); }

        @Override public boolean magazine(ItemStack stack) { return stack.is(Items.GLASS_BOTTLE); }

        @Override
        public void load(ItemStack magazine, ItemStack loose) {
            var inside = inside(magazine);
            if (inside.getCount() >= FULL || !inside.isEmpty() && !ItemStack.isSameItemSameComponents(inside, loose)) return;
            fill(magazine, loose.copyWithCount(inside.getCount() + 1));
            loose.shrink(1);
        }

        /** The rounds in a magazine belong to its own weight. */
        @Override
        public long grams(ItemStack stack) {
            return stack.is(Items.PAPER) ? 12L * stack.getCount() : 500 + (magazine(stack) ? 12L * inside(stack).getCount() : 0);
        }
    }

    @EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        private Setup() {}

        @SubscribeEvent
        public static void setup(FMLCommonSetupEvent event) {
            event.enqueueWork(() -> PackHost.install(new WornGearHost(new Host(), new Pouch())));
        }
    }

    private CartonAdoptionCheck() {}

    /** The boxes are there, nothing of the trial is, and the keys for gun mounts do nothing without a pack. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void theSetBringsNoTrialItem(GameTestHelper helper) {
        playing(helper, player -> {
            for (var name : List.of("trial_sling_bag", "trial_day_pack", "trial_ranger_pack", "trial_expedition_pack", "trial_heavy_pack",
                    "field_magazine"))
                helper.assertTrue(!BuiltInRegistries.ITEM.containsKey(PackMounts.id(name)), name + " is registered");
            helper.assertTrue(ReserveBox.empty(0).is(BuiltInRegistries.ITEM.get(PackMounts.id("reserve_box_1")))
                    && PackConfig.CAPACITY[0].get() == 60, "not the small box");
            var gun = new ItemStack(Items.CROSSBOW);
            player.getInventory().setItem(HAND, gun.copy());
            request(helper, player, PackActions.Action.STOW, false, "stowing without gun mounts");
            helper.assertTrue(ItemStack.matches(gun, player.getInventory().getItem(HAND)), "the gun changed");
            player.getInventory().setItem(HAND, ItemStack.EMPTY);
            request(helper, player, PackActions.Action.DRAW, false, "drawing without gun mounts");
        });
    }

    /** By the key for the held magazine. Off by default, then every round and the weight in every tick. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void theEquippedPouchFillsTheHeldMagazine(GameTestHelper helper) {
        playing(helper, player -> {
            var inventory = player.getInventory();
            inventory.setItem(UTILITY, holding(Items.SADDLE, box()));
            inventory.setItem(HAND, fill(new ItemStack(Items.GLASS_BOTTLE), new ItemStack(Items.PAPER, STARTED)));
            inventory.setItem(SPARE, new ItemStack(Items.PAPER, SPARES));
            AfterfallConfig.ALPHA5_LOGISTICS.set(false);
            request(helper, player, PackActions.Action.REFILL_HELD, false, "a refill with the setting off");
            AfterfallConfig.ALPHA5_LOGISTICS.set(true);

            long weight = weight(player);
            // Pouch, box, rounds in the box, magazine, rounds in it, loose rounds. Each once.
            helper.assertTrue(weight == 500 + 500 + 12 * BOXED + 500 + 12 * STARTED + 12 * SPARES, "wrong weight " + weight);
            request(helper, player, PackActions.Action.REFILL_HELD, true, "the equipped pouch");
            int needed = FULL - STARTED;
            for (int age = 1; age <= needed * PackActions.REFILL_TICKS; age++) {
                PackActions.tick(player);
                int moved = age / PackActions.REFILL_TICKS;
                helper.assertTrue(boxed(inventory.getItem(UTILITY)) == BOXED - moved && inside(inventory.getItem(HAND)).getCount() == STARTED + moved
                        && inventory.getItem(SPARE).getCount() == SPARES && writes == moved && weight(player) == weight, "wrong at tick " + age);
            }
            run(player, PackActions.REFILL_TICKS);
            helper.assertTrue(!PackActions.active(player) && writes == needed, "goes on with a full magazine");
            LogUtils.getLogger().info("AF5 carton adoption: rounds={} writebacks={} box={}", needed, writes, boxed(inventory.getItem(UTILITY)));
        });
    }

    /** Never out of a loose pouch, never out of another item in the slot, and not after taking the pouch off. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void onlyTheEquippedPouchServes(GameTestHelper helper) {
        playing(helper, player -> {
            var inventory = player.getInventory();
            var pouch = holding(Items.SADDLE, box());
            inventory.setItem(HAND, fill(new ItemStack(Items.GLASS_BOTTLE), new ItemStack(Items.PAPER, STARTED)));
            inventory.setItem(LOOSE, pouch.copy());
            for (var action : List.of(PackActions.Action.REFILL_HELD, PackActions.Action.REFILL_ALL)) {
                inventory.setItem(UTILITY, ItemStack.EMPTY);
                request(helper, player, action, false, action + " out of a loose pouch");
                inventory.setItem(UTILITY, holding(Items.CHEST, box()));
                request(helper, player, action, false, action + " out of another item in the slot");
            }
            helper.assertTrue(ItemStack.matches(inventory.getItem(LOOSE), pouch) && writes == 0, "touched the loose pouch");

            inventory.setItem(LOOSE, ItemStack.EMPTY);
            inventory.setItem(UTILITY, pouch.copy());
            request(helper, player, PackActions.Action.REFILL_HELD, true, "the equipped pouch");
            run(player, PackActions.REFILL_TICKS);
            inventory.setItem(LOOSE, inventory.removeItemNoUpdate(UTILITY));
            run(player, 4 * PackActions.REFILL_TICKS);
            helper.assertTrue(!PackActions.active(player) && boxed(inventory.getItem(LOOSE)) == BOXED - 1 && writes == 1
                    && inside(inventory.getItem(HAND)).getCount() == STARTED + 1, "went on after taking the pouch off");
        });
    }

    // Helpers

    /** An empty player with the setting on, and everything shared is put back. */
    @SuppressWarnings("removal")
    private static void playing(GameTestHelper helper, Consumer<ServerPlayer> what) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        helper.assertTrue(PackHost.current() instanceof WornGearHost, "another host");
        var flag = AfterfallConfig.ALPHA5_LOGISTICS;
        boolean previous = flag.get();
        var player = helper.makeMockServerPlayerInLevel();
        writes = 0;
        try {
            flag.set(true);
            player.getInventory().clearContent();
            player.getInventory().selected = HAND;
            what.accept(player);
        } finally {
            flag.set(previous);
            PackActions.stop(player, "stopped");
            player.discard();
        }
        helper.succeed();
    }

    private static void request(GameTestHelper helper, ServerPlayer player, PackActions.Action action, boolean expected, String what) {
        PackActions.request(player, action, 0);
        helper.assertTrue(PackActions.active(player) == expected, what + (expected ? " refused" : " started"));
    }

    private static void run(ServerPlayer player, int ticks) {
        for (int i = 0; i < ticks; i++) PackActions.tick(player);
    }

    private static ItemStack box() {
        var box = ReserveBox.empty(0);
        if (ReserveBox.put(box, new ItemStack(Items.PAPER, BOXED)) != BOXED) throw new IllegalStateException("AF5 carton fixture");
        return box;
    }

    private static ItemStack holding(Item item, ItemStack inside) {
        return fill(new ItemStack(item), inside);
    }

    private static ItemStack fill(ItemStack holder, ItemStack inside) {
        holder.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(inside)));
        return holder;
    }

    /** A copy of the only thing inside. */
    private static ItemStack inside(ItemStack holder) {
        return holder.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne();
    }

    private static int boxed(ItemStack pouch) {
        return ReserveBox.count(inside(pouch));
    }

    /** As a stamina rule that does not count the pouch's contents yet: the new sum for the pouch, the old one for everything else. */
    private static long weight(ServerPlayer player) {
        var host = PackHost.current();
        var pouch = player.getInventory().getItem(UTILITY);
        long sum = host.grams(pouch) + new Pouch().hidden(pouch, host::grams);
        for (int slot = 0; slot < 36; slot++) {
            var stack = player.getInventory().getItem(slot);
            if (!stack.isEmpty()) sum += host.grams(stack) + PackWeight.hidden(stack, host::grams);
        }
        return sum;
    }
}
