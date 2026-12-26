package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** An isolated wheel trough powers the finite intake through a removable shaft and a 2:1 gear pair. */
@GameTestHolder(Afterfall.MOD_ID)
public final class WheelIntakeGameTest {
    private WheelIntakeGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void wheelIntake(GameTestHelper h) {
        var level = h.getLevel();
        var pool = h.absolutePos(new BlockPos(1, 13, 1));
        var parts = new Parts(h);
        parts.craft();
        var wall = Blocks.GLASS.defaultBlockState();
        for (var face : Direction.values()) {
            if (face != Direction.UP) level.setBlockAndUpdate(pool.relative(face), wall);
        }
        level.setBlockAndUpdate(pool.above(3), parts.take("fluid_tank"));
        for (int y : new int[]{1, 2}) {
            level.setBlockAndUpdate(pool.above(y), parts.take("mechanical_pump")
                    .setValue(BlockStateProperties.FACING, Direction.UP));
            level.setBlockAndUpdate(pool.above(y).east(), parts.take("cogwheel")
                    .setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
        }
        // Large cog diagonally meshes with the top small cog. Leave the shaft gap empty.
        var large = pool.offset(2, 2, 1);
        var wheel = large.above(2);
        level.setBlockAndUpdate(large, parts.take("large_cogwheel")
                .setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
        level.setBlockAndUpdate(wheel, parts.take("water_wheel")
                .setValue(BlockStateProperties.FACING, Direction.UP));
        // A separate covered-bottom channel flows east past the south side of the horizontal wheel.
        for (int x = -1; x <= 1; x++) {
            var p = wheel.offset(x, 0, 1);
            level.setBlockAndUpdate(p.below(), wall);
            level.setBlockAndUpdate(p.south(), wall);
            if (x != 0) level.setBlockAndUpdate(p.north(), wall);
        }
        level.setBlockAndUpdate(wheel.south().west(2), wall);
        level.setBlockAndUpdate(wheel.south().east(2), wall);
        level.setBlockAndUpdate(wheel.south().west(), Blocks.WATER.defaultBlockState());

        var player = h.makeMockPlayer(GameType.SURVIVAL);
        var shaft = large.above();
        player.setPos(shaft.getX() + 0.5, shaft.getY() - 1, shaft.getZ() - 1.5);
        player.setXRot(-90);
        for (int tick : new int[]{35, 80, 400, 520, 620, 900}) {
            h.runAtTickTime(tick, () -> {
                boolean connected = tick != 35 && tick != 520;
                var driver = (KineticBlockEntity) level.getBlockEntity(wheel);
                var lower = (KineticBlockEntity) level.getBlockEntity(pool.above());
                var upper = (KineticBlockEntity) level.getBlockEntity(pool.above(2));
                h.assertTrue(driver.hasNetwork() && Math.abs(driver.getSpeed()) == 8, "wheel stopped");
                var network = driver.getOrCreateNetwork();
                float stress = network.calculateStress();
                float capacity = network.calculateCapacity();
                LogUtils.getLogger().info("AF_WHEEL tick={} wheel={} pumps={}/{} stress={} capacity={}",
                        tick, driver.getSpeed(), lower.getSpeed(), upper.getSpeed(), stress, capacity);
                h.assertTrue(network.sources.size() == 1 && network.sources.containsKey(driver),
                        "wheel must be the sole power source");
                for (var pump : new KineticBlockEntity[]{lower, upper}) {
                    h.assertTrue(!pump.isOverStressed() && Math.abs(pump.getSpeed()) == (connected ? 16 : 0)
                            && network.members.containsKey(pump) == connected, "wrong pump drive at " + tick);
                }
                h.assertTrue(stress <= capacity && (!connected || stress > 0), "unexpected shaft load");
            });
        }
        IntakeGameTest.verifyDraws(h, pool, "AF_WHEEL", on -> {
            if (on) {
                h.assertTrue(level.isEmptyBlock(shaft), "shaft already connected");
                var stack = parts.unit("shaft");
                var item = stack.getItem();
                player.setItemInHand(InteractionHand.MAIN_HAND, stack);
                var hit = new BlockHitResult(large.getCenter().add(0, 0.5, 0), Direction.UP, large, false);
                h.assertTrue(stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit)).consumesAction()
                        && stack.isEmpty() && level.getBlockState(shaft).getBlock().asItem() == item,
                        "Survival shaft placement failed");
            } else {
                h.assertTrue(level.destroyBlock(shaft, true, player) && level.isEmptyBlock(shaft),
                        "failed to disconnect wheel");
                if (parts.shafts.isEmpty()) parts.checkRemainder();
            }
        });
    }

