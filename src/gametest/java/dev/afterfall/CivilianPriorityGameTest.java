package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class CivilianPriorityGameTest {
    private CivilianPriorityGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "dispatch", timeoutTicks = 3150)
    public static void distressRespectsExistingCivilianPriorities(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer, "isolated server required");
        // Between the shelter and conversion fixtures so outside witnesses cannot consume a slot.
        h.runAfterDelay(3050, () -> crowd(h));
    }

    private static Villager add(GameTestHelper h, List<Villager> actors) {
        int index = actors.size();
        var villager = h.spawnWithNoFreeWill(EntityType.VILLAGER, 1 + index % 7, 1, 1 + index / 7);
        actors.add(villager);
        return villager;
    }

    private static void crowd(GameTestHelper h) {
        var level = h.getLevel();
        var actors = new ArrayList<Villager>();
        var bell = MemoryModuleType.HEARD_BELL_TIME;
        var caller = add(h, actors);
        var trader = add(h, actors);
        try {
            caller.setSilent(false);
            trader.setVillagerData(trader.getVillagerData().setProfession(VillagerProfession.CLERIC));
            // Inert trade identity only. No menu, movement, trade execution or client input.
            var customer = h.makeMockPlayer(GameType.SURVIVAL);
            trader.setTradingPlayer(customer);
            h.assertTrue(trader.isTrading() && !CivilianAlerts.inDanger(trader), "trade control invalid");

            var priorities = List.of(Activity.PANIC, Activity.PRE_RAID, Activity.RAID);
            var busy = new ArrayList<Villager>();
            for (var activity : priorities) {
                var npc = add(h, actors);
                npc.getBrain().setActiveActivityIfPossible(activity);
                h.assertTrue(npc.getBrain().isActive(activity) && !npc.getBrain().hasMemoryValue(bell),
                        "missing activity control " + activity);
                busy.add(npc);
            }
            var earlier = add(h, actors).getBrain();
            long now = level.getGameTime();
            earlier.setMemoryWithExpiry(bell, now - 30, 43);
            var idle = add(h, actors);
            // Below the cap, so none of the negative controls can pass by being last in a full query.
            CivilianAlerts.warn(level, caller);
            h.assertTrue(idle.getBrain().getMemory(bell).orElseThrow() == now
                    && idle.getBrain().getTimeUntilExpiry(bell) == CivilianAlerts.SHELTER_TICKS,
                    "idle witness missed the new alarm");
            h.assertTrue(trader.getTradingPlayer() == customer && !trader.getBrain().hasMemoryValue(bell),
                    "distress interrupted trade or queued shelter during trade");
            for (int i = 0; i < busy.size(); i++) {
                var brain = busy.get(i).getBrain();
                h.assertTrue(brain.isActive(priorities.get(i)) && !brain.hasMemoryValue(bell),
                        "alarm overrode " + priorities.get(i));
            }
            h.assertTrue(earlier.getMemory(bell).orElseThrow() == now - 30 && earlier.getTimeUntilExpiry(bell) == 43,
                    "alarm replaced or extended an existing bell memory");

            caller.discard();
            var second = add(h, actors);
            second.setSilent(false);
            var crowd = new ArrayList<Villager>();
            for (int i = 0; i < 14; i++) {
                var witness = add(h, actors);
                h.assertTrue(!CivilianAlerts.inDanger(witness) && witness.distanceToSqr(second) <= 16 * 16,
                        "invalid crowd control");
                crowd.add(witness);
            }
            CivilianAlerts.warn(level, second);
            long received = crowd.stream().filter(v -> v.getBrain().hasMemoryValue(bell)).count();
            h.assertTrue(received == 12 && !second.getBrain().hasMemoryValue(bell),
                    "expected 12 of 14 eligible witnesses, got " + received);
            LogUtils.getLogger().info("AF_PRIORITY PASS trade=held panic=held raids=2 oldTimer=43 witnesses={}/14",
                    received);
        } finally {
            trader.setTradingPlayer(null);
            for (var actor : actors) if (!actor.isRemoved()) actor.discard();
        }
        h.succeed();
    }
}
