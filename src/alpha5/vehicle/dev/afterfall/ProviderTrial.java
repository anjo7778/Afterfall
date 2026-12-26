package dev.afterfall;

import static dev.afterfall.LogisticsTrial.require;
import static minecrafttransportsimulator.mcinterface.InterfaceManager.coreInterface;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import mcinterface1211.WrapperWorld;
import minecrafttransportsimulator.entities.instances.EntityVehicleF_Physics;
import minecrafttransportsimulator.entities.instances.PartInteractable;
import minecrafttransportsimulator.items.instances.ItemVehicle;
import minecrafttransportsimulator.packloading.PackParser;
import net.minecraft.server.level.ServerLevel;

final class ProviderTrial {
    private static EntityVehicleF_Physics original;

    static void run(ServerLevel level, int pass, int tick) throws IOException {
        var world = WrapperWorld.getWrapperFor(level);
        var vehicles = world.getEntitiesOfType(EntityVehicleF_Physics.class);
        var marker = Path.of("scout.uuid");
        if (pass == 1 && tick == 60) {
            require(vehicles.isEmpty() && !Files.exists(marker), "expected fresh world");
            ItemVehicle item = PackParser.getItem("mtsofficialpack", "scout", "_blue");
            require(item != null, "missing Scout");
            var car = new EntityVehicleF_Physics(world, null, item, null);
            car.position.set(1032, -58, 1032);
            world.spawnEntity(car);
            car.addPartsPostAddition(null, null);
            var tank = car.fuelTank;
            tank.drain(tank.getFluidLevel(), true);
            tank.fill("lava", "minecraft", 2500, true);
            cargo(car).inventory.setStack(coreInterface.getStackForProperties("minecraft:iron_ingot", 0, 7), 0);
            Files.writeString(marker, car.uniqueUUID.toString());
            return;
        }
        require(vehicles.size() == 1, "vehicles=" + vehicles.size());
        var car = vehicles.element();
        require(car.isValid && car != original, "stale instance");
        require(car.uniqueUUID.toString().equals(Files.readString(marker)), "different vehicle");
        var tank = car.fuelTank;
        var stack = cargo(car).inventory.getStack(0);
        String name = coreInterface.getStackItemName(stack);
        System.out.println("AF5 Scout " + car.uniqueUUID + " " + tank.getFluid() + " " + tank.getFluidLevel()
                + " " + name + " x" + stack.getSize());
        require(tank.getFluidLevel() == 2500 && tank.getFluid().equals("lava"), "fuel");
        require(stack.getSize() == 7 && name.equals("minecraft:iron_ingot"), "cargo");
        if (pass == 1 && tick == 80) {
            // An active Scout kept its chunk loaded. Release the IV instance before dropping the ticket.
            original = car;
            car.remove();
        }
    }

    private static PartInteractable cargo(EntityVehicleF_Physics car) {
        return car.allParts.stream().filter(p -> p instanceof PartInteractable c && c.inventory != null)
                .map(PartInteractable.class::cast).findFirst().orElseThrow();
    }
}
