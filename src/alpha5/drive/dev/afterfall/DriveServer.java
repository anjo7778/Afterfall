package dev.afterfall;

import static dev.afterfall.LogisticsTrial.require;
import static minecrafttransportsimulator.mcinterface.InterfaceManager.coreInterface;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import mcinterface1211.WrapperPlayer;
import mcinterface1211.WrapperWorld;
import minecrafttransportsimulator.entities.instances.EntityVehicleF_Physics;
import minecrafttransportsimulator.entities.instances.PartGroundDevice;
import minecrafttransportsimulator.entities.instances.PartSeat;
import minecrafttransportsimulator.items.instances.ItemVehicle;
import minecrafttransportsimulator.packloading.PackParser;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.minecraft.world.level.GameRules;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class DriveServer {
    private static final int PASS = Integer.getInteger("afterfall.link", 0);
    private static final Path RECORD = Path.of("scout.txt");
    private static int ticks, stopped;
    private static boolean verified, powered, ready;

    @SubscribeEvent
    public static void commands(RegisterCommandsEvent event) {
        if (PASS == 0) return;
        event.getDispatcher().register(Commands.literal("afterfall_scout_ready")
                .requires(source -> source.getEntity() instanceof ServerPlayer)
                .executes(context -> {
                    ready = true;
                    return 1;
                }));
    }
    private static PartSeat seat;
    private static PartGroundDevice wheel;
    private static double startX, startZ;

    @SubscribeEvent
    public static void start(ServerStartedEvent event) {
        if (PASS == 0) return;
        require(AfterfallConfig.ALPHA5_LOGISTICS.get(), "flags");
        var server = event.getServer();
        server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        var world = WrapperWorld.getWrapperFor(server.overworld());
        server.overworld().setChunkForced(0, 0, true);
        server.overworld().getChunk(0, 0);
        if (PASS == 1) {
            ItemVehicle item = PackParser.getItem("mtsofficialpack", "scout", "_blue");
            var car = new EntityVehicleF_Physics(world, null, item, null);
            car.position.set(8, -58, 6);
            world.spawnEntity(car);
            car.addPartsPostAddition(null, null);
            var tire = PackParser.getItem("mtsofficialpack", "wheellarge", "");
            for (int i = 0; i < 4; i++) {
                wheel = (PartGroundDevice) car.addPartFromStack(tire.getNewStack(null), null, i, false, false);
                require(wheel != null, "wheel " + i);
            }
            var driver = PackParser.getItem("mtsofficialpack", "carseat", "_black");
            seat = (PartSeat) car.addPartFromStack(driver.getNewStack(null), null, 5, false, false);
            require(seat != null && seat.placementDefinition.isController, "driver seat");
            car.fuelTank.drain(car.fuelTank.getFluidLevel(), true);
            car.fuelTank.fill("lava", "minecraft", 2500, true);
            ProviderTrial.cargo(car).inventory.setStack(coreInterface.getStackForProperties("minecraft:iron_ingot", 0, 7), 0);
            require(car.engines.size() == 1, "engine");
        }
        System.out.println("AF5 ready " + PASS);
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) throws IOException {
        if (PASS == 0) return;
        var server = event.getServer();
        var players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) {
            if (verified) server.halt(false);
            return;
        }
        var player = players.getFirst();
        require(!player.isCreative() && !player.isSpectator() && !player.hasPermissions(2), "Survival required");
        if (!ready) {
            require(player.tickCount < 1500, "client readiness timeout");
            if (PASS == 1 && player.tickCount == 5) player.teleportTo(5.5, -60, 6.5);
            return;
        }
        ticks++;
        if (ticks < 40 || verified) return;
        require(ticks < 480, "drive timeout");
        var vehicles = WrapperWorld.getWrapperFor(server.overworld()).getEntitiesOfType(EntityVehicleF_Physics.class);
        require(vehicles.size() == 1, "vehicles=" + vehicles.size());
        var car = vehicles.element();
        var engine = car.engines.getFirst();
        var driver = WrapperPlayer.getWrapperFor(player);
        if (PASS == 1) {
            if (ticks == 40) wheel.setFlatState(true);
            if (ticks == 50) {
                require(wheel.flatVar.isActive, "flat tire");
                wheel.setFlatState(false);
            }
            if (ticks == 80) {
                require(!wheel.flatVar.isActive, "repair");
                startX = car.position.x;
                startZ = car.position.z;
                require(seat.setRider(driver, true), "mount");
                System.out.println("AF5 tire repaired and mounted " + car.position);
            }
            if (ticks < 80) return;
            double distance = Math.hypot(car.position.x - startX, car.position.z - startZ);
            if (ticks % 20 == 0) System.out.println("AF5 server tick=" + ticks + " rider=" + (seat.rider == driver)
                    + " rpm=" + engine.rpm + " gear=" + engine.currentGearVar.currentValue
                    + " gas=" + car.throttleVar.currentValue + " brake=" + car.brakeVar.currentValue
                    + " park=" + car.parkingBrakeVar.isActive + " distance=" + distance + " fuel=" + car.fuelTank.getFluidLevel());
            if (ticks > 100 && stopped == 0) require(seat.rider == driver, "lost driver");
            if (seat.rider == driver && engine.running && car.throttleVar.currentValue > 0 && distance > 2) powered = true;
            if (stopped == 0 && powered && distance >= 5 && car.parkingBrakeVar.isActive && car.groundVelocity < 0.01) {
                seat.removeRider();
                if (engine.magnetoVar.isActive) engine.magnetoVar.setTo(0, true);
                stopped = ticks;
            }
            if (stopped == 0 || ticks - stopped < 60) return;
            require(!engine.running && car.fuelTank.getFluidLevel() < 2500, "fuel or stop");
            Files.writeString(RECORD, player.getUUID() + " " + car.uniqueUUID + " " + car.fuelTank.getFluidLevel()
                    + " " + car.position.x + " " + car.position.z);
        } else if (ticks < 100) return;
        var record = Files.readString(RECORD).split(" ");
        require(record[0].equals(player.getUUID().toString()) && record[1].equals(car.uniqueUUID.toString()), "identity");
        require(Math.hypot(car.position.x - Double.parseDouble(record[3]), car.position.z - Double.parseDouble(record[4])) < 0.1, "position");
        require(car.fuelTank.getFluid().equals("lava") && car.fuelTank.getFluidLevel() > 0
                && Math.abs(car.fuelTank.getFluidLevel() - Double.parseDouble(record[2])) < 0.01, "fuel");
        var cargo = ProviderTrial.cargo(car).inventory.getStack(0);
        require(cargo.getSize() == 7 && coreInterface.getStackItemName(cargo).equals("minecraft:iron_ingot"), "cargo");
        var tires = car.allParts.stream().filter(p -> p instanceof PartGroundDevice t && !t.flatVar.isActive).count();
        require(tires == 4, "tires=" + tires);
        verified = true;
        System.out.println("AF5 server PASS " + PASS + " " + car.uniqueUUID + " fuel=" + car.fuelTank.getFluidLevel()
                + " cargo=7 tires=" + tires + " pos=" + car.position);
        player.sendSystemMessage(Component.literal("AF5 verified " + PASS + " " + car.uniqueUUID));
    }
}
