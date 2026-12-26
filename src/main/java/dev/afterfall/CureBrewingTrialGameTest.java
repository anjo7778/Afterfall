package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.brewing.PotionBrewEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class CureBrewingTrialGameTest {
    private static final int BREWING_TICKS = 401;

    private CureBrewingTrialGameTest() {}

    /** Only registered while the test stand is manually ticking on the server thread. */
    public static final class TrialRestriction {
        private final ServerLevel level;
        private final Player patient;
        private final Holder<MobEffect> immunity;
        private int refusedBrews;
        private int refusedDrinks;

        TrialRestriction(ServerLevel level, Player patient, Holder<MobEffect> immunity) {
            this.level = level;
            this.patient = patient;
            this.immunity = immunity;
        }

        @SubscribeEvent
        public void beforeBrew(PotionBrewEvent.Pre event) {
            var catalyst = event.getItem(3);
            for (int slot = 0; slot < 3; slot++) {
                var bottle = event.getItem(slot);
                if (!bottle.isEmpty() && carriesCure(level.potionBrewing().mix(catalyst, bottle))) {
                    refusedBrews++;
                    event.setCanceled(true);
                    return;
                }
            }
        }

        @SubscribeEvent
        public void beforeDrink(LivingEntityUseItemEvent.Start event) {
            if (event.getEntity() == patient && carriesCure(event.getItem())) {
                refusedDrinks++;
                event.setCanceled(true);
            }
        }

        private boolean carriesCure(ItemStack stack) {
            var contents = stack.get(DataComponents.POTION_CONTENTS);
            if (contents == null) return false;
            for (var effect : contents.getAllEffects()) {
                if (effect.getEffect().equals(immunity)) return true;
            }
            return false;
        }
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void suppressEarlyBrewingAndDrinking(GameTestHelper helper) {
        var level = helper.getLevel();
        helper.assertTrue(level.getServer() instanceof GameTestServer, "disposable trial only");
        var immunity = BuiltInRegistries.MOB_EFFECT.getHolderOrThrow(ResourceKey.create(Registries.MOB_EFFECT,
                ResourceLocation.parse("contagion:immunity")));
        var stabilizer = BuiltInRegistries.ITEM.get(ResourceLocation.parse("contagion:gold_streaked_flesh"));
        helper.assertTrue(stabilizer != Items.AIR, "missing stabilizer");

        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var restriction = new TrialRestriction(level, player, immunity);
        var water = PotionContents.createItemStack(Items.POTION, Potions.WATER);
        var awkward = PotionContents.createItemStack(Items.POTION, Potions.AWKWARD);
        var catalyst = new ItemStack(stabilizer);
        var cure = level.potionBrewing().mix(catalyst, awkward.copy());
        var extension = new ItemStack(Items.REDSTONE);
        var extended = level.potionBrewing().mix(extension, cure.copy());
        helper.assertTrue(restriction.carriesCure(cure) && restriction.carriesCure(extended),
                "expected both cure recipes");

        var pos = helper.absolutePos(new BlockPos(0, 1, 0));
        level.setBlockAndUpdate(pos, Blocks.BREWING_STAND.defaultBlockState());
        try {
            var stand = (BrewingStandBlockEntity) level.getBlockEntity(pos);
            helper.assertTrue(stand != null, "missing brewing stand");
            stand.setItem(4, new ItemStack(Items.BLAZE_POWDER));
            NeoForge.EVENT_BUS.register(restriction);
            try {
                brew(level, stand, water, new ItemStack(Items.NETHER_WART));
                helper.assertTrue(ItemStack.matches(stand.getItem(0), awkward) && stand.getItem(3).isEmpty(),
                        "ordinary brewing was disrupted");

                brew(level, stand, awkward, catalyst);
                helper.assertTrue(ItemStack.matches(stand.getItem(0), awkward)
                        && ItemStack.matches(stand.getItem(3), catalyst), "lost a bottle or catalyst on locked brew");

                brew(level, stand, cure, extension);
                helper.assertTrue(ItemStack.matches(stand.getItem(0), cure)
                        && ItemStack.matches(stand.getItem(3), extension), "lost a bottle or redstone on locked extension");

                for (var dose : new ItemStack[]{cure, extended}) {
                    player.setItemInHand(InteractionHand.MAIN_HAND, dose.copy());
                    player.getMainHandItem().use(level, player, InteractionHand.MAIN_HAND);
                    helper.assertTrue(!player.isUsingItem()
                            && ItemStack.matches(player.getMainHandItem(), dose), "locked dose started or was consumed");
                }
                player.setItemInHand(InteractionHand.MAIN_HAND, water.copy());
                player.getMainHandItem().use(level, player, InteractionHand.MAIN_HAND);
                helper.assertTrue(player.isUsingItem(), "ordinary drinking was disrupted");
                player.stopUsingItem();
                helper.assertTrue(restriction.refusedBrews == 2 && restriction.refusedDrinks == 2,
                        "restrictions never ran on each recipe and dose");
            } finally {
                NeoForge.EVENT_BUS.unregister(restriction);
            }

            brew(level, stand, awkward, catalyst);
            helper.assertTrue(ItemStack.matches(stand.getItem(0), cure) && stand.getItem(3).isEmpty(),
                    "simulated unlock did not restore cure brewing");
            player.setItemInHand(InteractionHand.MAIN_HAND, cure.copy());
            player.getMainHandItem().use(level, player, InteractionHand.MAIN_HAND);
            helper.assertTrue(player.isUsingItem(), "simulated unlock did not restore drinking");
            player.stopUsingItem();
            LogUtils.getLogger().info("AF_CURE brewing_allowed=ordinary,unlocked refused_brews={} refused_drinks={}",
                    restriction.refusedBrews, restriction.refusedDrinks);
        } finally {
            level.removeBlock(pos, false);
        }
        helper.succeed();
    }

    private static void brew(ServerLevel level, BrewingStandBlockEntity stand, ItemStack bottle, ItemStack catalyst) {
        stand.setItem(0, bottle.copy());
        stand.setItem(3, catalyst.copy());
        for (int tick = 0; tick < BREWING_TICKS; tick++) {
            var pos = stand.getBlockPos();
            BrewingStandBlockEntity.serverTick(level, pos, level.getBlockState(pos), stand);
        }
    }
}
