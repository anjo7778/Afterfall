package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.HexFormat;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.level.GameType;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class InfectionTrialGameTest {
    private InfectionTrialGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void infectionAndBleedingStaySeparate(GameTestHelper helper) throws Exception {
        var level = helper.getLevel();
        helper.assertTrue(level.getServer() instanceof GameTestServer, "isolated server required");
        var mod = ModList.get().getModContainerById("contagion").orElseThrow().getModInfo();
        var path = mod.getOwningFile().getFile().getFilePath();
        var hash = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path));
        var log = LogUtils.getLogger();
        log.info("AF_INFECTION {} {} SHA-256 {}", mod.getVersion(), path.getFileName(), HexFormat.of().formatHex(hash));
        var infection = BuiltInRegistries.MOB_EFFECT.getHolderOrThrow(ResourceKey.create(Registries.MOB_EFFECT,
                ResourceLocation.parse("contagion:infection")));
        var immunity = BuiltInRegistries.MOB_EFFECT.getHolderOrThrow(ResourceKey.create(Registries.MOB_EFFECT,
                ResourceLocation.parse("contagion:immunity")));
        var cure = BuiltInRegistries.POTION.getHolderOrThrow(ResourceKey.create(Registries.POTION,
                ResourceLocation.parse("contagion:cure_potion")));
        var zombie = helper.spawnWithNoFreeWill(EntityType.ZOMBIE, 0, 1, 0);
        var flag = AfterfallConfig.ALPHA1_OUTBREAK;
        boolean previous = flag.get();
        try {
            flag.set(true);
            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            player.setPos(zombie.position());
            player.setNoGravity(true);
            helper.assertTrue(zombie.doHurtTarget(player), "zombie attack failed");
            helper.assertTrue(player.hasEffect(infection), "attack did not infect at 100 percent");
            int start = player.getEffect(infection).getDuration();
            log.info("AF_INFECTION hit duration={} bleeding={}", start, Wounds.remaining(player));
            helper.assertTrue(start == 60 && Wounds.remaining(player) == 60, "short trial settings or wound missing");
            for (int i = 0; i < 5; i++) player.tick();
            var save = player.saveWithoutId(new CompoundTag());
            var treated = helper.makeMockPlayer(GameType.SURVIVAL);
            treated.load(save.copy());
            helper.assertTrue(treated.hasEffect(infection) && treated.getEffect(infection).getDuration() == 55,
                    "infection duration lost on load");
            helper.assertTrue(Wounds.remaining(treated) > 0, "wound lost on load");
            var bandage = Afterfall.BANDAGE.get();
            bandage.finishUsingItem(new ItemStack(bandage), level, treated);
            helper.assertTrue(Wounds.remaining(treated) == 0 && treated.hasEffect(infection),
                    "bandage must only stop bleeding");
            var potion = PotionContents.createItemStack(Items.POTION, cure);
            var remainder = potion.finishUsingItem(level, treated);
            treated.tick();
            helper.assertTrue(remainder.is(Items.GLASS_BOTTLE) && treated.hasEffect(immunity)
                    && !treated.hasEffect(infection), "cure failed");
            log.info("AF_INFECTION restored=55 bandage=bleeding_only potion=immune");
            var untreated = helper.makeMockPlayer(GameType.SURVIVAL);
            untreated.load(save.copy());
            int elapsed = 0;
            while (elapsed < 65 && untreated.isAlive()) {
                untreated.tick();
                treated.tick();
                elapsed++;
            }
            log.info("AF_INFECTION untreatedAlive={} treatedAlive={} ticks={}",
                    untreated.isAlive(), treated.isAlive(), elapsed);
            helper.assertTrue(elapsed >= 50 && elapsed <= 55 && !untreated.isAlive() && treated.isAlive(),
                    "unexpected outcome after loading treated and untreated players");
        } finally {
            zombie.discard();
            flag.set(previous);
        }
        helper.succeed();
    }
}
