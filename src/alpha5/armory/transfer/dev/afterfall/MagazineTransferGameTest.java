package dev.afterfall;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

/**
 * Moves loaded magazines between inventories. Name, caliber and count have to stay with each one. Paper with TaCZ's
 * AmmoId text in its custom data stands in for the rounds.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class MagazineTransferGameTest {
    private MagazineTransferGameTest() {}

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void magazinesKeepTheirIdentityInAChest(GameTestHelper helper) {
        isolated(helper);
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var chest = new SimpleContainer(27);
        var menu = ChestMenu.threeRows(1, player.getInventory(), chest);
        var samples = samples();
        // The menu lists the chest first, then inventory slots from 9 on.
        for (int i = 0; i < samples.size(); i++) player.getInventory().setItem(9 + i, samples.get(i).copy());
        for (int i = 0; i < samples.size(); i++) menu.clicked(27 + i, 0, ClickType.QUICK_MOVE, player);
        holds(helper, chest, samples, "moved into the chest");
        holds(helper, player.getInventory(), List.of(), "left in the inventory");
        for (int i = 0; i < samples.size(); i++) menu.clicked(i, 0, ClickType.QUICK_MOVE, player);
        holds(helper, chest, List.of(), "left in the chest");
        holds(helper, player.getInventory(), samples, "moved back");
        helper.succeed();
    }

    /** Two equal magazines are among the samples. They must stay two. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void magazinesKeepTheirIdentityInASavedBarrel(GameTestHelper helper) {
        isolated(helper);
        var registries = helper.getLevel().registryAccess();
        var state = Blocks.BARREL.defaultBlockState();
        var barrel = new BarrelBlockEntity(BlockPos.ZERO, state);
        for (var sample : samples())
            helper.assertTrue(HopperBlockEntity.addItem(null, barrel, sample.copy(), null).isEmpty(), "hopper kept a magazine");
        holds(helper, barrel, samples(), "moved by a hopper");
        var loaded = BlockEntity.loadStatic(BlockPos.ZERO, state, barrel.saveWithFullMetadata(registries), registries);
        helper.assertTrue(loaded instanceof BarrelBlockEntity, "barrel not loaded");
        holds(helper, (BarrelBlockEntity) loaded, samples(), "saved and loaded");
        helper.succeed();
    }

    /** What the client shows and, in the creative inventory, sends back. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void magazinesKeepTheirIdentityOnTheClient(GameTestHelper helper) {
        isolated(helper);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        try {
            for (var sample : samples()) {
                ItemStack.OPTIONAL_STREAM_CODEC.encode(buffer, sample);
                var received = ItemStack.OPTIONAL_STREAM_CODEC.decode(buffer);
                helper.assertTrue(ItemStack.matches(sample, received), "changed on the way: " + describe(sample));
            }
            helper.assertTrue(!buffer.isReadable(), "data left over");
        } finally {
            buffer.release();
        }
        helper.succeed();
    }

    /** A slot cuts loose rounds down to their limit when it is written. Rounds in a magazine must not be cut. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void loadedRoundsAreNotCutByASlot(GameTestHelper helper) {
        isolated(helper);
        var barrel = new BarrelBlockEntity(BlockPos.ZERO, Blocks.BARREL.defaultBlockState());
        var shell = magazine("Old pack", rounds("test:gone", 30, 1));
        barrel.setItem(0, shell.copy());
        holds(helper, barrel, List.of(shell), "after the stack limit dropped");
        helper.succeed();
    }

    /** All TaCZ rounds are one item, so a bench for one caliber has to look at AmmoId. Testing the item is not enough. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void benchForOneCaliberRefusesTheOthers(GameTestHelper helper) {
        isolated(helper);
        var flag = AfterfallConfig.ALPHA5_LOGISTICS;
        boolean previous = flag.get();
        try {
            flag.set(true);
            for (var wrong : List.of(rounds("test:556", 20, 60), new ItemStack(Items.PAPER, 20))) {
                var tray = new SimpleContainer(ItemStack.EMPTY, magazine("Empty", ItemStack.EMPTY), wrong.copy());
                helper.assertTrue(bench(tray).fill(20) == 0, "accepted " + describe(wrong));
                holds(helper, tray, List.of(magazine("Empty", ItemStack.EMPTY), wrong), "after a refused fill");

                var loaded = magazine("Loaded", wrong);
                tray = new SimpleContainer(ItemStack.EMPTY, loaded.copy(), ItemStack.EMPTY);
                helper.assertTrue(bench(tray).unpack(20).isEmpty(), "unpacked " + describe(wrong));
                holds(helper, tray, List.of(loaded), "after a refused unpack");
            }
            var tray = new SimpleContainer(ItemStack.EMPTY, magazine("Empty", ItemStack.EMPTY), rounds("test:9mm", 20, 60));
            helper.assertTrue(bench(tray).fill(20) == 20, "refused its own caliber");
            holds(helper, tray, List.of(magazine("Empty", rounds("test:9mm", 20, 60))), "after filling");
        } finally {
            flag.set(previous);
        }
        helper.succeed();
    }

    private static Armory bench(SimpleContainer tray) {
        return new Armory(tray, shell().getItem(), stack -> stack.is(Items.PAPER) && "test:9mm".equals(
                stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString("AmmoId")), 30);
    }

    private static void isolated(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
    }

    private static List<ItemStack> samples() {
        return List.of(magazine("One", rounds("test:9mm", 30, 60)), magazine("One", rounds("test:9mm", 30, 60)),
                magazine("Two", rounds("test:9mm", 7, 60)), magazine("One", rounds("test:556", 30, 60)),
                magazine("Large", rounds("test:50bmg", 10, 10)), magazine("Emptied", ItemStack.EMPTY));
    }

    /** Exactly these stacks in any order, and nothing else. */
    private static void holds(GameTestHelper helper, Container store, List<ItemStack> expected, String when) {
        var open = new ArrayList<>(expected);
        for (int slot = 0; slot < store.getContainerSize(); slot++) {
            var stack = store.getItem(slot);
            if (stack.isEmpty()) continue;
            int match = 0;
            while (match < open.size() && !ItemStack.matches(open.get(match), stack)) match++;
            helper.assertTrue(match < open.size(), when + ": unexpected " + describe(stack));
            open.remove(match);
        }
        helper.assertTrue(open.isEmpty(), when + ": " + open.size() + " missing");
    }

    private static String describe(ItemStack stack) {
        return stack + " " + stack.getComponentsPatch();
    }

    private static ItemStack shell() {
        return new ItemStack(BuiltInRegistries.ITEM.get(
                ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, "field_magazine")));
    }

    private static ItemStack magazine(String name, ItemStack contents) {
        var stack = shell();
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(contents)));
        return stack;
    }

    private static ItemStack rounds(String caliber, int count, int limit) {
        var stack = new ItemStack(Items.PAPER, count);
        var data = new CompoundTag();
        data.putString("AmmoId", caliber);
        CustomData.set(DataComponents.CUSTOM_DATA, stack, data);
        stack.set(DataComponents.MAX_STACK_SIZE, limit);
        return stack;
    }
}
