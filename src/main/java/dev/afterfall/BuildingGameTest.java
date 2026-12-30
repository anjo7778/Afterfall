package dev.afterfall;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class BuildingGameTest {
    private BuildingGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void buildingsLoadByStableId(GameTestHelper helper) {
        var registry = helper.getLevel().registryAccess().registryOrThrow(BuildingBlueprint.REGISTRY);
        for (var name : List.of("clinic", "gatehouse", "guard_room", "storage_annex", "treatment_room")) {
            var building = registry.get(ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, name));
            helper.assertTrue(building != null && building.revision() == 1, "missing building " + name);
            helper.assertTrue(building.room().isEmpty() || building.room().get().hosts().stream().allMatch(registry::containsKey),
                    "unknown parent of " + name);
            var json = BuildingBlueprint.CODEC.encodeStart(JsonOps.INSTANCE, building).getOrThrow();
            helper.assertTrue(BuildingBlueprint.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow().equals(building), "changed by saving " + name);
        }
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void brokenBuildingsAreRefused(GameTestHelper helper) {
        var good = """
                {"revision":1,"category":"test","size":[3,3,3],"foundation":0,
                "clearance":{"north":0,"east":0,"south":0,"west":0,"above":0},
                "doors":[{"id":"door","at":[1,0,2],"width":1,"height":2,"facing":"south","approach":1,"needs_path":false}],
                "stages":[{"id":"shell","requires":[],"box":[0,0,0,2,2,2],"doors":["door"]}],"usable_after":"shell"}""";
        helper.assertTrue(parses(good), "a correct building was refused");
        for (var change : List.of(List.of("\"width\":1", "\"width\":3"), List.of("\"requires\":[]", "\"requires\":[\"roof\"]"),
                List.of("0,0,0,2,2,2", "0,0,0,2,3,2"), List.of("\"doors\":[\"door\"]", "\"doors\":[]"),
                List.of("\"usable_after\":\"shell\"", "\"usable_after\":\"roof\""), List.of("\"revision\":1", "\"revision\":0"))) {
            var broken = good.replace(change.get(0), change.get(1));
            helper.assertTrue(!broken.equals(good) && !parses(broken), "accepted " + change.get(1));
        }
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void ordinaryLootIsNotReplaced(GameTestHelper helper) {
        for (var stack : List.of(new ItemStack(Items.BREAD, 5), new ItemStack(Items.IRON_SWORD), ItemStack.EMPTY)) {
            helper.assertTrue(StoredStackLimits.asStored(stack, helper.getLevel().registryAccess()) == stack, "replaced " + stack);
        }
        helper.succeed();
    }

    /** Loot that another modifier adds is only seen by the last one. See StoredStackLimits. */
    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void stackLimitsRunLast(GameTestHelper helper) {
        int hash = StoredStackLimits.ID.hashCode();
        helper.assertTrue(((hash ^ hash >>> 16) & 0xFFFF) == 0xFFFF, "not in the last bucket: " + StoredStackLimits.ID);
        var file = StoredStackLimits.ID.withPath(path -> "loot_modifiers/" + path + ".json");
        helper.assertTrue(helper.getLevel().getServer().getResourceManager().getResource(file).isPresent(), "missing " + file);
        helper.succeed();
    }

    private static boolean parses(String json) {
        return BuildingBlueprint.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(json)).isSuccess();
    }
}
