package dev.afterfall;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import com.thirstwastaken2.api.ThirstApi;
import com.thirstwastaken2.data.HealthRegen;
import com.thirstwastaken2.data.ThirstData;
import com.thirstwastaken2.data.ThirstManager;
import com.thirstwastaken2.effect.ThirstEffects;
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
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real provider bottles, deterministic illness rolls, detached player data only. */
@GameTestHolder(Afterfall.MOD_ID)
public final class ContaminatedWater {
    private static final String MARKER = "UnsafeWaterTrial";
    private static final InteractionHand MAIN = InteractionHand.MAIN_HAND;
    private static final InteractionHand OFF = InteractionHand.OFF_HAND;

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void contaminatedWaterDuringInfection(GameTestHelper h) throws IOException {
        var outbreak = AfterfallConfig.ALPHA1_OUTBREAK;
        var infection = AfterfallConfig.INFECTION;
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer && level.players().isEmpty()
                && !outbreak.get() && !infection.get() && ThirstApi.API_VERSION == 2
                && ThirstApi.maxThirst() == 20, "unexpected trial environment");
        var file = Path.of(System.getProperty("afterfall.waterFile"));
        var run = System.getenv("GITHUB_RUN_ID") + "-" + System.getenv("GITHUB_RUN_ATTEMPT");
        boolean save = switch (System.getProperty("afterfall.waterPass")) {
            case "save" -> true;
            case "restore" -> false;
            default -> throw new IllegalArgumentException("unknown water pass");
        };
        h.assertTrue(save ? !Files.exists(file) : Files.isRegularFile(file), "stale or missing save");
        var root = save ? new CompoundTag() : NbtIo.readCompressed(file, NbtAccounter.create(1_048_576L));
        try {
            outbreak.set(true);
            infection.set(true);
            h.assertTrue(Infection.enabled(), "missing infection provider");
            for (int grade = 0; grade < 2; grade++) {
                for (boolean treated : new boolean[] {false, true}) {
                    String id = grade + (treated ? "-suppressed" : "-active");
                    // WaterPurity applies sickness only to ServerPlayer. Never join a player to the world.
                    var p = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "WaterPatient"));
                    p.setGameMode(GameType.SURVIVAL);
                    try {
                        h.assertTrue(!p.getPersistentData().contains(MARKER), "reused patient");
                        if (save) {
                            p.getPersistentData().putString(MARKER, run + id);
                            drink(h, p, grade, treated);
                        } else {
                            p.load(root.getCompound(id));
                        }
                        h.assertTrue((run + id).equals(p.getPersistentData().getString(MARKER)), "wrong save " + id);
                        checkPatient(h, p, grade, treated);
                        if (save) root.put(id, p.saveWithoutId(new CompoundTag()));
                        else firstAid(h, p, grade, treated);
                        LogUtils.getLogger().info("AF_UNSAFE_CASE id={} infection={} dose={} water={} buffer={} kits={}",
                                id, Infection.remaining(p), Infection.reserve(p), ThirstApi.thirst(p),
                                ThirstApi.quenched(p), p.getInventory().countItem(Afterfall.BANDAGE.get()));
                    } finally {
                        p.discard();
                    }
                }
            }
            h.assertTrue(root.size() == 4, "incomplete patient set");
            if (save) NbtIo.writeCompressed(root, file);
        } finally {
            infection.set(false);
            outbreak.set(false);
        }
        h.assertTrue(!outbreak.get() && !infection.get() && level.players().isEmpty(), "leaked trial state");
        LogUtils.getLogger().info(save ? "AF_UNSAFE_SAVE PASS" : "AF_UNSAFE_RESTORE PASS");
        h.succeed();
    }

    private static void drink(GameTestHelper h, Player p, int grade, boolean treated) {
        var level = h.getLevel();
        ThirstManager.set(p, new ThirstData(8, 0, 0.5F, true));
        p.setHealth(10);
        p.getFoodData().setFoodLevel(20);
        Wounds.injure(p, level.damageSources().mobAttack(EntityType.HUSK.create(level)), 4);
        h.assertTrue(Infection.expose(p, Exposure.BITE, EquipmentSlot.HEAD, 99), "missing bite");
        p.setItemInHand(OFF, new ItemStack(Afterfall.SUPPRESSANT.get(), 2));
        if (treated) p.getOffhandItem().use(level, p, OFF);
        Infection.second(p);
        p.getInventory().setItem(12, new ItemStack(Afterfall.BANDAGE.get()));
        var water = ThirstApi.waterBottle(grade);
        h.assertTrue(ThirstApi.purity(water) == grade && !ThirstApi.isSalt(water)
                && !p.hasEffect(ThirstEffects.UPSET_STOMACH) && !p.hasEffect(MobEffects.POISON), "invalid drink");
        p.setItemInHand(MAIN, water);
        // These two effects share one roll. Choose a low roll on this player alone, even on Peaceful.
        var probe = RandomSource.create(0L);
        for (long seed = 0; seed < 65536; seed++) {
            probe.setSeed(seed);
            if (probe.nextFloat() < 0.01F) {
                p.getRandom().setSeed(seed);
                p.setItemInHand(MAIN, water.finishUsingItem(level, p));
                return;
            }
        }
        throw new IllegalStateException("no illness seed");
    }

    private static void checkPatient(GameTestHelper h, Player p, int grade, boolean treated) {
        h.assertTrue(p.getFoodData().getFoodLevel() == 20 && p.getHealth() == 10 && Wounds.remaining(p) == 60
                && Infection.remaining(p) == (treated ? 3600 : 3599) && Infection.reserve(p) == (treated ? 1799 : 0),
                "water or reload changed injury or infection");
        h.assertTrue(p.getMainHandItem().is(Items.GLASS_BOTTLE) && p.getOffhandItem().is(Afterfall.SUPPRESSANT.get())
                && p.getInventory().countItem(Items.GLASS_BOTTLE) == 1
                && p.getInventory().countItem(Afterfall.SUPPRESSANT.get()) == (treated ? 1 : 2)
                && p.getInventory().getItem(12).is(Afterfall.BANDAGE.get())
                && p.getInventory().countItem(Afterfall.BANDAGE.get()) == 1, "saved supplies changed");
        checkIllness(h, p, grade);
        LogUtils.getLogger().info("AF_UNSAFE_TIMERS grade={} treated={} difficulty={} upset={} poison={}",
                grade, treated, p.level().getDifficulty(), p.getEffect(ThirstEffects.UPSET_STOMACH).getDuration(),
                p.getEffect(MobEffects.POISON).getDuration());
    }

    private record Symptoms(int upsetTicks, int amplifier, int poisonTicks) {}

    private static void checkIllness(GameTestHelper h, Player p, int grade) {
        // Pinned provider defaults in ticks. A second application would extend these timers.
        var expected = switch (p.level().getDifficulty()) {
            case PEACEFUL -> grade == 0 ? new Symptoms(400, 0, 160) : new Symptoms(300, 0, 100);
            case EASY -> grade == 0 ? new Symptoms(600, 0, 200) : new Symptoms(400, 0, 160);
            case NORMAL -> grade == 0 ? new Symptoms(900, 1, 400) : new Symptoms(600, 0, 300);
            case HARD -> grade == 0 ? new Symptoms(1200, 1, 600) : new Symptoms(900, 1, 400);
        };
        var upset = p.getEffect(ThirstEffects.UPSET_STOMACH);
        var poison = p.getEffect(MobEffects.POISON);
        h.assertTrue(upset != null && poison != null && HealthRegen.blocksFoodHeal(p)
                && upset.getDuration() == expected.upsetTicks() && upset.getAmplifier() == expected.amplifier()
                && poison.getDuration() == expected.poisonTicks() && poison.getAmplifier() == 0,
                "unexpected grade " + grade + " sickness " + upset + " / " + poison);
        h.assertTrue(ThirstManager.get(p).equals(new ThirstData(14, grade, 0.5F, true))
                && Hydration.read(p).orElse(-1) == 14, "unexpected hydration at grade " + grade);
    }

    private static void firstAid(GameTestHelper h, Player p, int grade, boolean treated) {
        var level = h.getLevel();
        p.getOffhandItem().use(level, p, OFF);
        var dressing = p.getInventory().getItem(12);
        p.getInventory().setItem(12, dressing.finishUsingItem(level, p));
        h.assertTrue(Wounds.remaining(p) == 0 && p.getHealth() == 12
                && p.getInventory().countItem(Afterfall.BANDAGE.get()) == 0
                && p.getInventory().countItem(Afterfall.SUPPRESSANT.get()) == 1
                && p.getInventory().countItem(Items.GLASS_BOTTLE) == 1, "incorrect treatment spend");
        checkIllness(h, p, grade);
        // Remove each illness independently as a control for what blocks natural healing.
        h.assertTrue(p.removeEffect(MobEffects.POISON) && HealthRegen.blocksFoodHeal(p)
                && p.removeEffect(ThirstEffects.UPSET_STOMACH) && !HealthRegen.blocksFoodHeal(p),
                "incorrect food healing gate");
        h.assertTrue(Infection.remaining(p) == (treated ? 3600 : 3599)
                && Infection.reserve(p) == (treated ? 1799 : 1800), "treatment stacked or infection changed");
    }
}
