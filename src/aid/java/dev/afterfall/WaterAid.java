package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;

/** Optional PR #6 field opening before the river route. Reuse its actual lookout and injury check. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class WaterAid {
    private static final BlockPos BELL = new BlockPos(52, 75, 34);
    private static final FieldLookout lookout = new FieldLookout();
    private enum Step { CLIMB, ROAD, BELL, ORDER, RIDGE, LOOKOUT, WEST, RETURN, DOWN, TURN, SPAWN }
    private static Step step = Step.CLIMB;
    private static volatile boolean treated;

    private WaterAid() {}

    @SubscribeEvent
    public static void bandage(LivingEntityUseItemEvent.Finish event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !event.getItem().is(Afterfall.BANDAGE.get())) return;
        var world = player.serverLevel();
        var data = RegionalOutbreak.get(world);
        var district = District.at(BELL.getX(), BELL.getZ());
        CleanJourney.require(!treated && CleanJourney.onAidTrip() && event.getResultStack().isEmpty()
                && data.posted(district) && data.remaining(world.getSeed(), district, DistrictService.HOSPITAL) == 1
                && player.getCooldowns().isOnCooldown(Afterfall.BANDAGE.get()) && Wounds.remaining(player) == 0
                && Infection.enabled(), "missing care or dispatch history");
        treated = true;
        LogUtils.getLogger().info("AF_CLEAN hospital=1 bandage=spent hp={} bleeding=0", player.getHealth());
    }

    @SubscribeEvent
    public static void walk(ClientTickEvent.Post event) {
        if (!CleanJourney.onAidTrip()) return;
        var mc = Minecraft.getInstance();
        if (mc.getOverlay() != null || mc.player == null || mc.level == null || mc.gameMode == null) return;
        var a = new WaterActions(mc);
        var p = a.player;
        if (p.tickCount % 100 == 0) LogUtils.getLogger().info("AF_CLEAN aid={} pos={}", step, p.position());
        switch (step) {
            case CLIMB -> { if (a.walk(48.5, 19.5)) step = Step.ROAD; }
            case ROAD -> { if (a.walk(52.5, 20.5)) step = Step.BELL; }
            case BELL -> { if (a.walk(52.5, 32)) step = Step.ORDER; }
            case ORDER -> {
                if (p.getMainHandItem().is(Afterfall.BANDAGE.get())) {
                    step = Step.RIDGE;
                } else {
                    var shape = mc.level.getBlockState(BELL).getShape(mc.level, BELL);
                    if (shape.isEmpty()) return;
                    a.look(shape.bounds().getCenter().add(Vec3.atLowerCornerOf(BELL)));
                    if (p.tickCount % 30 == 0 && p.pick(4, 1, false) instanceof BlockHitResult hit
                            && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(BELL)) {
                        p.connection.sendCommand("afterfall request hospital");
                    }
                }
            }
            case RIDGE -> { if (a.walk(39.5, 30.5)) step = Step.LOOKOUT; }
            case LOOKOUT -> { if (lookout.tick(mc, p)) step = Step.WEST; }
            case WEST -> { if (a.walk(48.5, 32)) step = Step.RETURN; }
            case RETURN -> { if (a.walk(52.5, 32)) step = Step.DOWN; }
            case DOWN -> { if (a.walk(52.5, 20.5)) step = Step.TURN; }
            case TURN -> { if (a.walk(48.5, 19.5)) step = Step.SPAWN; }
            case SPAWN -> {
                if (a.walk(48.5, 0.5)) {
                    // Clearing grass above the dirt patch can drop wheat seeds. Keep them in the save.
                    var bag = p.getInventory();
                    CleanJourney.require(treated, "bandage was not applied");
                    for (int slot = 0; slot < bag.getContainerSize(); slot++) {
                        var stack = bag.getItem(slot);
                        CleanJourney.require(stack.isEmpty() || stack.is(Items.WHEAT_SEEDS),
                                "unexpected supply after medical trip " + stack);
                    }
                    LogUtils.getLogger().info("AF_CLEAN returning seeds={}", bag.countItem(Items.WHEAT_SEEDS));
                    CleanJourney.beginSalvage();
                }
            }
        }
    }
}
