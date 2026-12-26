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
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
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
    private static final boolean STAFF = Boolean.getBoolean("afterfall.alpha4StaffCheck");
    // The construction scenario proceeds on the first hire. Repeat offers belong to the recruitment scenarios.
    private static final int USES_PER_HIRE = ConstructionClientCheck.ENABLED ? 1 : 2;
    private static final int HIRES = STAFF ? 2 : 1;
    private static volatile boolean started;
    private static volatile int hires;
    private static volatile UUID target;
    private static volatile int replies;
    private static volatile boolean verified;
    private static volatile boolean retry;
    private static final String[] ORDERS = {"follow", "hold", "defend"};
    private static volatile boolean recruited;
    private static int sent;
    private static volatile int confirmed;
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
            if (CampClientCheck.ENABLED) CampClientCheck.equip(player);
            else player.getInventory().setItem(0, new ItemStack(Items.EMERALD, 3));
        }
        if (ticks < (ConstructionClientCheck.ENABLED || CampClientCheck.ENABLED ? 180 : 80)) return;
        if (retry) {
            if (player.getInventory().getItem(0).getCount() != 3
                    || !SettlementData.get(event.getServer()).orElseThrow().survivors().isEmpty()) {
                throw new IllegalStateException("AF4 rejected offer changed state");
            }
            target = null;
            retry = false;
            return;
        }
        if (target == null) {
            for (var v : level.getEntitiesOfClass(AbstractVillager.class, new AABB(BELL).inflate(72))) {
                if (STAFF) {
                    var expected = hires == 0 ? Responder.Role.POLICE : Responder.Role.SOLDIER;
                    if (!(v instanceof Responder staff) || staff.role != expected || !staff.canTransfer()) continue;
                } else if (!(v instanceof Villager civilian)
                        || civilian.getVillagerData().getProfession() != VillagerProfession.NONE
                        || !LocalResponders.safe(level, v)
                        || (CampClientCheck.ENABLED && !CampClientCheck.suitable(player, civilian))) continue;
                for (var dir : Direction.Plane.HORIZONTAL) {
                    for (int dy : new int[]{0, 1, -1}) {
                        var pos = v.blockPosition().relative(dir).above(dy);
                        var ground = level.getBlockState(pos.below());
                        if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()
                                || !level.isEmptyBlock(pos.above())
                                || (!ground.is(Blocks.DIRT_PATH) && !ground.isFaceSturdy(level, pos.below(), Direction.UP))) {
                            continue;
                        }
                        player.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
                        target = v.getUUID();
                        LogUtils.getLogger().info("AF4 generated {} {} at {}", v.getType(), target, v.blockPosition());
                        return;
                    }
                }
            }
        } else if (CampClientCheck.ENABLED) {
            CampClientCheck.server(player, target);
        } else if (replies == (hires + 1) * USES_PER_HIRE) {
            var data = SettlementData.get(event.getServer()).orElseThrow();
            var saved = data.survivors().getLast();
            var expected = !STAFF ? SettlementRoster.Role.CIVILIAN
                    : hires == 0 ? SettlementRoster.Role.POLICE : SettlementRoster.Role.MILITARY;
            if (data.survivors().size() != hires + 1 || data.settlements().size() != 1
                    || !data.settlements().getFirst().owner().equals(player.getUUID())
                    || !saved.id().equals(target) || saved.role() != expected || !saved.skills().equals(expected.initial)
                    || !saved.settlement().orElseThrow().equals(data.settlements().getFirst().id())
                    || player.getInventory().getItem(0).getCount() != 2 - hires) throw new IllegalStateException("AF4 invalid result");
            if (STAFF && (!(level.getEntity(target) instanceof Responder staff) || staff.onDuty()
                    || staff.hasRestriction())) throw new IllegalStateException("AF4 responder remained on duty");
            if (hires + 1 == HIRES) {
                if (!STAFF) verified = !ConstructionClientCheck.ENABLED || ConstructionClientCheck.server(
                        player, data.settlements().getFirst(), level.getEntity(target).blockPosition());
                else if (confirmed == ORDERS.length) {
                    for (var member : data.survivors()) {
                        if (!(level.getEntity(member.id()) instanceof Responder guard) || guard.order() == null
                                || guard.order().mode() != SquadOrder.Mode.DEFEND
                                || !guard.order().issuer().equals(player.getUUID())) {
                            throw new IllegalStateException("AF4 command not applied to guard");
                        }
                    }
                    verified = true;
                } else recruited = true;
            } else {
                target = null;
                hires++;
            }
        }
    }

    @SubscribeEvent
    public static void message(ClientChatReceivedEvent.System event) {
        if (CampClientCheck.ENABLED && event.getMessage().getContents() instanceof TranslatableContents camp) {
            CampClientCheck.reply(camp.getKey());
            return;
        }
        if (event.getMessage().getContents() instanceof TranslatableContents build) ConstructionClientCheck.reply(build.getKey());
        if (event.getMessage().getContents() instanceof TranslatableContents text
                && text.getKey().startsWith("message.afterfall.recruit.")) {
            LogUtils.getLogger().info("AF4 reply {}", event.getMessage().getString());
            if (ConstructionClientCheck.ENABLED && replies == 0 && text.getKey().endsWith(".ineligible")) {
                clicks = 0;
                retry = true;
                return;
            }
            if (replies >= clicks) throw new IllegalStateException("AF4 extra reply for " + clicks + " inputs");
            String expected = replies == 0 ? "founded" : replies == 2 ? "joined" : "member";
            if (!text.getKey().equals("message.afterfall.recruit." + expected)) {
                throw new IllegalStateException("Unexpected recruitment reply " + text.getKey());
            }
            replies++;
        } else if (event.getMessage().getContents() instanceof TranslatableContents text
                && text.getKey().startsWith("message.afterfall.squad.")) {
            if (confirmed >= sent || !text.getKey().equals("message.afterfall.squad." + ORDERS[confirmed])
                    || !text.getArgs()[0].toString().equals("2")) {
                throw new IllegalStateException("AF4 unexpected order response " + event.getMessage().getString());
            }
            LogUtils.getLogger().info("AF4 order reply {}", event.getMessage().getString());
            confirmed++;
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
        if (retry || target == null || mc.level == null || player == null || mc.screen != null) return;
        if (CampClientCheck.ENABLED) {
            CampClientCheck.client(mc, target);
            return;
        }
        if (ConstructionClientCheck.ENABLED && ConstructionClientCheck.client(mc)) return;
        if (verified && player.getMainHandItem().getCount() == 3 - HIRES) {
            mc.options.keyShift.setDown(false);
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            LogUtils.getLogger().info("AF4 CLIENT PASS uses={} hires={} settlements=1 emeralds={}", clicks, HIRES, 3 - HIRES);
            mc.stop();
            return;
        }
        if (recruited && sent == confirmed && sent < ORDERS.length) {
            player.connection.sendCommand("afterfall squad " + ORDERS[sent++]);
            return;
        }
        if (!player.getMainHandItem().is(Items.EMERALD) || clicks != replies || clicks >= (hires + 1) * USES_PER_HIRE) return;
        mc.options.keyShift.setDown(true);
        for (var v : mc.level.getEntitiesOfClass(AbstractVillager.class, player.getBoundingBox().inflate(4))) {
            if (!v.getUUID().equals(target)) continue;
            player.lookAt(EntityAnchorArgument.Anchor.EYES, v.getEyePosition());
            if (player.isShiftKeyDown() && mc.hitResult instanceof EntityHitResult hit && hit.getEntity() == v
                    && ++aimTicks >= 4) {
                KeyMapping.click(mc.options.keyUse.getKey());
                clicks++;
                LogUtils.getLogger().info("AF4 Use {} on {}", clicks, target);
                aimTicks = 0;
            }
        }
    }
}
