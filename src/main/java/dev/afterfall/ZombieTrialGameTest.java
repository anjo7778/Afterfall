package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.stream.Stream;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Only on the disposable compatibility branch. Never bundle dependency JARs. */
@GameTestHolder(Afterfall.MOD_ID)
public final class ZombieTrialGameTest {
    private ZombieTrialGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void verifyZombieAwareness(GameTestHelper helper) throws Exception {
        for (String id : new String[]{"coroutil", "zombieawareness"}) {
            var mod = ModList.get().getModContainerById(id).orElseThrow().getModInfo();
            var path = mod.getOwningFile().getFile().getFilePath();
            var hash = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path));
            LogUtils.getLogger().info("AF_TRIAL {} {} {} SHA-256 {}", id, mod.getVersion(),
                    path.getFileName(), HexFormat.of().formatHex(hash));
        }
        var zombie = helper.spawn(EntityType.ZOMBIE, 0, 1, 0);
        var skeleton = helper.spawn(EntityType.SKELETON, 0, 1, 0);
        zombie.setPersistenceRequired();
        skeleton.setPersistenceRequired();
        helper.runAfterDelay(20, () -> {
            logGoals(zombie);
            logGoals(skeleton);
            helper.assertTrue(zombie.isAlive() && skeleton.isAlive(), "Trial mobs removed");
            zombie.discard();
            skeleton.discard();
            helper.succeed();
        });
    }

    private static void logGoals(Mob mob) {
        var goals = Stream.concat(mob.goalSelector.getAvailableGoals().stream(),
                        mob.targetSelector.getAvailableGoals().stream())
                .map(goal -> goal.getGoal().getClass().getName()).toList();
        LogUtils.getLogger().info("AF_TRIAL {} goals {}", mob.getType(), goals);
    }
}
