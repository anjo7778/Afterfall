package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.kinetics.crafter.RecipeGridHandler;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.items.wrapper.RecipeWrapper;

/** Recipe-level resource check. Fixtures supply raw materials, not machine outputs. */
record PowerCrafting(GameTestHelper h) {
    ItemStack alternator() {
        var plates = new ArrayList<ItemStack>();
        var wires = new ArrayList<ItemStack>();
        for (int i = 0; i < 8; i++) {
            plates.add(make("create:pressing/iron_ingot", new SingleRecipeInput(new ItemStack(Items.IRON_INGOT)),
                    "create:iron_sheet", 1));
            var copper = make("create:pressing/copper_ingot", new SingleRecipeInput(new ItemStack(Items.COPPER_INGOT)),
                    "create:copper_sheet", 1);
            var pair = make("createaddition:rolling/copper_plate", mill(copper), "createaddition:copper_wire", 2);
            wires.add(pair.split(1));
            wires.add(pair);
        }
        var rods = make("createaddition:rolling/iron_ingot", mill(new ItemStack(Items.IRON_INGOT)),
                "createaddition:iron_rod", 2);
        var blanks = make("createaddition:crafting/spool", CraftingInput.of(1, 3,
                List.of(plates.removeLast(), rods.split(1), plates.removeLast())), "createaddition:spool", 24);
        var spools = new ArrayList<ItemStack>();
        var air = ItemStack.EMPTY;
        for (int i = 0; i < 4; i++) {
            var grid = CraftingInput.of(3, 3, List.of(air, wires.removeLast(), air,
                    wires.removeLast(), blanks.split(1), wires.removeLast(), air, wires.removeLast(), air));
            spools.add(make("createaddition:crafting/copper_spool", grid, "createaddition:copper_spool", 1));
        }
        var slots = new ArrayList<ItemStack>();
        for (char key : String.join("", "  A  ", " ISI ", "ISRSI", " ISI ", "  A  ").toCharArray()) {
            slots.add(switch (key) {
                case 'A' -> make("create:crafting/materials/andesite_alloy", CraftingInput.of(2, 2,
                        List.of(new ItemStack(Items.IRON_NUGGET), new ItemStack(Items.ANDESITE),
                                new ItemStack(Items.ANDESITE), new ItemStack(Items.IRON_NUGGET))),
                        "create:andesite_alloy", 1);
                case 'I' -> plates.removeLast();
                case 'R' -> rods.split(1);
                case 'S' -> spools.removeLast();
                default -> air;
            });
        }
        h.assertTrue(blanks.getCount() == 20 && wires.isEmpty() && plates.isEmpty()
                && rods.isEmpty() && spools.isEmpty(), "unbalanced alternator resources");
        var id = "createaddition:mechanical_crafting/alternator";
        var recipe = recipe(id);
        var missing = new ArrayList<>(slots);
        missing.set(12, air);
        h.assertTrue(!recipe.matches(CraftingInput.of(5, 5, slots), h.getLevel()), "ordinary crafting bypass");
        h.assertTrue(mechanical(missing).isEmpty(), "missing iron rod");
        var result = mechanical(slots);
        h.assertTrue(result.getCount() == 1 && result.is(WaterRig.state("createaddition:alternator").getBlock().asItem()),
                "wrong mechanical result " + result);
        LogUtils.getLogger().info("AF_CRAFT PASS alternator, 20 blank spools left");
        return result;
    }

    // Use the pinned Create grid format and its normal mechanical recipe lookup.
    private ItemStack mechanical(List<ItemStack> slots) {
        var entries = new ListTag();
        var registries = h.getLevel().registryAccess();
        for (int i = 0; i < slots.size(); i++) {
            if (slots.get(i).isEmpty()) continue;
            var entry = new CompoundTag();
            entry.putInt("x", i % 5);
            entry.putInt("y", 4 - i / 5);
            entry.put("item", slots.get(i).save(registries));
            entries.add(entry);
        }
        var tag = new CompoundTag();
        tag.put("Grid", entries);
        var group = RecipeGridHandler.GroupedItems.read(tag, registries);
        var result = RecipeGridHandler.tryToApplyRecipe(h.getLevel(), group);
        return result == null ? ItemStack.EMPTY : result;
    }

    private RecipeWrapper mill(ItemStack material) {
        var inventory = new ItemStackHandler(1);
        inventory.setStackInSlot(0, material);
        return new RecipeWrapper(inventory);
    }

    @SuppressWarnings("unchecked")
    private Recipe<RecipeInput> recipe(String id) {
        return (Recipe<RecipeInput>) h.getLevel().getRecipeManager().byKey(ResourceLocation.parse(id))
                .orElseThrow(() -> new IllegalStateException("Missing " + id)).value();
    }

    private ItemStack make(String id, RecipeInput input, String output, int count) {
        var recipe = recipe(id);
        h.assertTrue(recipe.matches(input, h.getLevel()), "recipe mismatch " + id);
        var result = recipe.assemble(input, h.getLevel().registryAccess()).copy();
        h.assertTrue(result.getCount() == count && BuiltInRegistries.ITEM.getKey(result.getItem())
                .equals(ResourceLocation.parse(output)), "unexpected yield " + id + " " + result);
        return result;
    }
}
