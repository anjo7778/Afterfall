package dev.afterfall;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import com.thirstwastaken2.api.ThirstApi;
import com.thirstwastaken2.data.ThirstData;
import com.thirstwastaken2.data.ThirstManager;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Two disposable GameTest processes. Only a synthetic player's serialized data crosses the boundary. */
@GameTestHolder(Afterfall.MOD_ID)
public final class IllnessAndWater {
    private static final String MARKER = "WaterTrialRun";
    private static final InteractionHand MAIN = InteractionHand.MAIN_HAND;
    private static final InteractionHand OFF = InteractionHand.OFF_HAND;

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void hydrationDuringInfection(GameTestHelper h) throws IOException {
        var outbreak = AfterfallConfig.ALPHA1_OUTBREAK;
        var infection = AfterfallConfig.INFECTION;
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer && level.players().isEmpty()
                && !outbreak.get() && !infection.get() && AfterfallConfig.FATIGUE_MINUTES.get() == 20
                && ThirstApi.API_VERSION == 2 && ThirstApi.maxThirst() == 20, "unexpected trial environment");
        var file = Path.of(System.getProperty("afterfall.waterFile"));
        var run = System.getenv("GITHUB_RUN_ID") + "-" + System.getenv("GITHUB_RUN_ATTEMPT");
        try {
            outbreak.set(true);
            infection.set(true);
            h.assertTrue(Infection.enabled(), "missing infection provider");
            switch (System.getProperty("afterfall.waterPass")) {
                case "save" -> {
                    h.assertTrue(!Files.exists(file), "refusing stale data");
                    pairedFatigue(h);
                    save(h, file, run);
                }
                case "restore" -> restore(h, file, run);
                default -> throw new IllegalArgumentException("unknown water pass");
            }
        } finally {
            infection.set(false);
            outbreak.set(false);
        }
        h.assertTrue(!outbreak.get() && !infection.get() && level.players().isEmpty(), "leaked trial state");
        h.succeed();
    }

    private static FakePlayer subject(GameTestHelper h, String name) {
        var p = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), name));
        p.setGameMode(GameType.SURVIVAL);
        p.setPos(h.absolutePos(net.minecraft.core.BlockPos.ZERO).getCenter());
        p.setSprinting(true);
        p.getStats().setValue(p, Stats.CUSTOM.get(Stats.TIME_SINCE_REST), 48_001);
        ThirstManager.set(p, new ThirstData(8, 2, 3.875F, true));
        return p;
    }

    private static void pairedFatigue(GameTestHelper h) {
        var patient = subject(h, "WaterPatient");
        var control = subject(h, "WaterControl");
        try {
            h.assertTrue(patient.isSprinting() && control.isSprinting()
                    && Infection.expose(patient, Exposure.BITE, EquipmentSlot.HEAD, 99), "invalid fever setup");
            patient.tickCount = 19;
            SurvivalNeeds.tick(new PlayerTickEvent.Post(patient));
            h.assertTrue(Infection.remaining(patient) == Infection.ONSET
                    && patient.getFoodData().getExhaustionLevel() == 0, "early charge");
            sample(h, patient, control, 20, 3599, 0);
            h.assertTrue(Infection.suppress(patient), "treatment failed");
            sample(h, patient, control, 40, 3599, 1799);
            for (int i = 0; i < 1798; i++) Infection.second(patient);
            sample(h, patient, control, 60, 3599, 0);
            sample(h, patient, control, 80, 3598, 0);
        } finally {
            patient.discard();
            control.discard();
        }
    }

    private static void sample(GameTestHelper h, FakePlayer patient, FakePlayer control,
                               int tick, int remaining, int reserve) {
        // Same vanilla activity, climate and provider tick. Only the patient gets Afterfall's surcharge.
        patient.tickCount = control.tickCount = tick;
        patient.causeFoodExhaustion(1);
        control.causeFoodExhaustion(1);
        SurvivalNeeds.tick(new PlayerTickEvent.Post(patient));
        ThirstManager.tickPlayer(patient);
        ThirstManager.tickPlayer(control);
        var water = ThirstManager.get(patient);
        var baseline = ThirstManager.get(control);
        float food = patient.getFoodData().getExhaustionLevel();
        float ordinary = control.getFoodData().getExhaustionLevel();
        LogUtils.getLogger().info("AF_WATER_PAIR tick={} infection={} dose={} food={}/{} water={}/{} drain={}/{}",
                tick, Infection.remaining(patient), Infection.reserve(patient), food, ordinary,
                water.thirst(), water.quenched(), water.exhaustion(), baseline.exhaustion());
        h.assertTrue(food == tick / 20 * 1.25F && ordinary == tick / 20
                && Infection.remaining(patient) == remaining && Infection.reserve(patient) == reserve,
                "wrong hunger or illness clock at " + tick);
        h.assertTrue(water.equals(baseline) && Hydration.read(patient).orElse(-1) == water.thirst()
                && (tick != 20 || water.quenched() == 1 && water.thirst() == 8),
                "missing vanilla drain or extra fatigue drain at " + tick);
    }

    private static void save(GameTestHelper h, Path file, String run) throws IOException {
        var level = h.getLevel();
        var p = h.makeMockPlayer(GameType.SURVIVAL);
        p.getPersistentData().putString(MARKER, run);
        ThirstManager.set(p, new ThirstData(8, 0, 0.5F, true));
        p.setHealth(10);
        p.getFoodData().setFoodLevel(13);
        Wounds.injure(p, level.damageSources().mobAttack(EntityType.HUSK.create(level)), 4);
        h.assertTrue(Infection.expose(p, Exposure.BITE, EquipmentSlot.HEAD, 99), "missing bite");
        Infection.second(p);
        p.setItemInHand(OFF, new ItemStack(Afterfall.SUPPRESSANT.get(), 2));
        p.getOffhandItem().use(level, p, OFF);
        Infection.second(p);
        p.getOffhandItem().use(level, p, OFF);
        p.getInventory().setItem(12, new ItemStack(Afterfall.BANDAGE.get(), 2));
        h.assertTrue(Hydration.read(p).orElse(-1) == 8 && Infection.reserve(p) == 1799
                && p.getOffhandItem().getCount() == 1, "treatment changed water or stacked");
        var water = ThirstApi.waterBottle(2);
        h.assertTrue(ThirstApi.purity(water) == 2 && !ThirstApi.isSalt(water), "expected clean water");
        p.setItemInHand(MAIN, water);
        p.setItemInHand(MAIN, water.finishUsingItem(level, p));
        savedState(h, p, run);
        NbtIo.writeCompressed(p.saveWithoutId(new CompoundTag()), file);
        p.discard();
        LogUtils.getLogger().info("AF_WATER_SAVE PASS water=14 reserve=2 infection=3599 dose=1799 bleeding=60");
    }

    private static void savedState(GameTestHelper h, Player p, String run) {
        h.assertTrue(run.equals(p.getPersistentData().getString(MARKER))
                && p.getFoodData().getFoodLevel() == 13 && p.getHealth() == 10 && Wounds.remaining(p) == 60
                && Infection.remaining(p) == 3599 && Infection.reserve(p) == 1799, "patient data changed");
        h.assertTrue(p.getMainHandItem().is(Items.GLASS_BOTTLE) && p.getOffhandItem().is(Afterfall.SUPPRESSANT.get())
                && p.getInventory().countItem(Items.GLASS_BOTTLE) == 1
                && p.getInventory().countItem(Afterfall.SUPPRESSANT.get()) == 1
                && p.getInventory().getItem(12).is(Afterfall.BANDAGE.get())
                && p.getInventory().countItem(Afterfall.BANDAGE.get()) == 2, "changed saved supplies");
        checkWater(h, p);
    }

    private static void checkWater(GameTestHelper h, Player p) {
        h.assertTrue(ThirstManager.get(p).equals(new ThirstData(14, 2, 0.5F, true))
                && Hydration.read(p).orElse(-1) == 14 && ThirstApi.quenched(p) == 2, "changed provider state");
    }

    private static void restore(GameTestHelper h, Path file, String run) throws IOException {
        var level = h.getLevel();
        var p = h.makeMockPlayer(GameType.SURVIVAL);
        h.assertTrue(Files.isRegularFile(file) && !p.getPersistentData().contains(MARKER), "missing original save");
        p.load(NbtIo.readCompressed(file, NbtAccounter.create(1_048_576L)));
        savedState(h, p, run);
        p.getOffhandItem().use(level, p, OFF);
        savedState(h, p, run);
        var dressing = p.getInventory().getItem(12);
        p.getInventory().setItem(12, dressing.finishUsingItem(level, p));
        h.assertTrue(Wounds.remaining(p) == 0 && p.getHealth() == 12 && Infection.remaining(p) == 3599
                && Infection.reserve(p) == 1799, "bandage affected infection");
        checkWater(h, p);
        for (int i = 0; i < 1799; i++) Infection.second(p);
        h.assertTrue(Infection.reserve(p) == 0 && Infection.remaining(p) == 3599, "incorrect expiry");
        Infection.second(p);
        p.getOffhandItem().use(level, p, OFF);
        var restored = h.makeMockPlayer(GameType.SURVIVAL);
        restored.load(p.saveWithoutId(new CompoundTag()));
        h.assertTrue(Infection.remaining(restored) == 3598 && Infection.reserve(restored) == 1800
                && Wounds.remaining(restored) == 0 && restored.getHealth() == 12
                && restored.getInventory().countItem(Afterfall.SUPPRESSANT.get()) == 0
                && restored.getInventory().countItem(Afterfall.BANDAGE.get()) == 1
                && restored.getInventory().countItem(Items.GLASS_BOTTLE) == 1, "incorrect renewed treatment");
        checkWater(h, restored);
        p.discard();
        restored.discard();
        LogUtils.getLogger().info("AF_WATER_RESTORE PASS water=14 reserve=2 infection=3598 dose=1800 bleeding=0");
    }
}
