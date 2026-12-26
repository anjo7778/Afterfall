package dev.afterfall;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class OutbreakGameTest {
    private OutbreakGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void civilianLossRequiresZombie(GameTestHelper helper) {
        var villager = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 0, 1, 0);
        var zombie = helper.spawnWithNoFreeWill(EntityType.ZOMBIE, 0, 1, 0);
        var sources = helper.getLevel().damageSources();
        var loss = new LivingDeathEvent(villager, sources.mobAttack(zombie));
        helper.assertTrue(EmergencyCare.isCivilianLoss(loss), "missed zombie attack");
        loss.setCanceled(true);
        helper.assertTrue(!EmergencyCare.isCivilianLoss(loss), "counted cancelled attack");
        helper.assertTrue(!EmergencyCare.isCivilianLoss(new LivingDeathEvent(villager, sources.fall())),
                "counted unrelated death");
        helper.assertTrue(!EmergencyCare.isCivilianLoss(new LivingDeathEvent(zombie, sources.mobAttack(zombie))),
                "counted non-civilian death");
        villager.discard();
        zombie.discard();
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void dailyReportFollowsPlayerData(GameTestHelper helper) {
        var original = helper.makeMockPlayer(GameType.SURVIVAL);
        var data = new RegionalOutbreak();
        CompoundTag other = new CompoundTag();
        other.putInt("otherMod", 7);
        original.getPersistentData().put(Player.PERSISTED_NBT_TAG, other);
        helper.assertTrue(OutbreakBroadcasts.deliver(original, data, 42), "missed first report");
        var restored = helper.makeMockPlayer(GameType.SURVIVAL);
        var persisted = original.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).copy();
        helper.assertTrue(persisted.getInt("otherMod") == 7, "cleared unrelated data");
        restored.getPersistentData().put(Player.PERSISTED_NBT_TAG, persisted);
        helper.assertTrue(!OutbreakBroadcasts.deliver(restored, data, 42), "duplicate after copy");
        data.advance(7);
        helper.assertTrue(OutbreakBroadcasts.deliver(restored, data, 42), "missed latest report");
        helper.assertTrue(!OutbreakBroadcasts.deliver(restored, data, 42), "sent a backlog");
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void bellReportUsesItsOwnDistrictAcrossZero(GameTestHelper helper) {
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(-0.5, 64, -0.5);
        var bell = new BlockPos(0, 64, -1);
        var post = District.at(bell.getX(), bell.getZ());
        var data = new RegionalOutbreak();
        long seed = 42;
        helper.assertTrue(data.useAid(seed, post)
                && data.dispatch(seed, post, DistrictService.HOSPITAL, () -> true), "setup failed");
        String key = "message.afterfall.outbreak.";
        var local = Component.translatable(key + "header", 1L, -1, -1)
                .append(Component.translatable(key + "open"))
                .append(Component.translatable(key + "stock", 4, 2))
                .append(Component.translatable(key + "care"));
        var remote = Component.translatable(key + "header", 1L, 0, -1)
                .append(Component.translatable(key + "across_border"))
                .append(Component.translatable(key + "open"))
                .append(Component.translatable(key + "stock", 3, 1))
                .append(Component.translatable(key + "care"));
        helper.assertTrue(OutbreakBroadcasts.report(player, data, seed, bell).equals(remote),
                "report disagrees with the bell's district");
        for (int i = 0; i < District.MAX_LOSSES; i++) data.recordLoss(post);
        var closed = OutbreakBroadcasts.report(player, data, seed, bell).getSiblings();
        helper.assertTrue(closed.size() == 2 && closed.get(1).equals(Component.translatable(key + "offline")),
                "closed post advertised local supplies");
        helper.assertTrue(OutbreakBroadcasts.report(player, data, seed).equals(local)
                && OutbreakBroadcasts.report(player, data, seed, bell.west()).equals(local),
                "daily bulletin or same-district contact switched districts");
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void exhaustedClinicKeepsItsStageAndSeparateSupplyAdvice(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer,
                "disposable server only");
        var preview = AfterfallConfig.ALPHA1_OUTBREAK;
        var infection = AfterfallConfig.INFECTION;
        boolean oldPreview = preview.get(), oldInfection = infection.get();
        try {
            preview.set(true);
            infection.set(true);
            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            var district = District.at(player.getBlockX(), player.getBlockZ());
            var data = new RegionalOutbreak();
            long seed = 42;
            for (int i = 0; i < District.MAX_AID; i++) helper.assertTrue(data.useAid(seed, district), "missing kit");
            var zombie = EntityType.ZOMBIE.create(helper.getLevel());
            Wounds.injure(player, player.damageSources().mobAttack(zombie), 3);
            helper.assertTrue(Infection.expose(player, Exposure.BITE, EquipmentSlot.HEAD, 0),
                    "infection setup");
            String key = "message.afterfall.outbreak.";
            var first = OutbreakBroadcasts.report(player, data, seed).getSiblings();
            helper.assertTrue(first.size() == 3 && first.get(0).equals(Component.translatable(key + "open"))
                    && first.get(1).equals(Component.translatable(key + "stock", 0, 2))
                    && first.get(2).equals(Component.translatable(key + "dispatch_bandage")), "incorrect fallback at open clinic");
            for (int i = 0; i < 2; i++) helper.assertTrue(data.dispatch(seed, district, DistrictService.HOSPITAL, () -> true),
                    "the report consumed a hospital call");
            var empty = OutbreakBroadcasts.report(player, data, seed).getSiblings();
            helper.assertTrue(empty.get(1).equals(Component.translatable(key + "stock", 0, 0))
                    && empty.contains(Component.translatable(key + "field_dose"))
                    && empty.contains(Component.translatable(key + "salvage_bandage")), "missing field alternatives");
            data.advance(9);
            var closed = OutbreakBroadcasts.report(player, data, seed).getSiblings();
            helper.assertTrue(closed.size() == 3 && closed.get(0).equals(Component.translatable(key + "offline"))
                    && closed.contains(Component.translatable(key + "salvage_bandage"))
                    && closed.contains(Component.translatable(key + "field_dose")), "closed clinic offered service");
            infection.set(false);
            Wounds.treat(player, 2);
            helper.assertTrue(OutbreakBroadcasts.report(player, data, seed).getSiblings().size() == 1,
                    "unneeded or disabled advice after treatment");
        } finally {
            infection.set(oldInfection);
            preview.set(oldPreview);
        }
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void districtStorageSurvivesReopen(GameTestHelper helper) throws IOException {
        Path dir = Files.createTempDirectory("afterfall-test-");
        Path file = dir.resolve(RegionalOutbreak.FILE_NAME + ".dat");
        // The IO worker still scans the directory after moving the completed file.
        // Register in reverse deletion order, including cleanup for failed assertions.
        dir.toFile().deleteOnExit();
        file.toFile().deleteOnExit();
        var registries = helper.getLevel().registryAccess();
        var storage = new DimensionDataStorage(dir.toFile(), DataFixers.getDataFixer(), registries);
        var home = new District(-3, 4);
        var data = RegionalOutbreak.fromStorage(storage, 2);
        data.recordLoss(home);
        helper.assertTrue(data.useAid(42, home), "could not spend first kit");
        helper.assertTrue(data.dispatch(42, home, DistrictService.MILITARY, () -> true), "ration denied");
        var before = data.report(42, home);
        storage.save();

        // NeoForge writes a temporary file asynchronously and moves it into place.
        // Poll across ticks without stalling the server or racing the IO worker.
        helper.succeedWhen(() -> {
            helper.assertTrue(Files.isRegularFile(file), "waiting for district save to finish");
            var reopened = new DimensionDataStorage(dir.toFile(), DataFixers.getDataFixer(), registries);
            var restored = RegionalOutbreak.fromStorage(reopened, 1);
            helper.assertTrue(restored.day() == 2, "world day rewound after reopening storage");
            helper.assertTrue(restored.report(42, home).equals(before), "district changed after reopening storage");
            helper.assertTrue(restored.remaining(42, home, DistrictService.MILITARY) == 1,
                    "lost ration history after reopening storage");
            helper.assertTrue(!restored.isDirty(), "reading unchanged data should not schedule a write");
        });
    }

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
        cleric.discard();
        helper.succeed();
    }
}
