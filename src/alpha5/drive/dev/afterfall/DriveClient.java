package dev.afterfall;

import static dev.afterfall.LogisticsTrial.require;
import static minecrafttransportsimulator.mcinterface.InterfaceManager.packetInterface;

import mcinterface1211.WrapperPlayer;
import mcinterface1211.WrapperWorld;
import minecrafttransportsimulator.baseclasses.ComputedVariable;
import minecrafttransportsimulator.entities.instances.EntityVehicleF_Physics;
import minecrafttransportsimulator.entities.instances.PartSeat;
import minecrafttransportsimulator.packets.instances.PacketEntityVariableSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class DriveClient {
    private static final int PASS = Integer.getInteger("afterfall.link", 0);
    private static int ticks, seen;
    private static String verified;
    private static boolean braking, powered;
    private static double x, z;

    @SubscribeEvent
    public static void message(ClientChatReceivedEvent.System event) {
        String prefix = "AF5 verified " + PASS + " ";
        String text = event.getMessage().getString();
        if (text.startsWith(prefix)) verified = text.substring(prefix.length());
    }

    private static void control(ComputedVariable variable, double value) {
        packetInterface.sendToServer(new PacketEntityVariableSet(variable, value));
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (PASS == 0 || mc.player == null || mc.level == null || mc.screen != null) return;
        require(!mc.hasSingleplayerServer(), "remote client required");
        var cars = WrapperWorld.getWrapperFor(mc.level).getEntitiesOfType(EntityVehicleF_Physics.class);
        if (cars.size() != 1) return;
        var car = cars.element();
        if (++seen == 20) {
            mc.player.connection.sendCommand("afterfall_scout_ready");
            System.out.println("AF5 client ready " + car.uniqueUUID);
        }
        if (PASS == 1 && car.allParts.stream().anyMatch(p -> p instanceof PartSeat seat
                && seat.placementDefinition.isController && seat.rider == WrapperPlayer.getWrapperFor(mc.player))) {
            if (++ticks == 1) {
                x = car.position.x;
                z = car.position.z;
            }
            double distance = Math.hypot(car.position.x - x, car.position.z - z);
            if (ticks % 20 == 0) System.out.println("AF5 client driving " + ticks + " distance=" + distance);
            if (distance >= 6 || ticks > 240) braking = true;
            if (ticks == 15 && !car.engines.getFirst().running && !car.engines.getFirst().magnetoVar.isActive) {
                packetInterface.sendToServer(new minecrafttransportsimulator.packets.instances.PacketPartEngine(
                        car.engines.getFirst(), minecrafttransportsimulator.packets.instances.PacketPartEngine.Signal.AS_ON));
            }
            if (ticks >= 30) {
                var engine = car.engines.getFirst();
                if (engine.running && engine.rpm > 0 && distance > 2) powered = true;
                if (!braking && ticks == 30)
                    control(engine.shiftUpVar, 1);
                if (ticks % 20 == 0) System.out.println("AF5 engine running=" + engine.running + " gear=" + engine.currentGearVar.currentValue + " rpm=" + engine.rpm);
                control(car.parkingBrakeVar, braking ? 1 : 0);
                control(car.brakeVar, braking ? 1 : 0);
                control(car.throttleVar, braking ? 0 : 0.65);
            }
        }
        if (verified == null) return;
        require(car.uniqueUUID.toString().equals(verified), "client vehicle identity");
        require(PASS == 2 || powered && braking && Math.hypot(car.position.x - x, car.position.z - z) >= 5, "client distance");
        System.out.println("AF5 client PASS " + PASS + " " + car.uniqueUUID + " pos=" + car.position);
        mc.level.disconnect();
        mc.disconnect(new TitleScreen());
        mc.stop();
    }
}
