package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.GameType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.MobEffectEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class CureAccessTrialGameTest {
    private CureAccessTrialGameTest() {}

    // Simulates a locked research state on a single mock player, never a world rule.
    public static final class TrialLock {
        private final Player subject;
        private final Holder<MobEffect> immunity;
        private int blocked;

        TrialLock(Player subject, Holder<MobEffect> immunity) {
            this.subject = subject;
            this.immunity = immunity;
        }

        @SubscribeEvent
        public void onEffect(MobEffectEvent.Applicable event) {
            if (event.getEntity() == subject && event.getEffectInstance().getEffect().equals(immunity)) {
                blocked++;
                event.setResult(MobEffectEvent.Applicable.Result.DO_NOT_APPLY);
            }
        }
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void stabilizationAndCureAccess(GameTestHelper helper) {
        var level = helper.getLevel();
        helper.assertTrue(level.getServer() instanceof GameTestServer, "disposable trial only");
        var log = LogUtils.getLogger();
        var infection = BuiltInRegistries.MOB_EFFECT.getHolderOrThrow(ResourceKey.create(Registries.MOB_EFFECT,
                ResourceLocation.parse("contagion:infection")));
        var immunity = BuiltInRegistries.MOB_EFFECT.getHolderOrThrow(ResourceKey.create(Registries.MOB_EFFECT,
                ResourceLocation.parse("contagion:immunity")));
        var ingredient = BuiltInRegistries.ITEM.get(ResourceLocation.parse("contagion:gold_streaked_flesh"));
        helper.assertTrue(ingredient != Items.AIR, "missing stabilizer");
        var patient = helper.makeMockPlayer(GameType.SURVIVAL);
        patient.setNoGravity(true);
        patient.addEffect(new MobEffectInstance(infection, 60));
        for (int i = 0; i < 20; i++) patient.tick();
        new ItemStack(Items.MILK_BUCKET).finishUsingItem(level, patient);
        helper.assertTrue(patient.hasEffect(infection), "milk cured infection");
        int before = patient.getEffect(infection).getDuration();
        new ItemStack(ingredient).finishUsingItem(level, patient);
        patient.tick();
        patient.tick();
        helper.assertTrue(patient.hasEffect(infection) && !patient.hasEffect(immunity),
                "stabilizer removed infection or gave immunity");
        int after = patient.getEffect(infection).getDuration();
        log.info("AF_CURE milk=still_infected stabilizer={} -> {} immunity=false", before, after);
        helper.assertTrue(after > before, "no extension");

        // Cross the original deadline after a save. An extended icon alone would
        // not prove that the provider's own fatal countdown moved with it.
        var saved = patient.saveWithoutId(new CompoundTag());
        var restored = helper.makeMockPlayer(GameType.SURVIVAL);
        restored.load(saved.copy());
        for (int i = 0; i < 42 && restored.isAlive(); i++) restored.tick();
        helper.assertTrue(restored.isAlive() && restored.hasEffect(infection) && !restored.hasEffect(immunity),
                "stabilization did not survive reload and the initial deadline");
        log.info("AF_CURE restored_past_deadline alive=true infected=true remaining={}",
                restored.getEffect(infection).getDuration());

        var awkward = PotionContents.createItemStack(Items.POTION, Potions.AWKWARD);
        var potion = level.potionBrewing().mix(new ItemStack(ingredient), awkward);
        var extended = level.potionBrewing().mix(new ItemStack(Items.REDSTONE), potion.copy());
        helper.assertTrue(!ItemStack.isSameItemSameComponents(awkward, potion)
                && !ItemStack.isSameItemSameComponents(potion, extended), "expected both brewing paths");
        var lock = new TrialLock(restored, immunity);
        NeoForge.EVENT_BUS.register(lock);
        try {
            potion.copy().finishUsingItem(level, patient);
            patient.tick();
            helper.assertTrue(patient.hasEffect(immunity) && !patient.hasEffect(infection),
                    "research lock leaked to a different player");
            potion.copy().finishUsingItem(level, restored);
            extended.copy().finishUsingItem(level, restored);
            restored.tick();
            log.info("AF_CURE before_unlock blocked={} infected={} immune={}", lock.blocked,
                    restored.hasEffect(infection), restored.hasEffect(immunity));
            helper.assertTrue(lock.blocked == 2 && restored.hasEffect(infection) && !restored.hasEffect(immunity),
                    "early cure bypassed the trial lock");
        } finally {
            NeoForge.EVENT_BUS.unregister(lock);
        }
        potion.finishUsingItem(level, restored);
        restored.tick();
        log.info("AF_CURE after_unlock infected={} immune={}", restored.hasEffect(infection), restored.hasEffect(immunity));
        helper.assertTrue(!restored.hasEffect(infection) && restored.hasEffect(immunity), "unlock did not restore cure");
        helper.succeed();
    }
}
