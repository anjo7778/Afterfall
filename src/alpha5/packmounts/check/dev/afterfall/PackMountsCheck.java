package dev.afterfall;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

/**
 * Every gun and every round is counted before, during and after each step. Needs no weapon mod. Each case runs in one server tick
 * and calls the action's own tick itself, so no result depends on the speed of the runner.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class PackMountsCheck {
    private static final int GUN = 0, CHEST = 38, SLOT = 9, RIGHT = 1;
    private static final String NINE = "test:9mm", RIFLE = "test:556";

    private PackMountsCheck() {}

    // Mounts

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void packsTakeOnlyWhatTheyCanCarry(GameTestHelper helper) {
        isolated(helper);
        var compact = FixturePackHost.gun(PackMounts.Size.COMPACT, "pistol", 12);
        var rifle = FixturePackHost.gun(PackMounts.Size.LONG, "rifle", 30);
        var launcher = FixturePackHost.gun(PackMounts.Size.HEAVY, "launcher", 1);
        takes(helper, PackMounts.Pack.SLING, compact, 0);
        takes(helper, PackMounts.Pack.SLING, rifle, 0);
        takes(helper, PackMounts.Pack.DAY, compact, 1);
        takes(helper, PackMounts.Pack.DAY, rifle, 0);
        takes(helper, PackMounts.Pack.RANGER, compact, 1);
        takes(helper, PackMounts.Pack.RANGER, rifle, 1);
        takes(helper, PackMounts.Pack.RANGER, launcher, 0);
        takes(helper, PackMounts.Pack.EXPEDITION, rifle, 2);
        takes(helper, PackMounts.Pack.EXPEDITION, launcher, 0);
        takes(helper, PackMounts.Pack.HEAVY, launcher, 2);

        // Packs, boxes, magazines, rounds, unknown items and two guns in one stack.
        var loaded = TrialPacks.create(PackMounts.Pack.RANGER);
        PackMounts.stow(loaded, PackMounts.Pack.RANGER, rifle, Optional.of(PackMounts.Size.LONG));
        var box = ReserveBox.empty(0);
        ReserveBox.put(box, FixturePackHost.rounds(NINE, 5));
        var two = rifle.copy();
        two.setCount(2);
        for (var wrong : List.of(loaded, TrialPacks.create(PackMounts.Pack.DAY), box, magazine(NINE, 3),
                FixturePackHost.rounds(NINE, 1), new ItemStack(Items.CROSSBOW), two, ItemStack.EMPTY))
            takes(helper, PackMounts.Pack.EXPEDITION, wrong, 0);
        // Even if an adapter called a pack a gun.
        var pack = TrialPacks.create(PackMounts.Pack.HEAVY);
        helper.assertTrue(!PackMounts.stow(pack, PackMounts.Pack.HEAVY, loaded, Optional.of(PackMounts.Size.COMPACT))
                && !PackMounts.stow(pack, PackMounts.Pack.HEAVY, box, Optional.of(PackMounts.Size.COMPACT)), "nested");
        helper.assertTrue(!loaded.canFitInsideContainerItems() && pack.canFitInsideContainerItems(), "a loaded pack fits a bundle");
        helper.succeed();
    }

    private static void takes(GameTestHelper helper, PackMounts.Pack kind, ItemStack gun, int expected) {
        var pack = TrialPacks.create(kind);
        var size = PackHost.current().size(gun);
        var before = gun.copy();
        int taken = 0;
        while (taken < 5 && PackMounts.stow(pack, kind, gun, size)) taken++;
        helper.assertTrue(taken == expected, kind + " took " + taken + " of " + gun);
        helper.assertTrue(ItemStack.matches(gun, before), kind + " changed the gun it was offered");
        for (int mount = 0; mount < taken; mount++)
            helper.assertTrue(ItemStack.matches(PackMounts.draw(pack, mount), before), kind + " gave back another gun");
        helper.assertTrue(ItemStack.matches(pack, TrialPacks.create(kind)), kind + " is not like new after its last gun");
    }

    /** The gun leaves the hand in the tick in which it is on the pack, never earlier and never twice. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aGunMovesOnceAndOnlyAtTheEnd(GameTestHelper helper) {
        playing(helper, player -> {
            var rifle = FixturePackHost.gun(PackMounts.Size.LONG, "rifle", 30);
            var other = FixturePackHost.gun(PackMounts.Size.LONG, "other", 4);
            wear(player, PackMounts.Pack.EXPEDITION);
            var host = PackHost.current();
            int stow = PackActions.ticks(host, PackActions.Action.STOW), draw = PackActions.ticks(host, PackActions.Action.DRAW);
            helper.assertTrue(stow > host.rigSwapTicks() && draw > host.rigSwapTicks(), "not slower than a rig swap");
            long weight = 0;
            for (var gun : List.of(rifle, other)) {
                hold(player, gun.copy());
                weight = weight(player);
                PackActions.request(player, PackActions.Action.STOW, 0);
                for (int age = 1; age < stow; age++) {
                    // A second press must not start again or finish earlier.
                    PackActions.request(player, PackActions.Action.STOW, 0);
                    PackActions.tick(player);
                    helper.assertTrue(ItemStack.matches(player.getMainHandItem(), gun) && guns(player, gun) == 1,
                            "moved after " + age + " of " + stow + " ticks");
                }
                PackActions.tick(player);
                helper.assertTrue(player.getMainHandItem().isEmpty() && guns(player, gun) == 1, "not stowed once: " + gun);
                helper.assertTrue(weight(player) == weight, "weight changed from " + weight + " to " + weight(player));
            }
            helper.assertTrue(ItemStack.matches(mounted(player, 0), rifle) && ItemStack.matches(mounted(player, 1), other), "order");

            // A third one is refused, and nothing is drawn into a full hand.
            var third = FixturePackHost.gun(PackMounts.Size.COMPACT, "third", 1);
            hold(player, third.copy());
            start(player, PackActions.Action.STOW, 0, false, helper);
            start(player, PackActions.Action.DRAW, 0, false, helper);
            hold(player, ItemStack.EMPTY);
            for (int mount : new int[] {-1, 2, 99, Integer.MIN_VALUE}) start(player, PackActions.Action.DRAW, mount, false, helper);

            // The first mount becomes free. The second gun keeps its own.
            start(player, PackActions.Action.DRAW, 0, true, helper);
            run(player, draw - 1);
            helper.assertTrue(player.getMainHandItem().isEmpty() && guns(player, rifle) == 1, "drawn too early");
            run(player, 1);
            helper.assertTrue(ItemStack.matches(player.getMainHandItem(), rifle) && guns(player, rifle) == 1
                    && ItemStack.matches(mounted(player, 1), other) && mounted(player, 0).isEmpty(), "not drawn once");
            helper.assertTrue(weight(player) == weight, "weight changed by drawing");
            run(player, draw * 2);
            helper.assertTrue(guns(player, rifle) == 1 && guns(player, other) == 1, "went on after the end");
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void everyInterruptionLeavesTheGunWhereItWas(GameTestHelper helper) {
        playing(helper, player -> {
            interrupted(helper, player, "another slot", () -> player.getInventory().selected = 3, () -> player.getInventory().selected = GUN);
            interrupted(helper, player, "sprinting", () -> player.setSprinting(true), () -> player.setSprinting(false));
            interrupted(helper, player, "a reload", () -> FixturePackHost.locked = true, () -> FixturePackHost.locked = false);
            interrupted(helper, player, "the stop key", () -> PackActions.request(player, PackActions.Action.STOP, 0), () -> { });
            interrupted(helper, player, "damage", () -> {
                float health = player.getHealth();
                // The second hit comes in the same server tick, which Minecraft would otherwise ignore.
                player.invulnerableTime = 0;
                player.hurt(player.damageSources().genericKill(), 1);
                helper.assertTrue(player.getHealth() < health && player.isAlive(), "the hit did nothing");
            }, () -> { });
            interrupted(helper, player, "a chest", () -> player.containerMenu =
                    ChestMenu.threeRows(1, player.getInventory()), () -> player.containerMenu = player.inventoryMenu);
            var pack = new ItemStack[1];
            interrupted(helper, player, "taking the pack off", () -> {
                pack[0] = player.getInventory().removeItemNoUpdate(CHEST);
                player.getInventory().setItem(20, pack[0]);
            }, () -> {
                player.getInventory().setItem(20, ItemStack.EMPTY);
                player.getInventory().setItem(CHEST, pack[0]);
            });

            // Another gun in the same slot, equal in all its data. The first one lies in the backpack slot.
            var gun = FixturePackHost.gun(PackMounts.Size.LONG, "rifle", 30);
            wear(player, PackMounts.Pack.RANGER);
            hold(player, gun.copy());
            start(player, PackActions.Action.STOW, 0, true, helper);
            player.getInventory().setItem(15, player.getMainHandItem());
            hold(player, gun.copy());
            run(player, 200);
            helper.assertTrue(guns(player, gun) == 2 && mounted(player, 0).isEmpty(), "stowed a gun that was swapped in");
            helper.succeed();
        });
    }

    private static void interrupted(GameTestHelper helper, ServerPlayer player, String what, Runnable cause, Runnable undo) {
        var gun = FixturePackHost.gun(PackMounts.Size.LONG, "rifle", 30);
        for (var action : List.of(PackActions.Action.STOW, PackActions.Action.DRAW)) {
            player.getInventory().clearContent();
            wear(player, PackMounts.Pack.RANGER);
            hold(player, gun.copy());
            if (action == PackActions.Action.DRAW) {
                start(player, PackActions.Action.STOW, 0, true, helper);
                run(player, PackActions.ticks(PackHost.current(), PackActions.Action.STOW));
            }
            boolean onPack = action == PackActions.Action.DRAW;
            helper.assertTrue(mounted(player, 0).isEmpty() != onPack, "wrong start");
            start(player, action, 0, true, helper);
            run(player, 5);
            cause.run();
            run(player, 1);
            helper.assertTrue(!PackActions.active(player), action + " goes on after " + what);
            undo.run();
            // Going back does not take it up again.
            run(player, 200);
            helper.assertTrue(guns(player, gun) == 1 && mounted(player, 0).isEmpty() != onPack
                    && player.getInventory().getItem(GUN).isEmpty() == onPack, action + " after " + what + " moved, lost or doubled the gun");
        }
    }

    /** A slot that does not take the item. The step has to be undone as a whole. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aRefusedSlotUndoesTheWholeStep(GameTestHelper helper) {
        playing(helper, player -> {
            var gun = FixturePackHost.gun(PackMounts.Size.LONG, "rifle", 30);
            for (int refused : new int[] {GUN, CHEST}) {
                for (var action : List.of(PackActions.Action.STOW, PackActions.Action.DRAW)) {
                    player.getInventory().clearContent();
                    wear(player, PackMounts.Pack.RANGER);
                    hold(player, gun.copy());
                    if (action == PackActions.Action.DRAW) {
                        start(player, PackActions.Action.STOW, 0, true, helper);
                        run(player, 200);
                    }
                    var before = copy(player.getInventory());
                    FixturePackHost.refusedSlot = slot -> slot == refused;
                    start(player, action, 0, true, helper);
                    run(player, 200);
                    FixturePackHost.refusedSlot = slot -> false;
                    same(helper, before, player.getInventory(), action + " with slot " + refused + " refusing");
                }
            }
            player.getInventory().clearContent();
            player.getInventory().setItem(1, magazine(NINE, 3));
            player.getInventory().setItem(2, box(0, NINE, 40));
            for (int refused : new int[] {1, 2}) {
                var before = copy(player.getInventory());
                FixturePackHost.refusedSlot = slot -> slot == refused;
                start(player, PackActions.Action.REFILL_ALL, 0, true, helper);
                run(player, 50);
                FixturePackHost.refusedSlot = slot -> false;
                same(helper, before, player.getInventory(), "a round with slot " + refused + " refusing");
            }
            helper.succeed();
        });
    }

    /** Saved player, dropped item, barrel, guard and network. The pack is compared as a whole. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void gunsStayOnThePackThroughEveryRoundTrip(GameTestHelper helper) {
        playing(helper, player -> {
            var level = helper.getLevel();
            var registries = level.registryAccess();
            var second = FixturePackHost.gun(PackMounts.Size.COMPACT, "second", 9);
            var pack = TrialPacks.create(PackMounts.Pack.EXPEDITION);
            PackMounts.stow(pack, PackMounts.Pack.EXPEDITION, FixturePackHost.gun(PackMounts.Size.LONG, "first", 30),
                    Optional.of(PackMounts.Size.LONG));
            PackMounts.stow(pack, PackMounts.Pack.EXPEDITION, second, Optional.of(PackMounts.Size.COMPACT));
            // Only the second mount in use, the case in which a list could move up.
            PackMounts.draw(pack, 0);

            var kept = new ArrayList<>(List.of(pack, ReserveBox.empty(2)));
            for (int size = 0; size < PackConfig.PROPOSED.length; size++) kept.add(box(size, RIFLE, PackConfig.PROPOSED[size]));
            for (var stack : kept) {
                same(helper, stack, ItemStack.parse(registries, stack.save(registries)).orElseThrow(), "saved");

                player.getInventory().clearContent();
                player.getInventory().setItem(CHEST, stack.copy());
                var other = new Inventory(player);
                other.load(player.getInventory().save(new ListTag()));
                same(helper, stack, other.getItem(CHEST), "player");

                var barrel = new BarrelBlockEntity(BlockPos.ZERO, Blocks.BARREL.defaultBlockState());
                barrel.setItem(4, stack.copy());
                var loaded = BlockEntity.loadStatic(BlockPos.ZERO, barrel.getBlockState(), barrel.saveWithFullMetadata(registries), registries);
                same(helper, stack, ((BarrelBlockEntity) loaded).getItem(4), "barrel");

                var tag = new CompoundTag();
                new ItemEntity(level, 0, 0, 0, stack.copy()).save(tag);
                same(helper, stack, ((ItemEntity) EntityType.create(tag, level).orElseThrow()).getItem(), "dropped");

                var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries, ConnectionType.NEOFORGE);
                try {
                    ItemStack.OPTIONAL_STREAM_CODEC.encode(buffer, stack);
                    same(helper, stack, ItemStack.OPTIONAL_STREAM_CODEC.decode(buffer), "sent");
                    helper.assertTrue(!buffer.isReadable(), "data left over");
                } finally {
                    buffer.release();
                }
            }
            var guard = Responder.Role.SOLDIER.type.get().create(level);
            TrialPacks.wear(guard, pack.copy());
            var back = Responder.Role.SOLDIER.type.get().create(level);
            back.load(guard.saveWithoutId(new CompoundTag()));
            same(helper, pack, PackHost.current().worn(back), "guard");
            helper.assertTrue(ItemStack.matches(PackMounts.gun(PackHost.current().worn(back), 1), second), "guard's gun moved up");
            helper.succeed();
        });
    }

    /** One pack on the ground, with the gun on it, and nothing left. The same in the middle of an action. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void deathDropsThePackWithItsGunsOnce(GameTestHelper helper) {
        playing(helper, player -> {
            var gun = FixturePackHost.gun(PackMounts.Size.LONG, "rifle", 30);
            var other = FixturePackHost.gun(PackMounts.Size.LONG, "other", 2);
            var place = helper.absolutePos(new BlockPos(1, 2, 1)).getCenter();
            player.moveTo(place);
            wear(player, PackMounts.Pack.EXPEDITION);
            hold(player, gun.copy());
            start(player, PackActions.Action.STOW, 0, true, helper);
            run(player, 200);
            hold(player, other.copy());
            player.getInventory().setItem(5, box(1, NINE, 77));
            start(player, PackActions.Action.STOW, 0, true, helper);
            run(player, 10);
            player.kill();
            run(player, 200);
            helper.assertTrue(!PackActions.active(player) && player.getInventory().isEmpty(), "something stayed with the dead");
            var drops = drops(helper, place);
            var packs = drops.stream().filter(PackMounts::loaded).toList();
            helper.assertTrue(packs.size() == 1 && ItemStack.matches(PackMounts.gun(packs.getFirst(), 0), gun)
                    && PackMounts.gun(packs.getFirst(), 1).isEmpty(), "pack: " + drops);
            helper.assertTrue(drops.stream().filter(each -> ItemStack.matches(each, other)).count() == 1
                    && drops.stream().noneMatch(each -> ItemStack.matches(each, gun)), "guns: " + drops);
            helper.assertTrue(drops.stream().mapToInt(ReserveBox::count).sum() == 77, "rounds: " + drops);

            var guard = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
            guard.moveTo(place);
            guard.setNoAi(true);
            TrialPacks.wear(guard, packs.getFirst().copy());
            helper.assertTrue(helper.getLevel().addFreshEntity(guard), "no guard");
            guard.kill();
            drops = drops(helper, place);
            helper.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst(), packs.getFirst()), "guard: " + drops);
            helper.succeed();
        });
    }

    /** Putting on never replaces armor and never leaves a copy, which Minecraft's own swap does in creative mode. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void puttingOnNeitherCopiesNorReplaces(GameTestHelper helper) {
        playing(helper, player -> {
            helper.assertTrue(player.isCreative(), "the pretend player should be creative");
            var gun = FixturePackHost.gun(PackMounts.Size.LONG, "rifle", 30);
            var pack = TrialPacks.create(PackMounts.Pack.RANGER);
            PackMounts.stow(pack, PackMounts.Pack.RANGER, gun, Optional.of(PackMounts.Size.LONG));
            var armor = new ItemStack(Items.IRON_CHESTPLATE);
            player.getInventory().setItem(CHEST, armor.copy());
            hold(player, pack.copy());
            player.gameMode.useItem(player, helper.getLevel(), player.getMainHandItem(), InteractionHand.MAIN_HAND);
            helper.assertTrue(ItemStack.matches(player.getMainHandItem(), pack)
                    && ItemStack.matches(player.getItemBySlot(EquipmentSlot.CHEST), armor), "armor replaced");
            player.getInventory().setItem(CHEST, ItemStack.EMPTY);
            player.gameMode.useItem(player, helper.getLevel(), player.getMainHandItem(), InteractionHand.MAIN_HAND);
            helper.assertTrue(player.getMainHandItem().isEmpty() && ItemStack.matches(player.getItemBySlot(EquipmentSlot.CHEST), pack)
                    && guns(player, gun) == 1, "copied or lost while putting on");
            helper.succeed();
        });
    }

    // Boxes

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void boxesAreFiniteAndHoldOneKind(GameTestHelper helper) {
        playing(helper, player -> {
            for (int size = 0; size < PackConfig.PROPOSED.length; size++) {
                int capacity = PackConfig.CAPACITY[size].get();
                helper.assertTrue(capacity == PackConfig.PROPOSED[size], "capacity " + capacity);
                var box = ReserveBox.empty(size);
                helper.assertTrue(ReserveBox.count(box) == 0 && ReserveBox.take(box, 1).isEmpty(), "a new box is not empty");
                int offered = 0, left = 0;
                while (offered <= capacity + 64) {
                    var loose = FixturePackHost.rounds(NINE, 64);
                    ReserveBox.put(box, loose);
                    offered += 64;
                    left += loose.getCount();
                    helper.assertTrue(ReserveBox.count(box) + left == offered && ReserveBox.count(box) <= capacity, "after " + offered);
                }
                helper.assertTrue(ReserveBox.count(box) == capacity, "not filled to " + capacity);
                var full = box.copy();
                for (var wrong : List.of(FixturePackHost.rounds(NINE, 1), FixturePackHost.rounds(RIFLE, 1), new ItemStack(Items.PAPER)))
                    helper.assertTrue(ReserveBox.put(box, wrong) == 0 && wrong.getCount() == 1 && ItemStack.matches(box, full), "mixed");
                int taken = 0;
                while (ReserveBox.count(box) > 0) {
                    var stack = ReserveBox.take(box, Integer.MAX_VALUE);
                    helper.assertTrue(stack.getCount() <= stack.getMaxStackSize()
                            && ItemStack.isSameItemSameComponents(stack, FixturePackHost.rounds(NINE, 1)), "another round came out");
                    taken += stack.getCount();
                    helper.assertTrue(taken + ReserveBox.count(box) == capacity, "lost or doubled after " + taken);
                }
                helper.assertTrue(ItemStack.matches(box, ReserveBox.empty(size)), "an emptied box is not like new");
                helper.assertTrue(ReserveBox.put(box, FixturePackHost.rounds(RIFLE, 3)) == 3, "an emptied box keeps its kind");
            }
            // A smaller setting later must not cost rounds.
            var setting = PackConfig.CAPACITY[0];
            int previous = setting.get();
            try {
                var box = box(0, NINE, 60);
                setting.set(10);
                var more = FixturePackHost.rounds(NINE, 4);
                helper.assertTrue(ReserveBox.put(box, more) == 0 && more.getCount() == 4 && ReserveBox.count(box) == 60
                        && ReserveBox.take(box, 7).getCount() == 7 && ReserveBox.count(box) == 53, "lost by a smaller capacity");
            } finally {
                setting.set(previous);
            }
            helper.succeed();
        });
    }

    /** As in the inventory screen, with a right click. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void boxesWorkWithTheCursor(GameTestHelper helper) {
        playing(helper, player -> {
            var menu = player.inventoryMenu;
            menu.getSlot(SLOT).set(ReserveBox.empty(0));
            menu.setCarried(FixturePackHost.rounds(NINE, 64));
            menu.clicked(SLOT, RIGHT, ClickType.PICKUP, player);
            helper.assertTrue(menu.getCarried().getCount() == 4 && ReserveBox.count(menu.getSlot(SLOT).getItem()) == 60, "filled wrong");
            menu.clicked(SLOT, RIGHT, ClickType.PICKUP, player);
            helper.assertTrue(menu.getCarried().getCount() == 4 && ReserveBox.count(menu.getSlot(SLOT).getItem()) == 60, "full box");
            menu.setCarried(FixturePackHost.rounds(RIFLE, 2));
            menu.clicked(SLOT, RIGHT, ClickType.PICKUP, player);
            helper.assertTrue(menu.getCarried().getCount() == 2 && ReserveBox.count(menu.getSlot(SLOT).getItem()) == 60, "mixed");
            menu.setCarried(ItemStack.EMPTY);
            menu.clicked(SLOT, RIGHT, ClickType.PICKUP, player);
            helper.assertTrue(ItemStack.matches(menu.getCarried(), FixturePackHost.rounds(NINE, 60))
                    && ItemStack.matches(menu.getSlot(SLOT).getItem(), ReserveBox.empty(0)), "emptied wrong");
            menu.setCarried(ItemStack.EMPTY);
            helper.succeed();
        });
    }

    // Repacking

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void refillingMovesOneRoundEveryFiveTicks(GameTestHelper helper) {
        playing(helper, player -> {
            var inventory = player.getInventory();
            inventory.setItem(0, magazine(NINE, 28));
            inventory.setItem(1, magazine(RIFLE, 3));
            inventory.setItem(2, magazine(NINE, 0));
            inventory.setItem(3, magazine(NINE, 30));
            inventory.setItem(10, box(0, NINE, 10));
            inventory.setItem(11, box(1, RIFLE, 100));
            inventory.setItem(12, FixturePackHost.rounds(NINE, 20));
            int nine = rounds(player, NINE), rifle = rounds(player, RIFLE);
            long weight = weight(player);
            start(player, PackActions.Action.REFILL_ALL, 0, true, helper);
            // Two into the first, 27 into the second, the last eight of the kind into the empty one.
            int expected = 2 + 27 + 8;
            for (int age = 1; age <= expected * 5; age++) {
                PackActions.tick(player);
                int left = ReserveBox.count(inventory.getItem(10)) + ReserveBox.count(inventory.getItem(11));
                helper.assertTrue(110 - left == age / 5, "moved " + (110 - left) + " after " + age + " ticks");
                helper.assertTrue(rounds(player, NINE) == nine && rounds(player, RIFLE) == rifle && weight(player) == weight,
                        "lost or doubled after " + age + " ticks");
            }
            run(player, 5);
            helper.assertTrue(!PackActions.active(player), "does not end");
            helper.assertTrue(loaded(player, 0) == 30 && loaded(player, 1) == 30 && loaded(player, 2) == 8 && loaded(player, 3) == 30,
                    "wrong magazines");
            helper.assertTrue(ItemStack.matches(inventory.getItem(10), ReserveBox.empty(0))
                    && ReserveBox.count(inventory.getItem(11)) == 73, "wrong boxes");
            helper.assertTrue(inventory.getItem(12).getCount() == 20, "took loose rounds");
            start(player, PackActions.Action.REFILL_ALL, 0, false, helper);
            helper.succeed();
        });
    }

    /** Stopping, switching the magazine, moving the box, saving in between, and a second box. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void refillingCanStopAnywhere(GameTestHelper helper) {
        playing(helper, player -> {
            var inventory = player.getInventory();
            inventory.selected = 0;
            inventory.setItem(0, magazine(NINE, 0));
            inventory.setItem(1, magazine(NINE, 5));
            inventory.setItem(10, box(0, NINE, 6));
            inventory.setItem(11, box(4, NINE, 1000));
            int all = rounds(player, NINE);
            start(player, PackActions.Action.REFILL_HELD, 0, true, helper);
            run(player, 14);
            helper.assertTrue(loaded(player, 0) == 2, "not two rounds");
            PackActions.request(player, PackActions.Action.STOP, 0);
            run(player, 50);
            helper.assertTrue(loaded(player, 0) == 2 && loaded(player, 1) == 5 && rounds(player, NINE) == all, "went on after stopping");

            // The box changes its slot while the refill runs, then the hand another magazine.
            start(player, PackActions.Action.REFILL_HELD, 0, true, helper);
            run(player, 5);
            inventory.setItem(20, inventory.removeItemNoUpdate(10));
            run(player, 5);
            inventory.selected = 1;
            run(player, 50);
            helper.assertTrue(!PackActions.active(player) && loaded(player, 0) == 4 && loaded(player, 1) == 5
                    && rounds(player, NINE) == all, "wrong after moving the box and switching");

            // Saved in the middle and loaded into the same slots.
            start(player, PackActions.Action.REFILL_HELD, 0, true, helper);
            run(player, 7);
            inventory.load(inventory.save(new ListTag()));
            helper.assertTrue(loaded(player, 1) == 6 && rounds(player, NINE) == all, "changed by saving");
            // 24 more rounds, and one more step that finds the magazine full.
            run(player, 25 * 5);
            helper.assertTrue(loaded(player, 1) == 30 && rounds(player, NINE) == all && !PackActions.active(player), "not filled up");

            // All boxes gone in the middle.
            inventory.setItem(1, magazine(NINE, 0));
            all = rounds(player, NINE);
            start(player, PackActions.Action.REFILL_HELD, 0, true, helper);
            run(player, 10);
            var first = inventory.removeItemNoUpdate(11);
            var second = inventory.removeItemNoUpdate(20);
            run(player, 50);
            helper.assertTrue(loaded(player, 1) == 2 && !PackActions.active(player)
                    && rounds(player, NINE) + ReserveBox.count(first) + ReserveBox.count(second) == all, "a removed box was used");

            // In a reload, without a magazine and with the setting off nothing starts.
            inventory.setItem(11, first);
            FixturePackHost.locked = true;
            start(player, PackActions.Action.REFILL_HELD, 0, false, helper);
            FixturePackHost.locked = false;
            inventory.selected = 5;
            start(player, PackActions.Action.REFILL_HELD, 0, false, helper);
            AfterfallConfig.ALPHA5_LOGISTICS.set(false);
            start(player, PackActions.Action.REFILL_ALL, 0, false, helper);
            AfterfallConfig.ALPHA5_LOGISTICS.set(true);
            helper.succeed();
        });
    }

    // Helpers

    private interface Case { void run(ServerPlayer player); }

    /** An empty player with the setting on. Everything shared is put back, whatever happens. */
    @SuppressWarnings("removal")
    private static void playing(GameTestHelper helper, Case what) {
        isolated(helper);
        var flag = AfterfallConfig.ALPHA5_LOGISTICS;
        boolean previous = flag.get();
        var player = helper.makeMockServerPlayerInLevel();
        try {
            flag.set(true);
            player.getInventory().clearContent();
            player.getInventory().selected = GUN;
            what.run(player);
        } finally {
            flag.set(previous);
            FixturePackHost.locked = false;
            FixturePackHost.refusedSlot = slot -> false;
            PackActions.stop(player, "stopped");
            player.discard();
        }
    }

    private static void isolated(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        helper.assertTrue(PackHost.current() instanceof FixturePackHost, "another host");
    }

    private static void start(ServerPlayer player, PackActions.Action action, int mount, boolean expected, GameTestHelper helper) {
        PackActions.request(player, action, mount);
        helper.assertTrue(PackActions.active(player) == expected, action + " " + mount + (expected ? " refused" : " started"));
    }

    private static void run(ServerPlayer player, int ticks) {
        for (int i = 0; i < ticks; i++) PackActions.tick(player);
    }

    private static void wear(ServerPlayer player, PackMounts.Pack kind) {
        player.getInventory().setItem(CHEST, TrialPacks.create(kind));
    }

    private static void hold(ServerPlayer player, ItemStack stack) {
        player.getInventory().setItem(player.getInventory().selected, stack);
    }

    private static ItemStack mounted(ServerPlayer player, int mount) {
        return PackMounts.gun(player.getInventory().getItem(CHEST), mount);
    }

    private static IntStream slots(ServerPlayer player) {
        return IntStream.range(0, player.getInventory().getContainerSize());
    }

    /** How often exactly this gun exists, in slots and on packs. */
    private static long guns(ServerPlayer player, ItemStack gun) {
        return slots(player).mapToObj(player.getInventory()::getItem).mapToLong(stack -> (ItemStack.matches(stack, gun) ? 1 : 0)
                + PackMounts.guns(stack).stream().filter(each -> ItemStack.matches(each, gun)).count()).sum();
    }

    private static long weight(ServerPlayer player) {
        // The pack once as worn and once as a slot, as a careless caller would list it.
        var carried = new ArrayList<ItemStack>();
        carried.add(PackHost.current().worn(player));
        slots(player).forEach(slot -> carried.add(player.getInventory().getItem(slot)));
        return PackWeight.total(carried, stack -> {
            // Rounds in a magazine belong to the weight of the magazine, which the existing rule has to know.
            var inside = stack.getItem() instanceof FieldMagazine ? inside(stack) : ItemStack.EMPTY;
            return PackHost.current().grams(stack) + (inside.isEmpty() ? 0 : PackHost.current().grams(inside));
        });
    }

    private static ItemStack inside(ItemStack magazine) {
        return magazine.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne();
    }

    private static int loaded(ServerPlayer player, int slot) {
        return inside(player.getInventory().getItem(slot)).getCount();
    }

    /** Loose, in magazines and in boxes. */
    private static int rounds(ServerPlayer player, String caliber) {
        var kind = FixturePackHost.rounds(caliber, 1);
        return slots(player).mapToObj(player.getInventory()::getItem).mapToInt(stack -> {
            var inside = inside(stack);
            return (ItemStack.isSameItemSameComponents(stack, kind) ? stack.getCount() : 0)
                    + (ItemStack.isSameItemSameComponents(inside, kind) ? inside.getCount() : 0)
                    + (ItemStack.isSameItemSameComponents(ReserveBox.round(stack), kind) ? ReserveBox.count(stack) : 0);
        }).sum();
    }

    private static ItemStack magazine(String caliber, int count) {
        var magazine = new ItemStack(BuiltInRegistries.ITEM.get(PackMounts.id("field_magazine")));
        if (count > 0) magazine.set(DataComponents.CONTAINER,
                ItemContainerContents.fromItems(List.of(FixturePackHost.rounds(caliber, count))));
        return magazine;
    }

    private static ItemStack box(int size, String caliber, int count) {
        var box = ReserveBox.empty(size);
        for (int left = count; left > 0; left -= 64) ReserveBox.put(box, FixturePackHost.rounds(caliber, Math.min(left, 64)));
        if (ReserveBox.count(box) != count) throw new IllegalStateException("AF5 pack fixture: " + ReserveBox.count(box) + " of " + count);
        return box;
    }

    private static List<ItemStack> copy(Inventory inventory) {
        return IntStream.range(0, inventory.getContainerSize()).mapToObj(slot -> inventory.getItem(slot).copy()).toList();
    }

    private static void same(GameTestHelper helper, List<ItemStack> before, Inventory after, String when) {
        for (int slot = 0; slot < before.size(); slot++) same(helper, before.get(slot), after.getItem(slot), when + ", slot " + slot);
    }

    private static void same(GameTestHelper helper, ItemStack before, ItemStack after, String when) {
        helper.assertTrue(ItemStack.matches(before, after), when + ": " + before + " " + before.getComponentsPatch() + " became " + after
                + " " + after.getComponentsPatch());
    }

    /** Takes the items off the ground, so that the next look starts empty. */
    private static List<ItemStack> drops(GameTestHelper helper, Vec3 place) {
        var found = helper.getLevel().getEntitiesOfClass(ItemEntity.class, AABB.ofSize(place, 6, 6, 6));
        var stacks = found.stream().map(each -> each.getItem().copy()).toList();
        found.forEach(ItemEntity::discard);
        return stacks;
    }
}
