package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Guided integrated Survival check. Supply position and emeralds, never write the villager or settlement. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class RecruitmentClientCheck {
    private static final BlockPos BELL = new BlockPos(-935, 64, -459);
    private static boolean started;
    private static volatile UUID target;
    private static volatile int replies;
    private static volatile boolean verified;
    private static int clicks;
    private static int aimTicks;
    private static int ticks;

    private RecruitmentClientCheck() {}

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        if (!started || event.getServer().getPlayerList().getPlayers().isEmpty() || verified) return;
        var level = event.getServer().overworld();
        var player = event.getServer().getPlayerList().getPlayers().getFirst();
        if (++ticks > 1200) throw new IllegalStateException("AF4 client timeout target=" + target + " replies=" + replies);
        if (ticks == 1) {
            player.teleportTo(BELL.getX() + 0.5, BELL.getY() + 2, BELL.getZ() + 0.5);
            player.getInventory().setItem(0, new ItemStack(Items.EMERALD, 3));
        }
        if (ticks < 80) return;
        if (target == null) {
            for (var v : level.getEntitiesOfClass(Villager.class, new AABB(BELL).inflate(72))) {
                if (v.getVillagerData().getProfession() != VillagerProfession.NONE || !LocalResponders.safe(level, v)) continue;
                for (var dir : Direction.Plane.HORIZONTAL) {
                    var pos = v.blockPosition().relative(dir);
                    if (!level.isEmptyBlock(pos) || !level.isEmptyBlock(pos.above())
                            || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) continue;
                    player.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
                    target = v.getUUID();
                    LogUtils.getLogger().info("AF4 generated adult {} at {}", target, v.blockPosition());
                    return;
                }
            }
        } else if (replies == 2) {
            var data = SettlementData.get(event.getServer()).orElseThrow();
            if (data.survivors().size() != 1 || data.settlements().size() != 1
                    || !data.settlements().getFirst().owner().equals(player.getUUID())
                    || !data.survivors().getFirst().id().equals(target)
                    || !data.survivors().getFirst().settlement().orElseThrow().equals(data.settlements().getFirst().id())
                    || player.getMainHandItem().getCount() != 2) throw new IllegalStateException("AF4 invalid result");
            verified = true;
        }
    }

    @SubscribeEvent
    public static void message(ClientChatReceivedEvent.System event) {
        if (event.getMessage().getContents() instanceof TranslatableContents text
                && text.getKey().startsWith("message.afterfall.recruit.")) {
            LogUtils.getLogger().info("AF4 reply {}", event.getMessage().getString());
            String expected = replies == 0 ? "founded" : "member";
            if (!text.getKey().equals("message.afterfall.recruit." + expected)) {
                throw new IllegalStateException("Unexpected recruitment reply " + text.getKey());
            }
            replies++;
        }
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.getOverlay() != null) return;
        if (!started && mc.screen instanceof TitleScreen title) {
            started = true;
            var settings = new LevelSettings("Recruitment", GameType.SURVIVAL, false, Difficulty.NORMAL,
                    false, new GameRules(), WorldDataConfiguration.DEFAULT);
            mc.createWorldOpenFlows().createFreshLevel("Recruitment", settings, new WorldOptions(7211L, true, false),
                    registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.NORMAL).createWorldDimensions(), title);
            return;
        }
        var player = mc.player;
        if (target == null || mc.level == null || player == null || mc.screen != null) return;
        if (verified && player.getMainHandItem().getCount() == 2) {
            mc.options.keyShift.setDown(false);
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            LogUtils.getLogger().info("AF4 CLIENT PASS two uses, one civilian, one settlement, 2/3 emeralds left");
            mc.stop();
            return;
        }
        if (!player.getMainHandItem().is(Items.EMERALD) || clicks != replies || clicks >= 2) return;
        mc.options.keyShift.setDown(true);
        for (var v : mc.level.getEntitiesOfClass(Villager.class, player.getBoundingBox().inflate(4))) {
            if (!v.getUUID().equals(target)) continue;
            player.lookAt(EntityAnchorArgument.Anchor.EYES, v.getEyePosition());
            if (player.isShiftKeyDown() && mc.hitResult instanceof EntityHitResult hit && hit.getEntity() == v
                    && ++aimTicks >= 4) {
                KeyMapping.click(mc.options.keyUse.getKey());
                clicks++;
                aimTicks = 0;
            }
        }
    }
}
