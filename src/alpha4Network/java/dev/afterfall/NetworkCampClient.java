package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Two non-operator clients. Both submit each action and wait for inventory synchronization. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class NetworkCampClient {
    private static final String[] ACTIONS = {"sponsor", "barricade", "reclaim", "reclaim", "barricade", "reclaim"};
    private static int stage = -1;
    private static int steady;
    private static boolean second;
    private static boolean sent;
    private static boolean donor;
    private static boolean won;
    private static String reply;
    private static String recovery;
    private static BlockPos wall;

    private NetworkCampClient() {}

    @SubscribeEvent
    public static void message(ClientChatReceivedEvent.System event) {
        if (!Boolean.getBoolean("afterfall.alpha4Network")) return;
        var message = event.getMessage();
        if (message.getString().startsWith("AF4_RECOVERY_")) {
            recovery = message.getString().substring("AF4_RECOVERY_".length());
            steady = 0;
            sent = false;
            reply = null;
        } else if (message.getString().equals("AF4_STAGE_" + (stage + 1))) {
            stage++;
            steady = 0;
            reply = null;
            sent = false;
            second = false;
        } else if (message.getString().equals("AF4_SECOND")) {
            second = true;
        } else if (sent && message.getContents() instanceof TranslatableContents text
                && text.getKey().startsWith("message.afterfall.")) {
            reply = text.getKey().substring("message.afterfall.".length());
            LogUtils.getLogger().info("AF4 network stage {} reply {}", stage, reply);
        }
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (recovery != null) {
            recoveryTick(Minecraft.getInstance());
            return;
        }
        if (stage < 0) return;
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.level == null || mc.screen != null) return;
        var inv = player.getInventory();
        if (stage == 6) {
            LogUtils.getLogger().info("AF4 network PASS donor={} won={} stone=3", donor, won);
            mc.stop();
            return;
        }
        if (sent) {
            if (reply == null) return;
            if (stage == 0) donor = reply.equals("camp.independent");
            if (stage == 4) won = reply.equals("build.stock");
            String expected = switch (stage) {
                case 0 -> donor ? "camp.independent" : "camp.found";
                case 1 -> donor ? "build.camp" : "build.stock";
                case 2 -> donor ? "build.return" : "build.returned";
                case 4 -> won ? "build.stock" : "build.camp";
                case 5 -> won ? "build.returned" : "build.return";
                default -> "build.return";
            };
            if (!reply.equals(expected)) throw new IllegalStateException("Expected " + expected + ", got " + reply);
            if (inv.countItem(Items.BREAD) == (donor ? 1 : 2)
                    && inv.countItem(Items.COBBLESTONE) == ((stage == 1 && !donor) || (stage == 4 && won) ? 0 : 3)) {
                inv.selected = stage + 1;
            }
            return;
        }
        // Both clients try to fund the next order from their own remaining or returned stack.
        if (stage == 4) inv.selected = donor ? 1 : 2;
        var nearby = mc.level.getEntitiesOfClass(Villager.class, player.getBoundingBox().inflate(4));
        if (nearby.size() != 1 || (stage != 4 && inv.selected != stage) || (stage == 0 && inv.countItem(Items.BREAD) != 2)) return;
        var founder = nearby.getFirst();
        if (stage == 1) wall = founder.blockPosition().north();
        player.lookAt(EntityAnchorArgument.Anchor.EYES, stage == 0 ? founder.getEyePosition()
                : Vec3.atBottomCenterOf(founder.blockPosition().north()));
        // Only the first round controls the order of funding and reclaim requests.
        if (++steady < 10 || (!second && (stage == 1 && donor || stage == 2 && !donor))) return;
        sent = true;
        LogUtils.getLogger().info("AF4 network request {}", ACTIONS[stage]);
        player.connection.sendCommand("afterfall camp " + ACTIONS[stage]);
    }

    private static void recoveryTick(Minecraft mc) {
        var player = mc.player;
        if (player == null || mc.level == null || mc.screen != null) return;
        var inv = player.getInventory();
        if (recovery.equals("EXIT")) {
            if (wall != null && (!mc.level.getBlockState(wall.west()).is(Blocks.COBBLESTONE)
                    || !mc.level.getBlockState(wall).is(Blocks.GLASS) || !mc.level.isEmptyBlock(wall.east()))) return;
            LogUtils.getLogger().info("AF4 network PASS disconnect bread={} stone={}",
                    inv.countItem(Items.BREAD), inv.countItem(Items.COBBLESTONE));
            mc.stop();
            return;
        }
        boolean denied = recovery.equals("DENY");
        boolean refund = recovery.equals("REFUND");
        if (!denied && !refund && !recovery.equals("REPEAT")) throw new IllegalStateException(recovery);
        int slot = denied ? 6 : refund ? 2 : 4;
        if (!sent) {
            inv.selected = slot;
            if (!inv.getItem(slot).isEmpty() || inv.countItem(Items.BREAD) != (denied ? 1 : 2)
                    || inv.countItem(Items.COBBLESTONE) != (denied ? 3 : refund ? 0 : 2) || ++steady < 10) return;
            sent = true;
            LogUtils.getLogger().info("AF4 network recovery request {}", recovery);
            player.connection.sendCommand("afterfall camp reclaim");
            return;
        }
        if (reply == null) return;
        if (!reply.equals(refund ? "build.returned" : "build.return")) throw new IllegalStateException(reply);
        if (inv.countItem(Items.COBBLESTONE) != (denied ? 3 : 2)) return;
        // The rival saved slot 7 on disconnect. Use a distinct acknowledgement after login.
        inv.selected = denied && Integer.getInteger("afterfall.recoveryPass", 0) == 2 ? 8 : slot + 1;
    }
}
