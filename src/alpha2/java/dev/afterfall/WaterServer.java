package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.GameRules;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class WaterServer {
    static final BlockPos BASE = new BlockPos(0, -59, 0);
    private static final int PASS = Integer.getInteger("afterfall.waterPass", 0);
    private static int ticks;
    private static boolean done;

    private WaterServer() {}

    private static int stock(WaterRig rig, BlockPos pos) {
        return rig.level().getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN)
                .getFluidInTank(0).getAmount();
    }

    @SubscribeEvent
    public static void ready(ServerStartedEvent event) {
        if (PASS == 0) return;
        AfterfallConfig.ALPHA1_OUTBREAK.set(true);
        var server = event.getServer();
        server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        LogUtils.getLogger().info("AF_WATER ready {}", PASS);
    }

    @SubscribeEvent
    public static void run(ServerTickEvent.Post event) {
        if (PASS == 0) return;
        var server = event.getServer();
        var players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) {
            if (done) server.halt(false);
            return;
        }
        if (done) return;
        var player = players.getFirst();
        var rig = new WaterRig(server.overworld(), BASE);
        var municipal = BASE.south(2);
        var level = rig.level();
        var district = District.at(municipal.getX(), municipal.getZ());
        ticks++;
        if (ticks == 1) {
            player.teleportTo(0.5, -60, 5.5);
            if (PASS == 1) {
                rig.install();
                level.setBlockAndUpdate(municipal, ShelterInlet.BLOCK.get().defaultBlockState());
            }
            var inlet = (ShelterInlet) level.getBlockEntity(municipal);
            int before = PASS == 1 ? 0 : 375;
            int charge = PASS == 1 ? 375 : 625;
            if (inlet.getEnergyStored() != 0 || stock(rig, municipal) != before
                    || MunicipalWater.get(level.getDataStorage()).remaining(district) != MunicipalWater.RESERVE - before
                    || inlet.receiveEnergy(charge, false) != charge) {
                throw new IllegalStateException("Unexpected starting district or inlet balance");
            }
        }
        if (PASS == 1 && (ticks == 80 || ticks == 160 || ticks == 240)) rig.check(ticks);
        if (ticks == 400) {
            rig.check(400);
            int expected = PASS == 1 ? 375 : 1000;
            int remaining = MunicipalWater.get(level.getDataStorage()).remaining(district);
            if (stock(rig, municipal) != expected || remaining != MunicipalWater.RESERVE - expected
                    || ((ShelterInlet) level.getBlockEntity(municipal)).getEnergyStored() != 0) {
                throw new IllegalStateException("Remote import failed, district reserve " + remaining);
            }
            LogUtils.getLogger().info("AF_WATER stored={} district={}", expected, remaining);
            if (PASS == 1) {
                rig.motor(1, false);
                rig.motor(3, false);
            } else {
                rig.drainAfterRestart();
            }
            LogUtils.getLogger().info("AF_WATER server PASS {}", PASS);
            player.sendSystemMessage(Component.literal("AF_WATER verified " + PASS));
            done = true;
        }
    }
}
