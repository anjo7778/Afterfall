package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.api.ThirstApi;
import com.thirstwastaken2.data.ThirstData;
import com.thirstwastaken2.data.ThirstManager;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class DedicatedWaterCheck {
    private static final int PASS = Integer.getInteger("afterfall.restartPass", 0);

    private static boolean checked;

    private DedicatedWaterCheck() {}

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var players = event.getServer().getPlayerList().getPlayers();
        if ((PASS != 1 && PASS != 2) || players.isEmpty()) return;
        var player = players.getFirst();
        if (PASS == 1 && player.tickCount == 20) {
            // Keep random sickness from one sample out of the next grade and the medical check.
            for (int grade = 0; grade <= 3; grade++) {
                ThirstManager.set(player, new ThirstData(8, 0, 0.0F, true));
                var bottle = ThirstApi.waterBottle(grade);
                player.setItemInHand(InteractionHand.MAIN_HAND, bottle);
                if (grade == 3) break; // Leave the pure bottle for the remote client's Use key.
                var glass = bottle.finishUsingItem(player.level(), player);
                if (!glass.is(Items.GLASS_BOTTLE) || glass.getCount() != 1
                        || ThirstApi.thirst(player) != 14 || ThirstApi.quenched(player) != grade) {
                    throw new IllegalStateException("AF_DEDICATED wrong grade " + grade);
                }
                LogUtils.getLogger().info("AF_DEDICATED server grade={} water=14 reserve={}", grade, grade);
                player.removeAllEffects();
            }
        }
        // Recheck after the medical item has been added and again after the restart and alarm.
        if (DedicatedSurvivalCheck.elapsed() == 185) {
            var bag = player.getInventory();
            if (bag.countItem(Items.GLASS_BOTTLE) != 1 || !bag.getItem(9).is(Items.GLASS_BOTTLE)
                    || bag.countItem(Afterfall.BANDAGE.get()) != 1 || !player.getMainHandItem().is(Afterfall.BANDAGE.get())
                    || ThirstApi.thirst(player) != 14 || ThirstApi.quenched(player) != 4) {
                throw new IllegalStateException("AF_DEDICATED wrong supplies after treatment on pass " + PASS);
            }
            LogUtils.getLogger().info("AF_DEDICATED inventory PASS {} water=14 reserve=4 glass=1 bandage=1", PASS);
        }
        if (checked || player.tickCount < 20) return;
        // Wait for the actual remote input and completion, without synthesizing the grade 3 drink.
        if (PASS == 1 && player.getMainHandItem().is(Items.POTION)) {
            if (player.tickCount >= 500) {
                throw new IllegalStateException("AF_DEDICATED timed out drinking, active=" + player.isUsingItem());
            }
            return;
        }
        if (PASS == 1) {
            var glass = player.getMainHandItem();
            if (!glass.is(Items.GLASS_BOTTLE) || glass.getCount() != 1 || !player.getInventory().getItem(9).isEmpty()) {
                throw new IllegalStateException("AF_DEDICATED missing glass after remote use, hand=" + glass);
            }
            player.getInventory().setItem(9, glass);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        var stowed = player.getInventory().getItem(9);
        if (!stowed.is(Items.GLASS_BOTTLE) || stowed.getCount() != 1
                || Hydration.read(player).orElse(-1) != 14 || ThirstApi.quenched(player) != 4) {
            throw new IllegalStateException("AF_DEDICATED water state on pass " + PASS + " " + ThirstManager.get(player));
        }
        checked = true;
        LogUtils.getLogger().info("AF_DEDICATED server water PASS {} grade=3 water=14 reserve=4 glass=1 playerTick={}",
                PASS, player.tickCount);
    }
}
