package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.VanillaGameEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Compiled exclusively for the opt-in runClient check in a disposable directory. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class ClientSurvivalCheck {
    private static final String WORLD = "afterfall-test-" + UUID.randomUUID();
    private enum Stage { TITLE, GENERATING, AID, EVADE, COVER, STOP, PLAYING, CRAFT, LEAVE, REOPEN, LOADING, RENEW, OBSERVE, CRITICAL, RESPAWNING, RECOVERED, COMBAT, PRESSURE, PASSED }
    private static volatile Stage stage = Stage.TITLE;
    private static ClientFirstAid firstAid;
    private static ClientFieldSupply supply;
    private static ClientCombat combat;
    private static ClientCover cover;
    private static ClientPressure pressure;
    private static UUID originalPlayer;
    private static int renewalStart;
    private static int renewedAt;
    private static int renewedLeft;
    private static boolean sentDose;
    private static int respawnDeadline;
    private static UUID resident;
    private static Zombie pursuer;
    private static Zombie north;
    private static Zombie south;
    private static double originX;
    private static double originZ;
    private static int trackingTicks;
    private static volatile int leg;
    private static int retreatStart;
    private static volatile boolean moving;
    private static BlockPos cache;
    private static BlockPos bell;
    private static int pausedAt;
    private static int start;
    private static long startedAt;
    private static volatile int fps;
    private static boolean profileStarted;

    private ClientSurvivalCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        fps = client.getFps();
        if (client.getOverlay() != null) return;
        if (stage == Stage.PRESSURE) {
            pressure.input(client);
            return;
        }
        if (stage == Stage.COVER) {
            var current = cover;
            if (current != null) current.input(client);
            return;
        }
        if (stage == Stage.COMBAT) {
            combat.input(client);
            return;
        }
        if (stage == Stage.AID) {
            firstAid.input(client);
            return;
        }
        if (stage == Stage.EVADE && client.player != null) {
            client.options.keyUse.setDown(false);
            client.player.setYRot(leg == 1 ? 180 : 90);
            client.player.setXRot(0);
            client.options.keyUp.setDown(moving);
            return;
        }
        if (stage == Stage.STOP) {
            client.options.keyUp.setDown(false);
            moving = false;
            return;
        }
        if (stage == Stage.CRAFT) {
            supply.input(client);
            return;
        }
        if (stage == Stage.RENEW && !sentDose && client.player != null && client.gameMode != null
                && client.screen == null && client.player.getMainHandItem().is(Afterfall.SUPPRESSANT.get())) {
            sentDose = true;
            client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND);
            return;
        }
        if (stage == Stage.CRITICAL && client.screen instanceof DeathScreen && client.player != null) {
            stage = Stage.RESPAWNING;
            client.player.respawn();
            client.setScreen(null);
            return;
        }
        if (stage == Stage.PLAYING && !profileStarted) {
            client.options.keyUse.setDown(false);
            require(ClientSceneProfile.begin(8), "begin frame sample");
            profileStarted = true;
        }
        if (stage == Stage.LEAVE) require(ClientSceneProfile.finished(), "incomplete frame sample");
        if (stage == Stage.TITLE && client.screen instanceof TitleScreen title) {
            stage = Stage.GENERATING;
            LogUtils.getLogger().info("AF_CLIENT creating disposable survival world");
            // Flat worlds can spawn slimes before the player joins the scripted encounter.
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, true,
                    rules, WorldDataConfiguration.DEFAULT);
            client.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(7211L, false, false),
                    registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
        } else if (stage == Stage.LEAVE || stage == Stage.PASSED) {
            boolean done = stage == Stage.PASSED;
            client.options.keyUse.setDown(false);
            stage = Stage.REOPEN;
            client.level.disconnect();
            client.disconnect(new TitleScreen());
            if (done) {
                LogUtils.getLogger().info("AF_CLIENT PASS saved and rejoined");
                client.stop();
            } else {
                client.setScreen(new TitleScreen());
            }
        } else if (stage == Stage.REOPEN && client.screen instanceof TitleScreen && client.getSingleplayerServer() == null) {
            stage = Stage.LOADING;
            LogUtils.getLogger().info("AF_CLIENT reopening survival world");
            client.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("reopen cancelled"); });
        }
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.isDedicatedServer() || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        if (stage == Stage.CRITICAL || stage == Stage.RESPAWNING || stage == Stage.RECOVERED) {
            require(server.getTickCount() < respawnDeadline, "infection death or respawn timed out at " + stage);
        }
        if (player.tickCount < 100) return;
        if (stage == Stage.GENERATING) {
            var level = player.serverLevel();
            require(Infection.enabled() && RegionalOutbreak.get(level).day() == 1, "Day 1 profile");
            require(player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL, "survival mode");
            require(!level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING), "unexpected natural spawns");
            cache = player.blockPosition().offset(0, 0, 2);
            firstAid = new ClientFirstAid(player, cache);
            stage = Stage.AID;
        } else if (stage == Stage.AID && firstAid.check(player)) {
            originX = player.getX();
            originZ = player.getZ();
            leg = trackingTicks = 0;
            north = spawnHusk(player, -2);
            south = spawnHusk(player, 2);
            retreatStart = player.tickCount;
            stage = Stage.EVADE;
        } else if (stage == Stage.EVADE) {
            require(player.tickCount - retreatStart < 420 && player.isAlive() && Wounds.remaining(player) == 0,
                    "retreat timeout or new wound");
            if (!moving) {
                if (north.getTarget() != player || south.getTarget() != player) return;
                moving = true;
            }
            // Once both acquire the player, even a single missed server tick breaks the streak.
            for (var mob : java.util.List.of(north, south)) {
                require(mob.isAlive() && mob.getTarget() == player && mob.hasLineOfSight(player),
                        "lost sight or target on retreat leg " + leg + " after " + trackingTicks + " ticks");
            }
            trackingTicks++;
            double west = originX - player.getX();
            double northward = originZ - player.getZ();
            if (leg == 0 && west >= 20) {
                require(originX + 8 - north.getX() >= 6 && originX + 8 - south.getX() >= 6,
                        "neither pursuit route may stall");
                LogUtils.getLogger().info("AF_RETREAT targets=2 west={} northTravel={} southTravel={} ticks={}",
                        west, originX + 8 - north.getX(), originX + 8 - south.getX(), player.tickCount - retreatStart);
                leg = 1;
            } else if (leg == 1 && northward >= 16) {
                leg = 2;
            }
            if (leg != 2 || west < 40) return;
            require(trackingTicks >= 240 && northward >= 16, "short retreat");
            require(originX + 8 - north.getX() >= 18 && originX + 8 - south.getX() >= 18
                    && originZ - 2 - north.getZ() >= 5 && originZ + 2 - south.getZ() >= 5,
                    "pursuers did not follow both axes");
            LogUtils.getLogger().info("AF_PURSUIT targets=2 turns=2 tracked={} west={} north={} first=({}, {}) second=({}, {})",
                    trackingTicks, west, northward, originX + 8 - north.getX(), originZ - 2 - north.getZ(),
                    originX + 8 - south.getX(), originZ + 2 - south.getZ());
            cover = new ClientCover(player, north, south);
            stage = Stage.COVER;
        } else if (stage == Stage.COVER && cover.check(player)) {
            cover = null;
            north = south = null;
            retreatStart = player.tickCount;
            stage = Stage.STOP;
        } else if (stage == Stage.STOP) {
            require(player.tickCount - retreatStart < 100, "failed to release movement");
            if (moving || player.tickCount - retreatStart < 15) return;
            supply = new ClientFieldSupply(player);
            pursuit(player);
            start = server.getTickCount();
            startedAt = System.nanoTime();
            stage = Stage.PLAYING;
        } else if (stage == Stage.PLAYING) {
            var level = player.serverLevel();
            if (pursuer != null && pursuer.getTarget() == player && pursuer.hasLineOfSight(player)
                    && pursuer.distanceToSqr(player) < 16) {
                LogUtils.getLogger().info("AF_CLIENT visible pursuit reached player in {} ticks",
                        server.getTickCount() - start);
                pursuer.discard();
                pursuer = null;
            }
            int elapsed = server.getTickCount() - start;
            if (elapsed < 120 || elapsed % 20 != 0) return;
            if (elapsed == 120) {
                require(pursuer == null, "no visual pursuit");
                clinic(player);
            }
            int day = 1 + (elapsed - 120) / 20;
            var data = RegionalOutbreak.get(level);
            require(player.isAlive(), "player died before day " + day);
            require(data.day() == day, "calendar day " + day);
            require(!OutbreakBroadcasts.deliver(player, data, level.getSeed()), "missing automatic bulletin " + day);
            if (day < 9) {
                // Allow a full broadcast interval at each dawn. This accelerates the calendar only.
                level.setDayTime(24000L * day + 100);
                return;
            }
            require(data.report(level.getSeed(), District.at(bell.getX(), bell.getZ())).stage()
                    == District.Stage.OFFLINE, "district stayed open");
            require(EmergencyDispatch.request(player, level, bell, data, DistrictService.HOSPITAL, true)
                    .equals("empty"), "hospital restocked");
            supply.start(player);
            stage = Stage.CRAFT;
        } else if (stage == Stage.CRAFT && supply.completed(player)) {
            var data = RegionalOutbreak.get(player.serverLevel());
            LogUtils.getLogger().info("AF_CLIENT nine bulletins, district offline, field reserve crafted");
            var runtime = Runtime.getRuntime();
            double rate = (server.getTickCount() - start) * 1e9 / (System.nanoTime() - startedAt);
            LogUtils.getLogger().info("AF_CLIENT day={} fps={} ticksPerSecond={} heapUsedMiB={} water={}",
                    data.day(), fps, rate, (runtime.totalMemory() - runtime.freeMemory()) / 1048576, Hydration.read(player));
            stage = Stage.LEAVE;
        } else if (stage == Stage.LOADING) {
            verify(player);
            supply.verify(player);
            originalPlayer = player.getUUID();
            // Advance medical time only. Spend one active second before requesting a fresh pause.
            int reserve = Infection.reserve(player);
            require(reserve <= Infection.DOSE, "invalid saved reserve");
            for (int i = 0; i <= reserve; i++) Infection.second(player);
            require(Infection.reserve(player) == 0 && Infection.remaining(player) == pausedAt - 1,
                    "first dose did not expire and resume");
            renewalStart = player.tickCount;
            stage = Stage.RENEW;
        } else if (stage == Stage.RENEW) {
            require(player.isAlive() && player.tickCount - renewalStart < 300, "field renewal timed out");
            if (Infection.reserve(player) == 0) return;
            renewedAt = player.tickCount;
            renewedLeft = Infection.remaining(player);
            int elapsed = renewedAt / 20 - renewalStart / 20;
            require(player.getInventory().countItem(Afterfall.SUPPRESSANT.get()) == 0
                    && player.getMainHandItem().isEmpty(), "field dose not consumed");
            // The use packet may precede or follow the periodic medical update.
            require(Infection.reserve(player) <= Infection.DOSE && Infection.reserve(player) >= Infection.DOSE - 1
                    && renewedLeft > 0 && renewedLeft < pausedAt
                    && renewedLeft + Infection.reserve(player) == pausedAt - 1 + Infection.DOSE - elapsed,
                    "renewal changed the infection clock");
            stage = Stage.OBSERVE;
        } else if (stage == Stage.OBSERVE) {
            if (player.tickCount - renewedAt < 40) return;
            require(Infection.remaining(player) == renewedLeft
                    && Infection.reserve(player) == pausedAt - 1 + Infection.DOSE - renewedLeft
                            - (player.tickCount / 20 - renewalStart / 20),
                    "renewed treatment failed to pause progression");
            LogUtils.getLogger().info("AF_RENEW day=9 crafted=1 left=0 infection={} reserve={}",
                    renewedLeft, Infection.reserve(player));
            ClientFirstAid.bite(player);
            int remaining = Infection.reserve(player) + Infection.remaining(player);
            require(remaining > 1 && remaining <= Infection.DOSE + Infection.ONSET, "invalid saved countdown");
            for (int i = 1; i < remaining; i++) Infection.second(player);
            require(player.isAlive() && Infection.reserve(player) == 0 && Infection.remaining(player) == 1,
                    "countdown before terminal tick");
            // The regular player tick must inflict the final damage. Let vanilla show its death screen.
            respawnDeadline = server.getTickCount() + 400;
            stage = Stage.CRITICAL;
        } else if (stage == Stage.RECOVERED) {
            var level = player.serverLevel();
            var data = RegionalOutbreak.get(level);
            require(player.isAlive() && Wounds.remaining(player) == 0 && Infection.remaining(player) == 0
                    && Infection.reserve(player) == 0, "old illness resumed after respawn");
            require(data.day() == 9 && data.report(level.getSeed(), District.at(bell.getX(), bell.getZ())).stage()
                    == District.Stage.OFFLINE, "death reset district");
            require(level.getBlockEntity(cache) instanceof ChestBlockEntity chest && chest.isEmpty()
                    && chest.getLootTable() == null, "death replenished chest");
            require(level.getEntity(resident) instanceof Villager patient && Infection.reserve(patient) > 0,
                    "death reset the resident");
            LogUtils.getLogger().info("AF_RESPAWN healthy, day=9, resident treated, chest empty, water={}",
                    Hydration.read(player));
            combat = new ClientCombat(player);
            stage = Stage.COMBAT;
        } else if (stage == Stage.COMBAT && combat.check(player)) {
            pressure = new ClientPressure(player);
            stage = Stage.PRESSURE;
        } else if (stage == Stage.PRESSURE && pressure.check(player)) {
            stage = Stage.PASSED;
        }
    }

    // Sample navigation before the standalone listener processes the chest at LOWEST.
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void noise(VanillaGameEvent event) {
        if (stage == Stage.COVER && event.getCause() instanceof ServerPlayer) cover.sound(event);
    }

    @SubscribeEvent
    public static void shield(LivingShieldBlockEvent event) {
        if (stage == Stage.PRESSURE) pressure.block(event);
    }

    @SubscribeEvent
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || stage != Stage.RESPAWNING) return;
        var level = player.serverLevel();
        // Check before the periodic sender can mask a missing bulletin marker.
        require(!event.isEndConquered() && player.isAlive() && originalPlayer.equals(player.getUUID())
                && !OutbreakBroadcasts.deliver(player, RegionalOutbreak.get(level), level.getSeed()),
                "new life repeated bulletin or changed player");
        require(Wounds.remaining(player) == 0 && Infection.remaining(player) == 0 && Infection.reserve(player) == 0,
                "respawn copied per-life medical data");
        LogUtils.getLogger().info("AF_RESPAWN terminal infection, new life, no duplicate bulletin");
        stage = Stage.RECOVERED;
    }

    private static Zombie spawnHusk(ServerPlayer player, int offset) {
        var level = player.serverLevel();
        var mob = EntityType.HUSK.create(level);
        mob.moveTo(originX + 8, player.getY(), player.getZ() + offset);
        require(level.addFreshEntity(mob), "retreat pursuer");
        return mob;
    }

    private static void pursuit(ServerPlayer player) {
        var level = player.serverLevel();
        // Leave the target selector and navigation to the game. Spawn the resident only afterwards.
        pursuer = EntityType.ZOMBIE.create(level);
        pursuer.moveTo(player.getX() + 7, player.getY(), player.getZ());
        pursuer.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        pursuer.setPersistenceRequired();
        require(level.addFreshEntity(pursuer), "pursuer");
        LogUtils.getLogger().info("AF_CLIENT scavenging, bite and bleeding treatment verified");
    }

    private static Villager resident(ServerPlayer player, double offset) {
        var level = player.serverLevel();
        var person = EntityType.VILLAGER.create(level);
        person.moveTo(player.getX() + offset, player.getY(), player.getZ());
        person.setNoAi(true);
        person.setPersistenceRequired();
        require(level.addFreshEntity(person), "resident");
        return person;
    }

    private static void clinic(ServerPlayer player) {
        var level = player.serverLevel();
        bell = player.blockPosition().offset(0, 0, -2);
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        var staff = resident(player, -2);
        staff.setVillagerData(staff.getVillagerData().setProfession(VillagerProfession.CLERIC));
        var data = RegionalOutbreak.get(level);
        for (int i = 0; i < 2; i++) {
            require(EmergencyDispatch.request(player, level, bell, data, DistrictService.HOSPITAL, true)
                    .equals("suppressant"), "clinic could not issue dose");
        }
        require(EmergencyDispatch.request(player, level, bell, data, DistrictService.HOSPITAL).equals("empty"),
                "hospital reserve was not shared");
        var doses = player.getMainHandItem();
        require(doses.is(Afterfall.SUPPRESSANT.get()) && doses.getCount() == 2, "missing issued doses");
        pausedAt = Infection.remaining(player);
        doses.use(level, player, InteractionHand.MAIN_HAND);
        require(pausedAt > 0 && pausedAt < Infection.ONSET && Infection.reserve(player) > 0, "first treatment");

        var patient = resident(player, 2);
        resident = patient.getUUID();
        var attacker = EntityType.ZOMBIE.create(level);
        attacker.moveTo(patient.getX() + 1, patient.getY(), patient.getZ());
        attacker.setNoAi(true);
        require(level.addFreshEntity(attacker), "attack on resident");
        Infection.grab(patient, attacker, level.getGameTime());
        patient.hurt(level.damageSources().mobAttack(attacker), 3);
        attacker.discard();
        require(CivilianAlerts.inDanger(staff) && Infection.offDuty(patient), "civilian alarm or infection missing");
        player.setShiftKeyDown(true);
        SuppressantItem.interact(new PlayerInteractEvent.EntityInteract(player, InteractionHand.MAIN_HAND, patient));
        player.setShiftKeyDown(false);
        require(doses.isEmpty() && Infection.reserve(patient) == Infection.DOSE, "resident treatment");
        LogUtils.getLogger().info("AF_CLIENT clinic exhausted, witness alerted and both patients treated");
    }

    private static void verify(ServerPlayer player) {
        var level = player.serverLevel();
        var data = RegionalOutbreak.get(level);
        require(data.readable() && data.day() == 9 && !OutbreakBroadcasts.deliver(player, data, level.getSeed()),
                "saved district and bulletin");
        require(level.getEntity(resident) instanceof Villager patient && Infection.reserve(patient) > 0
                && Infection.remaining(patient) == Infection.ONSET, "missing resident or lost treatment");
        require(level.getBlockEntity(cache) instanceof ChestBlockEntity chest && chest.isEmpty()
                && chest.getLootTable() == null, "depleted chest");
        require(Wounds.remaining(player) == 0 && Infection.reserve(player) > 0
                && Infection.remaining(player) == pausedAt, "saved medical state");
        require(player.getMainHandItem().is(Afterfall.SUPPRESSANT.get())
                && player.getMainHandItem().getCount() == 1, "inventory");
        require(Hydration.read(player).isPresent() == ModList.get().isLoaded("thirstwastaken2"), "water status");
        LogUtils.getLogger().info("AF_CLIENT restored day, resident, supplies, wounds, infection, water={}",
                Hydration.read(player));
    }

    private static void require(boolean result, String check) {
        if (!result) throw new IllegalStateException("AF_CLIENT failed " + check);
    }
}
