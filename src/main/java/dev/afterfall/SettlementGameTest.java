package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class SettlementGameTest {
    private SettlementGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void settlementStorageSurvivesReopen(GameTestHelper helper) throws IOException {
        var dir = Files.createTempDirectory("afterfall-alpha4-");
        var file = dir.resolve(SettlementData.FILE_NAME + ".dat");
        dir.toFile().deleteOnExit();
        file.toFile().deleteOnExit();
        var registries = helper.getLevel().registryAccess();
        var storage = new DimensionDataStorage(dir.toFile(), DataFixers.getDataFixer(), registries);
        var data = SettlementData.fromStorage(storage).orElseThrow();
        for (int i = 1; i <= 2; i++) {
            var home = new UUID(1, i);
            var survivor = new UUID(2, i);
            var project = new Project(new UUID(3, i), "afterfall:shelter", 0, 12);
            var role = i == 1 ? Role.CIVILIAN : Role.MILITARY;
            helper.assertTrue(data.found(home, i == 1 ? Owner.PLAYER : Owner.FACTION,
                    new UUID(4, i), 8000 * (i - 1), 0, Optional.of(project)), "founding failed");
            helper.assertTrue(data.register(survivor, role, role.initial, new Needs(2, 3, i),
                    Personality.CAUTIOUS), "registration failed");
            helper.assertTrue(data.recruit(survivor, home), "recruitment failed");
            helper.assertTrue(data.advance(home, project.id(), i * 3), "checkpoint failed");
        }
        var people = data.survivors();
        var sites = data.settlements();
        storage.save();
        helper.succeedWhen(() -> {
            helper.assertTrue(Files.isRegularFile(file), "waiting for settlement save");
            var reopened = new DimensionDataStorage(dir.toFile(), DataFixers.getDataFixer(), registries);
            var loaded = SettlementData.fromStorage(reopened).orElseThrow();
            helper.assertTrue(people.equals(loaded.survivors()), "survivors changed");
            helper.assertTrue(sites.equals(loaded.settlements()), "settlements or project progress changed");
            helper.assertTrue(!loaded.recruit(new UUID(2, 1), new UUID(1, 2)), "duplicate citizen");
            helper.assertTrue(!loaded.isDirty(), "reload or duplicate scheduled a write");
        });
    }
}