    /** Feed actual recipe outputs into the next grid. The rig supplies processed materials and a barrel. */
    private static final class Parts {
        private final GameTestHelper h;
        private final ArrayList<ItemStack> stock = new ArrayList<>();
        private ItemStack shafts;

        Parts(GameTestHelper h) {
            this.h = h;
        }

        void craft() {
            stock.add(new ItemStack(Items.ANDESITE, 4));
            stock.add(new ItemStack(Items.IRON_NUGGET, 4));
            stock.add(new ItemStack(Items.OAK_PLANKS, 14));
            stock.add(new ItemStack(Items.COPPER_INGOT));
            stock.add(new ItemStack(Items.BARREL));
            stock.add(new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("create:copper_sheet")), 4));
            for (int i = 0; i < 2; i++) make("andesite_alloy", 2, 1,
                    "minecraft:iron_nugget", "minecraft:andesite", "minecraft:andesite", "minecraft:iron_nugget");
            shafts = make("shaft", 1, 8, "andesite_alloy", "andesite_alloy");
            var plank = "minecraft:oak_planks";
            make("water_wheel", 3, 1, plank, plank, plank, plank, "shaft", plank, plank, plank, plank);
            make("large_cogwheel", 3, 1, "shaft", plank, plank);
            for (int i = 0; i < 4; i++) make("cogwheel", 2, 1, "shaft", plank);
            make("fluid_pipe", 3, 4, "copper_sheet", "minecraft:copper_ingot", "copper_sheet");
            for (int i = 0; i < 2; i++) make("mechanical_pump", 2, 1, "cogwheel", "fluid_pipe");
            make("fluid_tank", 1, 1, "copper_sheet", "minecraft:barrel", "copper_sheet");
            h.assertTrue(shafts.getCount() == 2, "expected two drive shafts");
        }

        ItemStack unit(String name) {
            var id = ResourceLocation.parse(name.contains(":") ? name : "create:" + name);
            return stock.stream().filter(s -> !s.isEmpty() && BuiltInRegistries.ITEM.getKey(s.getItem()).equals(id))
                    .findFirst().orElseThrow(() -> new IllegalStateException("Missing " + id)).split(1);
        }

        BlockState take(String name) {
            return Block.byItem(unit(name).getItem()).defaultBlockState();
        }

        private ItemStack make(String name, int width, int count, String... ingredients) {
            var grid = new ArrayList<ItemStack>();
            for (var ingredient : ingredients) grid.add(unit(ingredient));
            var input = CraftingInput.of(width, ingredients.length / width, grid);
            var group = name.equals("andesite_alloy") ? "materials" : "kinetics";
            var id = ResourceLocation.parse("create:crafting/" + group + "/" + name);
            var recipe = (CraftingRecipe) h.getLevel().getRecipeManager().byKey(id).orElseThrow().value();
            h.assertTrue(recipe.matches(input, h.getLevel()), "invalid recipe " + id);
            var result = recipe.assemble(input, h.getLevel().registryAccess()).copy();
            h.assertTrue(result.getCount() == count && BuiltInRegistries.ITEM.getKey(result.getItem())
                    .equals(ResourceLocation.parse("create:" + name)), "unexpected result " + result);
            stock.add(result);
            return result;
        }

        void checkRemainder() {
            var left = stock.stream().filter(stack -> !stack.isEmpty()).toList();
            h.assertTrue(left.size() == 1 && left.getFirst().getCount() == 2
                    && BuiltInRegistries.ITEM.getKey(left.getFirst().getItem())
                    .equals(ResourceLocation.parse("create:fluid_pipe")), "wrong remainder " + left);
        }
    }
}
