package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.function.Consumer;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Use lethal damage and the registered death hook. Only the fixture player's exposure roll is fixed. */
@GameTestHolder(Afterfall.MOD_ID)
public final class BloodContactGameTest {
    private enum Contact { OPEN, HELMET, TREATED, TOO_FAR, REFLECTED, ARROW, VETO, DISABLED }

    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void bloodRequiresAnOpenWoundAndCloseMeleeKill(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer, "disposable test server required");
        var outbreak = AfterfallConfig.ALPHA1_OUTBREAK;
        var infection = AfterfallConfig.INFECTION;
        boolean wasOutbreak = outbreak.get();
        boolean wasInfection = infection.get();
        try {
            outbreak.set(true);
            infection.set(true);
            h.assertTrue(Infection.enabled(), "local exposure must own this test");
            check(h, Contact.OPEN, 9, true);
            check(h, Contact.OPEN, 10, false);
            check(h, Contact.HELMET, 2, true);
            check(h, Contact.HELMET, 3, false);
            for (var control : Contact.values()) {
                if (control == Contact.OPEN || control == Contact.HELMET) continue;
                infection.set(control != Contact.DISABLED);
                check(h, control, 0, false);
            }
        } finally {
            infection.set(wasInfection);
            outbreak.set(wasOutbreak);
        }
        LogUtils.getLogger().info("AF_BLOOD PASS open=9/10 helmet=2/3 treated=0 far=0 reflected=0 arrow=0 veto=0 disabled=0");
        h.succeed();
    }

    private static long seedFor(int roll) {
        for (long seed = 0; seed < 10000; seed++) {
            if (RandomSource.create(seed).nextInt(100) == roll) return seed;
        }
        throw new IllegalStateException("no exposure sample");
    }

    private static void check(GameTestHelper h, Contact mode, int roll, boolean infected) {
        var level = h.getLevel();
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        var husk = h.spawnWithNoFreeWill(EntityType.HUSK, 3, 1, 4);
        var sources = level.damageSources();
        player.moveTo(husk.getX() + (mode == Contact.TOO_FAR ? 2.25 : 2), husk.getY(), husk.getZ());
        Wounds.injure(player, sources.mobAttack(husk), 4);
        h.assertTrue(Wounds.remaining(player) == 60 && Infection.remaining(player) == 0, "missing open wound");
        if (mode == Contact.TREATED) h.assertTrue(Wounds.treat(player, 2), "failed to stop bleeding");
        if (mode == Contact.HELMET) player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        var source = switch (mode) {
            case REFLECTED -> sources.thorns(player);
            case ARROW -> sources.arrow(EntityType.ARROW.create(level), player);
            default -> sources.playerAttack(player);
        };
        long seed = seedFor(roll);
        int[] deaths = {0};
        // Normal priority precedes Infection.onKill at LOWEST. No call to the exposure helper.
        Consumer<LivingDeathEvent> prepare = event -> {
            if (event.getEntity() != husk) return;
            deaths[0]++;
            h.assertTrue(event.getSource() == source && source.getEntity() == player, "damage attribution changed");
            if (mode == Contact.VETO) {
                event.setCanceled(true);
                husk.setHealth(1);
            }
            player.getRandom().setSeed(seed);
            h.assertTrue(player.getRandom().nextInt(100) == roll, "unexpected random source");
            player.getRandom().setSeed(seed);
        };
        NeoForge.EVENT_BUS.addListener(LivingDeathEvent.class, prepare);
        try {
            h.assertTrue(husk.hurt(source, 100) && deaths[0] == 1 && husk.isAlive() == (mode == Contact.VETO),
                    "wrong kill outcome " + mode);
            h.assertTrue(Wounds.remaining(player) == (mode == Contact.TREATED ? 0 : 60)
                    && Infection.remaining(player) == (infected ? Infection.ONSET : 0)
                    && Infection.reserve(player) == 0, "unexpected exposure " + mode + " roll " + roll);
        } finally {
            NeoForge.EVENT_BUS.unregister(prepare);
            husk.discard();
            player.discard();
        }
    }
}
