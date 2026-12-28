package dev.afterfall;

import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.biome.MobSpawnSettings.SpawnerData;
import net.minecraft.util.random.WeightedRandomList;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class PopulationGameTest {
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void outbreakPopulation(GameTestHelper helper) {
        var level = helper.getLevel();
        helper.assertTrue(level.getServer() instanceof GameTestServer, "isolated server only");
        var flag = AfterfallConfig.ALPHA1_OUTBREAK;
        boolean previous = flag.get();
        var person = EntityType.VILLAGER.create(level);
        person.setVillagerData(person.getVillagerData().setProfession(VillagerProfession.CLERIC));
        var zombie = EntityType.ZOMBIE.create(level);
        var guard = EntityType.IRON_GOLEM.create(level);
        var pos = helper.absolutePos(net.minecraft.core.BlockPos.ZERO).getCenter();
        try {
            flag.set(false);
            var control = EntityType.PIG.create(level);
            control.moveTo(pos);
            helper.assertTrue(level.addFreshEntity(control), "ordinary mode filtered a pig");
            control.discard();
            flag.set(true);
            var pool = WeightedRandomList.create(new SpawnerData(EntityType.ZOMBIE, 10, 1, 3),
                    new SpawnerData(EntityType.SKELETON, 10, 1, 3));
            var first = NeoForge.EVENT_BUS.post(new LevelEvent.PotentialSpawns(level,
                    MobCategory.MONSTER, person.blockPosition(), pool));
            var second = NeoForge.EVENT_BUS.post(new LevelEvent.PotentialSpawns(level,
                    MobCategory.MONSTER, person.blockPosition(), pool));
            helper.assertTrue(first.getSpawnerDataList().size() == 1
                    && first.getSpawnerDataList().getFirst().type == Population.ZOMBIE.get()
                    && second.getSpawnerDataList().contains(first.getSpawnerDataList().getFirst())
                    && pool.unwrap().size() == 2, "invalid or unstable natural spawn pool");
            var animals = NeoForge.EVENT_BUS.post(new LevelEvent.PotentialSpawns(level,
                    MobCategory.CREATURE, person.blockPosition(), WeightedRandomList.create(
                            new SpawnerData(EntityType.COW, 10, 1, 3))));
            helper.assertTrue(animals.isCanceled(), "passive spawns active");
            for (var mob : List.of(person, zombie, guard, EntityType.PIG.create(level),
                    EntityType.SKELETON.create(level), EntityType.WANDERING_TRADER.create(level))) {
                mob.moveTo(pos);
                mob.setNoAi(true);
                helper.assertTrue(!level.addFreshEntity(mob), "admitted " + mob.getType());
            }
            var stand = EntityType.ARMOR_STAND.create(level);
            stand.moveTo(pos);
            helper.assertTrue(level.addFreshEntity(stand), "blocked non-mob");
            stand.discard();
            for (var allowed : List.of(Population.ZOMBIE.get().create(level), Population.HUMAN.get().create(level))) {
                allowed.moveTo(pos);
                helper.assertTrue(level.addFreshEntity(allowed), "blocked Afterfall mob");
                allowed.discard();
            }
        } finally {
            flag.set(previous);
        }
        helper.runAfterDelay(2, () -> {
            helper.assertTrue(level.getEntity(person.getUUID()) instanceof Survivor s && s.role() == Survivor.MEDIC,
                    "missing replacement medic");
            helper.assertTrue(level.getEntity(guard.getUUID()) instanceof Survivor s && s.role() == Survivor.GUARD,
                    "missing replacement guard");
            helper.assertTrue(level.getEntity(zombie.getUUID()) instanceof Infected, "missing infected");
            for (var source : List.of(person, zombie, guard)) level.getEntity(source.getUUID()).discard();
            helper.succeed();
        });
    }
}
