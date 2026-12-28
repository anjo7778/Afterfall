package dev.afterfall;

import static minecrafttransportsimulator.mcinterface.InterfaceManager.coreInterface;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import mcinterface1211.WrapperWorld;
import minecrafttransportsimulator.entities.instances.EntityVehicleF_Physics;
import minecrafttransportsimulator.entities.instances.PartGroundDevice;
import minecrafttransportsimulator.entities.instances.PartGroundDeviceFake;
import minecrafttransportsimulator.entities.instances.PartInteractable;
import minecrafttransportsimulator.items.instances.ItemVehicle;
import minecrafttransportsimulator.packloading.PackParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Leaves a single-player world in the ordinary way and opens it again, twice, with a parked Scout and a parked FT-17 from
 * the official pack. Fuel and cargo have to come back each time. In the second opening some of both moves from one vehicle
 * to the other, so the third has to show the newer values.
 *
 * <p>Only for a hosted runner. It creates its own world in a new folder, uses no keys or mouse and opens nothing to a
 * network. Nobody drives. Immersive Vehicles and its pack are the only other mods.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class VehicleReopenCheck {
    private static final String WORLD = "vehicle-reopen-" + UUID.randomUUID(), PACK = "mtsofficialpack", CARGO = "minecraft:iron_ingot";
    private static final List<String> MODELS = List.of("scout", "ft17"), GEAR = List.of("wheellarge", "ft17track");
    private static final int OPENINGS = 3;
    /** Ticks. The vehicles stand for STAY in every opening, and change half way through the second one. */
    private static final int STAY = 200, PATIENCE = 1200, CLIENT = 20 * 60 * 10;

    private enum Stage { TITLE, GENERATING, STAYING, QUIT, CLOSING, REOPEN, RETURNING, CLOSED }

    private record Spot(double x, double z) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, saved;
    private static volatile boolean shown;
    private static volatile Set<String> ids = Set.of();

    // Client thread
    private static int clientTicks;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static MinecraftServer running;
    private static UUID owner;
    private static int waited, recorded;
    /** Scout first, then FT-17. */
    private static List<EntityVehicleF_Physics> cars;
    private static List<Spot> parked;
    private static double[] fuel = {2500, 250};
    private static int[] cargo = {7, 5};

    private VehicleReopenCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        var now = stage;
        if (now == Stage.CLOSED || now == Stage.CLOSING) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        switch (now) {
            case TITLE -> {
                if (mc.screen instanceof TitleScreen title) create(mc, title);
            }
            case QUIT -> quit(mc);
            case REOPEN -> {
                if (!(mc.screen instanceof TitleScreen) || mc.getSingleplayerServer() != null) return;
                shown = false;
                opening++;
                stage = Stage.RETURNING;
                LogUtils.getLogger().info("AF5 vehicle opening world, number {}", opening);
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 vehicle: refused"); });
            }
            case STAYING -> {
                // The client has its own copies of both vehicles and only knows what the server sent.
                if (mc.player == null || mc.level == null || mc.player.tickCount <= 20) return;
                var seen = new HashSet<String>();
                for (var car : WrapperWorld.getWrapperFor(mc.level).getEntitiesOfType(EntityVehicleF_Physics.class))
                    seen.add(car.uniqueUUID.toString());
                if (seen.equals(ids)) shown = true;
            }
            default -> { }
        }
    }

    private static void create(Minecraft mc, TitleScreen title) {
        stage = Stage.GENERATING;
        var rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
        var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                rules, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(5L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                        .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
    }

    /** The same calls as the pause menu. The second one returns when the server has saved and ended. */
    private static void quit(Minecraft mc) {
        stage = Stage.CLOSING;
        mc.level.disconnect();
        mc.disconnect(new TitleScreen());
        require(saved == opening, "the server ended without a checked save");
        if (opening == OPENINGS) {
            stage = Stage.CLOSED;
            LogUtils.getLogger().info("AF5 vehicle PASS world saved and reopened twice");
            mc.stop();
            return;
        }
        mc.setScreen(new TitleScreen());
        // Only now, because the client keeps running while it waits for the server.
        stage = Stage.REOPEN;
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer()) return;
        var players = server.getPlayerList().getPlayers();
        var player = players.isEmpty() ? null : players.getFirst();
        switch (stage) {
            case GENERATING -> {
                if (player != null && player.tickCount >= 100) build(player);
            }
            case RETURNING -> {
                patience();
                var found = vehicles(server);
                require(found.size() <= MODELS.size(), found.size() + " vehicles");
                if (found.size() == MODELS.size()) returned(server, found);
            }
            case STAYING -> {
                patience();
                check(server);
                if (player == null) return;
                owner(player);
                if (opening == 2 && waited == STAY / 2) transfer();
                if (waited >= STAY && shown) next(Stage.QUIT);
            }
            default -> { }
        }
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 vehicle stage={} opening={} after={}", to, opening, waited);
        waited = 0;
        stage = to;
    }

    private static void patience() {
        require(++waited < PATIENCE, "stuck, seen by the client " + shown);
    }

    private static void build(ServerPlayer player) {
        running = player.server;
        owner(player);
        require(vehicles(running).isEmpty(), "a vehicle in a new world");
        var home = player.blockPosition();
        double y = home.getY() + 2;
        var scout = spawn("scout", "_blue", home.getX() + 8, y, home.getZ(), "wheellarge", 4);
        var tank = spawn("ft17", "_olive", home.getX() - 10, y, home.getZ(), "ft17track", 2);
        // The Scout has its glovebox. The FT-17 gets a standard crate, and its turret slot stays empty.
        var crate = PackParser.getItem(PACK, "crate", "");
        require(tank.addPartFromStack(crate.getNewStack(null), null, 4, false, false) != null, "no crate");
        cars = List.of(scout, tank);
        for (int i = 0; i < cars.size(); i++) {
            var car = cars.get(i);
            car.parkingBrakeVar.setTo(1, true);
            car.fuelTank.drain(car.fuelTank.getFluidLevel(), true);
            car.fuelTank.fill("lava", "minecraft", fuel[i], true);
            load(car, cargo[i]);
        }
        ids = Set.of(scout.uniqueUUID.toString(), tank.uniqueUUID.toString());
        next(Stage.STAYING);
    }

    private static EntityVehicleF_Physics spawn(String model, String color, double x, double y, double z, String gear, int count) {
        var world = WrapperWorld.getWrapperFor(running.overworld());
        ItemVehicle item = PackParser.getItem(PACK, model, color);
        require(item != null, "missing " + model);
        var car = new EntityVehicleF_Physics(world, null, item, null);
        car.position.set(x, y, z);
        world.spawnEntity(car);
        car.addPartsPostAddition(null, null);
        var wheel = PackParser.getItem(PACK, gear, "");
        for (int slot = 0; slot < count; slot++)
            require(car.addPartFromStack(wheel.getNewStack(null), null, slot, false, false) != null, model + " gear " + slot);
        return car;
    }

    /** The same two vehicles as new objects, where they were. */
    private static void returned(MinecraftServer server, List<EntityVehicleF_Physics> found) {
        require(server != running, "still the old world");
        for (int i = 0; i < found.size(); i++) {
            var car = found.get(i);
            require(!cars.contains(car), "an object of the old world");
            var spot = parked.get(i);
            require(Math.hypot(car.position.x - spot.x(), car.position.z - spot.z()) < 0.1,
                    MODELS.get(i) + " moved from " + spot + " to " + car.position);
        }
        require(Set.of(found.get(0).uniqueUUID.toString(), found.get(1).uniqueUUID.toString()).equals(ids), "other vehicles");
        running = server;
        cars = found;
        check(server);
        next(Stage.STAYING);
    }

    /** Part of the fuel and cargo changes the vehicle. The totals stay. */
    private static void transfer() {
        cars.get(0).fuelTank.drain(500, true);
        cars.get(1).fuelTank.fill("lava", "minecraft", 500, true);
        fuel = new double[] {2000, 750};
        cargo = new int[] {4, 8};
        for (int i = 0; i < cars.size(); i++) load(cars.get(i), cargo[i]);
        check(running);
    }

    private static void check(MinecraftServer server) {
        var found = vehicles(server);
        require(found.equals(cars), "other vehicles, " + found.size());
        for (int i = 0; i < cars.size(); i++) {
            var car = cars.get(i);
            var tank = car.fuelTank;
            var stack = hold(car).inventory.getStack(0);
            require(car.isValid && car.engines.size() == 1 && !car.engines.getFirst().running, MODELS.get(i) + " or its engine");
            require(tank.getFluid().equals("lava") && Math.abs(tank.getFluidLevel() - fuel[i]) < 0.01,
                    MODELS.get(i) + " has " + tank.getFluidLevel() + " " + tank.getFluid() + " instead of " + fuel[i]);
            require(stack.getSize() == cargo[i] && coreInterface.getStackItemName(stack).equals(CARGO),
                    MODELS.get(i) + " carries " + stack.getSize() + " instead of " + cargo[i]);
        }
        require(gear(cars.get(0)) == 4 && gear(cars.get(1)) == 2, "wheels " + gear(cars.get(0)) + ", tracks " + gear(cars.get(1)));
        require("crate".equals(hold(cars.get(1)).definition.systemName), "the crate is gone");
        for (var entity : server.overworld().getAllEntities())
            require(!(entity instanceof ItemEntity), "items on the ground: " + entity);
    }

    /** After the last tick and before the last save. */
    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        if (stage != Stage.CLOSING) return;
        check(running);
        parked = cars.stream().map(car -> new Spot(car.position.x, car.position.z)).toList();
        recorded = opening;
        LogUtils.getLogger().info("AF5 vehicle opening={} scout={}/{} ft17={}/{} fuel={} cargo={}", opening,
                level(0), hold(cars.get(0)).inventory.getStack(0).getSize(), level(1), hold(cars.get(1)).inventory.getStack(0).getSize(),
                level(0) + level(1), cargo[0] + cargo[1]);
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        // Also called after a crash. Then there is no record for this opening.
        if (recorded == opening) saved = opening;
    }

    private static void owner(ServerPlayer player) {
        var server = player.server;
        if (owner == null) owner = player.getUUID();
        require(server.isSingleplayer() && !server.isPublished() && server.isSingleplayerOwner(player.getGameProfile())
                && player.connection.getConnection().isMemoryConnection() && server.getPlayerList().getPlayerCount() == 1
                && !player.hasPermissions(1) && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && owner.equals(player.getUUID()), "not the same owner of a closed survival world without cheats");
    }

    /** In the order of MODELS. Another model is a failure. */
    private static List<EntityVehicleF_Physics> vehicles(MinecraftServer server) {
        var found = new ArrayList<EntityVehicleF_Physics>();
        for (var car : WrapperWorld.getWrapperFor(server.overworld()).getEntitiesOfType(EntityVehicleF_Physics.class)) {
            require(MODELS.contains(car.definition.systemName), "unexpected " + car.definition.systemName);
            found.add(car);
        }
        found.sort(Comparator.comparingInt(car -> MODELS.indexOf(car.definition.systemName)));
        return List.copyOf(found);
    }

    private static PartInteractable hold(EntityVehicleF_Physics car) {
        return car.allParts.stream().filter(part -> part instanceof PartInteractable box && box.inventory != null)
                .map(PartInteractable.class::cast).findFirst().orElseThrow();
    }

    private static void load(EntityVehicleF_Physics car, int count) {
        hold(car).inventory.setStack(coreInterface.getStackForProperties(CARGO, 0, count), 0);
    }

    /** Without the extra collision helpers that Immersive Vehicles adds itself. */
    private static long gear(EntityVehicleF_Physics car) {
        return car.allParts.stream().filter(part -> part instanceof PartGroundDevice device && !(part instanceof PartGroundDeviceFake)
                && GEAR.contains(device.definition.systemName)).count();
    }

    private static long level(int car) {
        return Math.round(cars.get(car).fuelTank.getFluidLevel());
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 vehicle at " + stage + ", opening " + opening + ": " + reason);
    }
}
