package dev.afterfall;

import static dev.afterfall.LogisticsTrial.require;

import com.vicmatskiv.pointblank.item.GunItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class ConnectedClient {
    private static final int PASS = Integer.getInteger("afterfall.link", 0);
    private static int ticks;
    private static boolean verified;

    @SubscribeEvent
    public static void message(ClientChatReceivedEvent.System event) {
        if (event.getMessage().getString().equals("AF5 verified " + PASS)) verified = true;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (PASS == 0 || player == null || mc.level == null || mc.screen != null) return;
        require(!mc.hasSingleplayerServer(), "remote client required");
        var stack = player.getInventory().getItem(Armory.EQUIPMENT);
        if (!(stack.getItem() instanceof GunItem gun)) return;
        int rounds = GunItem.getAmmo(stack, GunItem.getFireModeInstance(stack));
        if (++ticks % 40 == 0) System.out.println("AF5 client tick=" + ticks + " ammo=" + rounds);
        if (PASS == 1 && ticks == 20) player.getInventory().selected = Armory.MAGAZINE;
        if (PASS == 1 && ticks == 30) {
            require(player.getMainHandItem().is(TrialMagazine.item), "select magazine");
            mc.gameMode.useItem(player, InteractionHand.MAIN_HAND);
        }
        if (PASS == 1 && ticks == 50) {
            require(player.getInventory().countItem(BuiltInRegistries.ITEM.get(ProviderTrial.AMMO)) == 8, "unpack");
            player.getInventory().selected = Armory.EQUIPMENT;
        }
        if (PASS == 1 && ticks == 120) {
            require(rounds == 0, "empty gun");
            System.out.println("AF5 reload requested=" + gun.tryReload(player, stack));
        }
        if (PASS == 1 && ticks == 240) {
            require(rounds == 8, "client reload");
            System.out.println("AF5 fire requested=" + gun.tryFire(player, stack, null));
        }
        require(ticks < 1200, "verification timeout");
        if (!verified || ticks < 60) return;
        require(rounds == 7 && player.getInventory().countItem(BuiltInRegistries.ITEM.get(ProviderTrial.AMMO)) == 0,
                "client inventory");
        var shell = player.getInventory().getItem(Armory.MAGAZINE);
        require(shell.is(TrialMagazine.item) && shell.getCount() == 1, "client magazine");
        var contents = shell.get(DataComponents.CONTAINER).stream().toList();
        require(contents.size() == 1 && contents.getFirst().is(BuiltInRegistries.ITEM.get(ProviderTrial.AMMO))
                && contents.getFirst().getCount() == 3, "client magazine contents");
        System.out.println("AF5 client PASS " + PASS + " rounds=7 magazine=3");
        mc.level.disconnect();
        mc.disconnect(new TitleScreen());
        mc.stop();
    }
}
