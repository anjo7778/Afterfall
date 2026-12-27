package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static dev.afterfall.DistrictService.*;

@GameTestHolder(Afterfall.MOD_ID)
public final class DispatchGameTest {
    private DispatchGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void districtDispatchHistory(GameTestHelper helper) {
        var lookup = helper.getLevel().registryAccess();
        var home = new District(0, 0);
        var other = new District(-1, 0);
        var data = new RegionalOutbreak();
        helper.assertTrue(!data.dispatch(0, home, POLICE, () -> false) && !data.isDirty(),
                "failed response created history");
        data.useAid(0, home);
        var legacy = data.save(new CompoundTag(), lookup);
        var restored = RegionalOutbreak.load(legacy, lookup);
        helper.assertTrue(restored.remaining(0, home, POLICE) == 2 && restored.report(0, home).aid() == 3,
                "legacy v1 migration altered stock");
        helper.assertTrue(restored.dispatch(0, home, POLICE,
                () -> !restored.dispatch(0, home, POLICE, () -> true)), "reentrant dispatch");
        helper.assertTrue(restored.dispatch(0, home, POLICE, () -> true), "second response denied");
        helper.assertTrue(!restored.dispatch(0, home, POLICE, () -> {
            throw new AssertionError("ran action on depleted service");
        }), "infinite response");
        var saved = restored.save(new CompoundTag(), lookup);
        var again = RegionalOutbreak.load(saved, lookup);
        helper.assertTrue(again.remaining(0, home, POLICE) == 0 && again.remaining(0, other, POLICE) == 2
                && again.remaining(0, home, HOSPITAL) == 2 && again.report(0, home).aid() == 3, "stock leaked");
        again.recordLoss(home);
        helper.assertTrue(again.remaining(0, home, HOSPITAL) == 1, "loss did not strain services");
        again.advance(3);
        again.advance(1);
        helper.assertTrue(again.remaining(0, home, HOSPITAL) == 0 && again.remaining(0, home, MILITARY) == 1,
                "isolation or time rewind incorrect");
        again.advance(9);
        helper.assertTrue(!again.dispatch(0, home, MILITARY, () -> true), "offline ration");
        var calls = saved.getList("Districts", Tag.TAG_COMPOUND).getCompound(0).getCompound("DispatchV1");
        calls.putInt("police", -1);
        var invalid = RegionalOutbreak.load(saved, lookup);
        helper.assertTrue(!invalid.readable() && !invalid.isDirty()
                && !invalid.dispatch(0, home, POLICE, () -> true), "corrupt history granted stock");
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "dispatch")
    public static void bellContactRequiresSightAndPreview(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated server required");
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var local = new BlockPos(4, 1, 7);
        helper.setBlock(local.below(), Blocks.STONE);
        helper.setBlock(local, Blocks.BELL);
        var bell = helper.absolutePos(local);
        var flag = AfterfallConfig.ALPHA1_OUTBREAK;
        boolean previous = flag.get();
        try {
            player.moveTo(bell.getX() + 0.5, bell.getY() + 0.5 - player.getEyeHeight(), bell.getZ() - 1.5, 0, 0);
            flag.set(false);
            helper.assertTrue(EmergencyDispatch.contact(player) == null, "preview off");
            flag.set(true);
            helper.assertTrue(helper.getLevel().getBlockState(bell).is(Blocks.BELL), "bell fixture absent");
            helper.assertTrue(bell.equals(EmergencyDispatch.contact(player)), "expected " + bell
                    + " hit " + player.pick(4, 1, false).getLocation() + " from " + player.getEyePosition()
                    + " reach " + player.blockInteractionRange() + " creative " + player.getAbilities().instabuild);
            // Body yaw alone does not turn a living entity's view in the mock.
            player.setYRot(180);
            player.setYHeadRot(180);
            helper.assertTrue(player.getViewVector(1).z < -0.99, "mock did not turn away");
            helper.assertTrue(EmergencyDispatch.contact(player) == null, "stale link after turning away");
            player.moveTo(bell.getX() + 0.5, bell.getY() + 0.5 - player.getEyeHeight(), bell.getZ() - 5.5, 0, 0);
            player.setYHeadRot(0);
            helper.assertTrue(player.getViewVector(1).z > 0.99, "mock did not face the distant bell");
            helper.assertTrue(EmergencyDispatch.contact(player) == null, "remote access");
            player.moveTo(bell.getX() + 0.5, bell.getY() + 0.5 - player.getEyeHeight(), bell.getZ() - 2.5, 0, 0);
            helper.setBlock(local.north(), Blocks.STONE);
            helper.assertTrue(EmergencyDispatch.contact(player) == null, "contact through a wall");
            helper.setBlock(local.north(), Blocks.AIR);
            helper.assertTrue(bell.equals(EmergencyDispatch.contact(player)), "contact failed after clearing wall");
        } finally {
            flag.set(previous);
            helper.setBlock(local, Blocks.AIR);
        }
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void supplyDeskChargesOnlyOnDelivery(GameTestHelper helper) {
        var level = helper.getLevel();
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var data = new RegionalOutbreak();
        var bell = helper.absolutePos(new BlockPos(0, 1, 0));
        var district = District.at(bell.getX(), bell.getZ());
        var staff = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 0, 1, 0);
        try {
            helper.assertTrue(EmergencyDispatch.request(player, level, bell, data, HOSPITAL).equals("no_cleric"),
                    "untrained provider");
            staff.setVillagerData(staff.getVillagerData().setProfession(VillagerProfession.CLERIC));
            staff.getBrain().setMemory(MemoryModuleType.HEARD_BELL_TIME, level.getGameTime());
            helper.assertTrue(EmergencyDispatch.request(player, level, bell, data, HOSPITAL).equals("no_cleric"),
                    "alerted provider");
            staff.getBrain().eraseMemory(MemoryModuleType.HEARD_BELL_TIME);
            var inventory = player.getInventory();
            for (int i = 0; i < 36; i++) inventory.setItem(i, new ItemStack(Items.STONE, 64));
            helper.assertTrue(EmergencyDispatch.request(player, level, bell, data, HOSPITAL).equals("full")
                    && !data.isDirty(), "failed delivery spent stock");
            inventory.clearContent();
            helper.assertTrue(EmergencyDispatch.request(player, level, bell, data, HOSPITAL).equals("hospital")
                    && inventory.countItem(Afterfall.BANDAGE.get()) == 1, "missing bandage");
            var relief = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 0, 1, 0);
            try {
                helper.assertTrue(EmergencyDispatch.request(player, level, bell, data, MILITARY).equals("military")
                        && inventory.countItem(Items.COOKED_BEEF) == 1, "missing ration");
            } finally {
                relief.discard();
            }
            helper.assertTrue(data.remaining(level.getSeed(), district, HOSPITAL) == 1
                    && data.remaining(level.getSeed(), district, MILITARY) == 1
                    && data.report(level.getSeed(), district).aid() == 4, "wrong service charged");
        } finally {
            staff.discard();
        }
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "dispatch")
    public static void patrolOnlyDirectsAnIdleLocalGuard(GameTestHelper helper) {
        var level = helper.getLevel();
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var data = new RegionalOutbreak();
        var bell = helper.absolutePos(new BlockPos(4, 1, 4));
        var guard = helper.spawn(EntityType.IRON_GOLEM, 2, 1, 4);
        var zombie = helper.spawnWithNoFreeWill(EntityType.ZOMBIE, 6, 1, 4);
        try {
            helper.assertTrue(!guard.isNoAi(), "guard AI disabled");
            helper.assertTrue(guard.canAttack(zombie), "guard would refuse this target");
            helper.assertTrue(guard.hasLineOfSight(zombie), "fixture obstructs sight");
            guard.setPlayerCreated(true);
            helper.assertTrue(EmergencyDispatch.request(player, level, bell, data, POLICE).equals("no_patrol")
                    && guard.getTarget() == null && !data.isDirty(), "commandeered player golem");
            guard.setPlayerCreated(false);
            helper.assertTrue(EmergencyDispatch.unavailable(level, bell, POLICE) == null
                    && guard.getTarget() == null && !data.isDirty(), "looking at menu dispatched patrol");
            helper.assertTrue(EmergencyDispatch.request(player, level, bell, data, POLICE).equals("police")
                    && guard.getTarget() == zombie, "no dispatch target");
            helper.assertTrue(EmergencyDispatch.request(player, level, bell, data, POLICE).equals("no_patrol")
                    && data.remaining(level.getSeed(), District.at(bell.getX(), bell.getZ()), POLICE) == 1,
                    "busy guard charged twice");
        } finally {
            guard.discard();
            zombie.discard();
        }
        helper.succeed();
    }
}
