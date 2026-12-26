package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class ShelterGameTest {
    private ShelterGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "hearing", timeoutTicks = 1250)
    public static void shelterAndResumeDuty(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated shelter test only");
        // Use the same batch but wait for the hearing arena and its zombies to clear.
        helper.runAfterDelay(500, () -> prepare(helper, false, false));
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "hearing", timeoutTicks = 2100)
    public static void sealedShelterDoesNotTrapClinicInPanic(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated shelter test only");
        helper.runAfterDelay(1300, () -> prepare(helper, true, false));
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "hearing", timeoutTicks = 3000)
    public static void occupiedShelterDoesNotDisplaceSleeper(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated shelter test only");
        helper.runAfterDelay(2150, () -> prepare(helper, false, true));
    }

    private static void prepare(GameTestHelper helper, boolean sealed, boolean occupied) {
        // A roof, an offset entrance and a real bed. No teleport or navigation commands.
        for (int x = 0; x <= 22; x++) {
            for (int z = 0; z <= 12; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                helper.setBlock(new BlockPos(x, 4, z), Blocks.STONE);
                boolean wall = x == 0 || x == 22 || z == 0 || z == 12 || x == 10 && (sealed || z < 3 || z > 4);
                if (wall) {
                    for (int y = 1; y <= 3; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                }
            }
        }
        var level = helper.getLevel();
        var head = helper.absolutePos(new BlockPos(17, 1, 6));
        var bed = Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.EAST);
        level.setBlock(head.west(), bed.setValue(BedBlock.PART, BedPart.FOOT), 2);
        level.setBlock(head, bed.setValue(BedBlock.PART, BedPart.HEAD), 2);
        // Keep the original occupant asleep through this daytime alarm.
        var sleeper = occupied ? helper.spawnWithNoFreeWill(EntityType.VILLAGER, 17, 1, 6) : null;
        if (sleeper != null) sleeper.startSleeping(head);
        var clerk = helper.spawn(EntityType.VILLAGER, 4, 1, 6);
        clerk.setVillagerData(clerk.getVillagerData().setProfession(VillagerProfession.CLERIC));
        clerk.setVillagerXp(7);
        clerk.getBrain().setMemory(MemoryModuleType.HOME, GlobalPos.of(level.dimension(), head));
        helper.runAfterDelay(5, () -> alarm(helper, clerk, head, sealed, sleeper));
    }

    private static void alarm(GameTestHelper helper, Villager clerk, BlockPos home, boolean sealed, Villager sleeper) {
        var level = helper.getLevel();
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var ledger = new RegionalOutbreak();
        var hospital = DistrictService.HOSPITAL;
        var bell = helper.absolutePos(new BlockPos(8, 1, 3));
        helper.assertTrue(LocalResponders.staff(level, bell, true) == clerk, "clinic did not open");
        helper.assertTrue(LocalResponders.staff(level, bell, false) == null, "one clerk staffed two desks");
        var caller = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 2, 1, 6);
        caller.setSilent(false);
        CivilianAlerts.warn(level, caller);
        caller.discard();
        helper.assertTrue(EmergencyDispatch.request(player, level, bell, ledger, hospital).equals("no_cleric")
                && !ledger.isDirty(), "alarm spent supplies");
        long start = level.getGameTime();
        boolean[] sheltered = {false};
        boolean[] triedToHide = {false};
        boolean[] crossed = {false};
        int wallX = helper.absolutePos(new BlockPos(10, 1, 3)).getX();
        helper.succeedWhen(() -> {
            var brain = clerk.getBrain();
            long elapsed = level.getGameTime() - start;
            if (sleeper != null && (!sleeper.isSleeping() || sleeper.getSleepingPos().filter(home::equals).isEmpty()
                    || !level.getBlockState(home).getValue(BedBlock.OCCUPIED) || clerk.isSleeping())) {
                helper.fail("sheltering evicted the sleeper or took their bed");
                return;
            }
            if (brain.isActive(Activity.HIDE)) triedToHide[0] = true;
            if (clerk.getBlockX() >= wallX) crossed[0] = true;
            if (!sheltered[0] && brain.isActive(Activity.HIDE) && clerk.position().distanceToSqr(home.getCenter()) < 16) {
                sheltered[0] = true;
                LogUtils.getLogger().info("AF_SHELTER arrived at home after {} ticks", elapsed);
            }
            if (sealed) {
                helper.assertTrue(triedToHide[0] && !crossed[0], "missed alarm or crossed a sealed wall");
                helper.assertTrue(elapsed >= 300, "waiting for recovery after alarm");
                helper.assertTrue(level.getBlockState(helper.absolutePos(new BlockPos(10, 1, 3))).is(Blocks.STONE),
                        "shelter wall damaged");
            } else {
                helper.assertTrue(sheltered[0], "did not reach home in hide activity, position=" + clerk.position());
            }
            helper.assertTrue(LocalResponders.safe(level, clerk), "cleric never resumed duty");
            helper.assertTrue(EmergencyDispatch.request(player, level, bell, ledger, hospital).equals("hospital")
                    && player.getInventory().countItem(Afterfall.BANDAGE.get()) == 1, "restored desk failed");
            LogUtils.getLogger().info("AF_SHELTER sealed={} occupied={} care restored after {} ticks",
                    sealed, sleeper != null, elapsed);
            if (sleeper != null) {
                sleeper.stopSleeping();
                sleeper.discard();
            }
            clerk.discard();
        });
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "dispatch")
    public static void dangerBetweenMenuAndDelivery(GameTestHelper helper) {
        var level = helper.getLevel();
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var bell = helper.absolutePos(new BlockPos(4, 1, 4));
        var ledger = new RegionalOutbreak();
        var clerk = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 2, 1, 4);
        clerk.setVillagerData(clerk.getVillagerData().setProfession(VillagerProfession.CLERIC));
        var hospital = DistrictService.HOSPITAL;
        helper.assertTrue(EmergencyDispatch.unavailable(level, bell, hospital) == null, "no opening");
        var zombie = helper.spawn(EntityType.ZOMBIE, 6, 1, 4);
        try {
            helper.assertTrue(clerk.hasLineOfSight(zombie) && !CivilianAlerts.inDanger(clerk),
                    "expected an immediate threat before the next sensor update");
            helper.assertTrue(!LocalResponders.safe(level, clerk)
                    && EmergencyDispatch.request(player, level, bell, ledger, hospital).equals("no_cleric")
                    && !ledger.isDirty(), "stale menu granted supplies");
            for (int y = 1; y <= 3; y++) helper.setBlock(new BlockPos(4, y, 4), Blocks.STONE);
            helper.assertTrue(!clerk.hasLineOfSight(zombie) && LocalResponders.safe(level, clerk),
                    "solid wall did not block the immediate threat");
            var relief = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 1, 1, 4);
            try {
                helper.assertTrue(EmergencyDispatch.request(player, level, bell, ledger, DistrictService.MILITARY)
                        .equals("military") && player.getInventory().countItem(Items.COOKED_BEEF) == 1, "relief desk failed");
            } finally {
                relief.discard();
            }
        } finally {
            zombie.discard();
            clerk.discard();
        }
        helper.succeed();
    }
}
