package dev.afterfall;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class OutbreakGameTest {
    private OutbreakGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void districtSaveRoundTrip(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var data = new RegionalOutbreak();
        var home = new District(0, 0);
        var neighbor = new District(-1, 0);
        data.advance(2);
        data.recordLoss(home);
        data.recordLoss(home);
        helper.assertTrue(data.useAid(0, home), "aid was not available");
        helper.assertTrue(data.isDirty(), "new history would not be saved");
        var untouched = data.report(0, neighbor);
        CompoundTag tag = data.save(new CompoundTag(), registries);
        helper.assertTrue(tag.getList("Districts", Tag.TAG_COMPOUND).size() == 1, "read created an entry");
        var restored = RegionalOutbreak.load(tag, registries);
        restored.advance(1);
        helper.assertTrue(restored.day() == 2, "rewind reset day");
        helper.assertTrue(restored.report(0, home).equals(new District.Report(District.Stage.ISOLATED, 2)),
                "lost aid use or local losses");
        helper.assertTrue(restored.report(0, neighbor).equals(untouched), "impact crossed district boundary");
        restored.advance(50000);
        helper.assertTrue(!restored.useAid(0, neighbor), "untouched district ignored elapsed days");
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void clericAidIsFinite(GameTestHelper helper) {
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var cleric = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 0, 1, 0);
        cleric.setVillagerData(cleric.getVillagerData().setProfession(VillagerProfession.CLERIC));
        var visit = new PlayerInteractEvent.EntityInteract(player, InteractionHand.MAIN_HAND, cleric);
        helper.assertTrue(!EmergencyCare.requestsCare(visit), "normal trade intercepted");
        player.setShiftKeyDown(true);
        helper.assertTrue(EmergencyCare.requestsCare(visit), "cleric not recognized");
        var data = new RegionalOutbreak();
        var home = new District(0, 0);
        player.setHealth(player.getMaxHealth());
        helper.assertTrue(EmergencyCare.treat(player, data, 0, home).equals("healthy"), "healthy visit charged");
        for (int i = 0; i < District.MAX_AID; i++) {
            player.setHealth(10);
            helper.assertTrue(EmergencyCare.treat(player, data, 0, home).equals("treated"), "aid ran out early");
            helper.assertTrue(player.getHealth() == 14, "expected two hearts");
        }
        helper.assertTrue(EmergencyCare.treat(player, data, 0, home).equals("empty"), "unlimited treatment");
        helper.assertTrue(player.getHealth() == 14, "empty district healed the player");
        data.advance(9);
        helper.assertTrue(EmergencyCare.treat(player, data, 0, new District(1, 0)).equals("closed"),
                "offline district provided aid");
        helper.succeed();
    }
}
