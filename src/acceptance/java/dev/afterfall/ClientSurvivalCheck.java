package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Compiled exclusively for the opt-in runClient check in a disposable directory. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class ClientSurvivalCheck {
    private static final String WORLD = "afterfall-test-" + UUID.randomUUID();
    private enum Stage { TITLE, GENERATING, PLAYING, LEAVE, REOPEN, LOADING, PASSED, TRAILS }
    private static volatile Stage stage = Stage.TITLE;
    private static UUID resident;
    private static Zombie pursuer;
    private static BlockPos cache;
    private static BlockPos bell;
    private static int pausedAt;
    private static int start;
    private static long startedAt;
    private static volatile int fps;
    private static boolean profileStarted;
    private static volatile boolean droneSeen;

    private static volatile boolean screenSeen;
    private static volatile boolean hpSeen;
    @SubscribeEvent(priority=net.neoforged.bus.api.EventPriority.LOWEST,receiveCanceled=true)
    public static void hp(net.neoforged.neoforge.client.event.RenderGuiLayerEvent.Pre event) {
        if (event.getName().equals(net.neoforged.neoforge.client.gui.VanillaGuiLayers.PLAYER_HEALTH)
                && event.isCanceled() && HealthDisplay.number(3.3F).equals("3.3")) hpSeen=true;
    }
    @SubscribeEvent
    public static void rendered(net.neoforged.neoforge.client.event.ScreenEvent.Render.Post event) {
        if (event.getScreen() instanceof PlateScreen && !screenSeen) {
            var view=PlateSync.view(Minecraft.getInstance().player);
            require(view[ArmorZone.RIGHT_LEG.ordinal()]==((6<<8)|81),"plate update missing");
            require(Math.abs(PlateScreen.through(PlateItem.Rating.CERAMIC,54,false,false)-3.3F)<.001F,"damage preview");
            screenSeen=true;
            LogUtils.getLogger().info("AF_SCREEN PASS synchronized equipment screen and damage preview");
        }
    }

    private ClientSurvivalCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        fps = client.getFps();
        if (screenSeen && client.screen instanceof PlateScreen screen) screen.onClose();
        if (client.getOverlay() != null) return;
        if (stage==Stage.GENERATING && client.screen instanceof TitleScreen) throw new IllegalStateException("world creation failed");
        if (stage==Stage.TRAILS) { TrailProfile.client(client); return; }
        if (stage == Stage.PLAYING && !profileStarted) {
            String profile=System.getenv("AF_PROFILE");
            if (profile!=null) {
                boolean optimized=profile.equals("optimized");
                var mods=List.of("sodium","lithium","ferritecore","modernfix","immediatelyfast","entityculling");
                for (var id:mods) require(ModList.get().isLoaded(id)==optimized,"unexpected mod state: "+id);
                LogUtils.getLogger().info("AF_PERF {} verified six optimization mods present={}",profile,optimized);
            }
            ModelCheck.run(client);
            require(HealthDisplay.healthLabel(20,20).equals("20 / 20 HP")
                    && HealthDisplay.healthLabel(.05F,24).equals("<0.1 / 24 HP"),"stale HP label");
            var gun=Firearm.Type.SIDEARM.item.get();
            var ammo=new ItemStack(gun);
            require(HealthDisplay.ammo(gun,ammo).equals(gun.status(ammo)),"empty HUD");
            net.minecraft.world.item.component.CustomData.update(net.minecraft.core.component.DataComponents.CUSTOM_DATA,ammo,tag->{
                tag.putString("Ammo",Ballistics.Round.SERVICE_AP.id);
                tag.putInt("Rounds",3);
            });
            require(HealthDisplay.ammo(gun,ammo).equals(gun.status(ammo)) && HealthDisplay.ammo(gun,ammo).contains("AP"),
                    "stale ammunition label");
            LogUtils.getLogger().info("AF_HUD PASS changed health, maximum and loaded ammo");
            require(ModList.get().isLoaded("parcool") && ModList.get().isLoaded("sound_physics_remastered"), "movement and audio providers");
            LogUtils.getLogger().info("AF_OPS PASS ParCool and Sound Physics Remastered loaded");
            require(FieldView.roll(1, 1, 1, 10, true, 0) == 0 && FieldView.roll(1, 1, -1, 10, true, 2) == 2.5F, "camera limits");
            require(ClientSceneProfile.begin(8), "begin frame sample");
            profileStarted = true;
        }
        if (stage == Stage.PLAYING && client.getCameraEntity() instanceof net.minecraft.world.entity.decoration.ArmorStand) droneSeen=true;
        if (stage == Stage.LEAVE) require(ClientSceneProfile.finished(), "incomplete frame sample");
        if (stage == Stage.TITLE && client.screen instanceof TitleScreen title) {
            stage = Stage.GENERATING;
            LogUtils.getLogger().info("AF_CLIENT creating disposable survival world");
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, true,
                    new GameRules(), WorldDataConfiguration.DEFAULT);
            client.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(7211L, false, false),
                    registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
        } else if (stage == Stage.LEAVE || stage == Stage.PASSED) {
            boolean done = stage == Stage.PASSED;
            stage = Stage.REOPEN;
            client.level.disconnect();
            client.disconnect(new TitleScreen());
            if (done) {
                LogUtils.getLogger().info("AF_CLIENT PASS saved and rejoined");
                stage=Stage.TRAILS;
                client.setScreen(new TitleScreen());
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
        if (stage==Stage.TRAILS) { TrailProfile.server(player); return; }
        if (player.tickCount < 100) return;
        if (stage == Stage.GENERATING) {
            prepare(player);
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
            if (elapsed==160) {
                var device=player.getOffhandItem();
                var tag=FieldTerminal.data(device);
                tag.putInt("AFMode",FieldOps.DRONE);
                device.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,net.minecraft.world.item.component.CustomData.of(tag));
                Afterfall.TERMINAL.get().use(level,player,InteractionHand.OFF_HAND);
                require(FieldOps.active(FieldTerminal.data(device),level),"drone deployment");
            }
            if (elapsed==220) {
                require(droneSeen,"client failed to receive aerial view");
                Afterfall.TERMINAL.get().use(level,player,InteractionHand.OFF_HAND);
                require(!FieldOps.active(FieldTerminal.data(player.getOffhandItem()),level),"drone recall");
                LogUtils.getLogger().info("AF_OPS aerial view and recall passed");
            }
            if (elapsed < 120 || elapsed % 20 != 0) return;
            if (elapsed == 120) {
                require(pursuer == null, "no visual pursuit");
                clinic(player);
            }
            int day = 1 + (elapsed - 120) / 20;
            var data = RegionalOutbreak.get(level);
            require(player.isAlive() && data.day() == day, "calendar day " + day);
            require(!OutbreakBroadcasts.deliver(player, data, level.getSeed()), "missing automatic bulletin " + day);
            if (day < 9) {
                // Allow a full broadcast interval at each dawn. This accelerates the calendar only.
                level.setDayTime(24000L * day + 100);
                return;
            }
            require(data.report(level.getSeed(), District.at(bell.getX(), bell.getZ())).stage()
                    == District.Stage.OFFLINE, "district stayed open");
            require(screenSeen,"equipment screen did not render");
            fieldSupply(player);
            var gun=Firearm.Type.CARBINE.item.get();
            var weapon=new ItemStack(gun);
            player.getInventory().setItem(34,new ItemStack(Ballistics.Round.RIFLE_AP.item.get(),7));
            gun.finishUsingItem(weapon,level,player);
            player.getInventory().setItem(35,weapon);
            var runtime = Runtime.getRuntime();
            double rate = (server.getTickCount() - start) * 1e9 / (System.nanoTime() - startedAt);
            LogUtils.getLogger().info("AF_CLIENT day={} fps={} ticksPerSecond={} heapUsedMiB={} water={}",
                    data.day(), fps, rate, (runtime.totalMemory() - runtime.freeMemory()) / 1048576, Hydration.read(player));
            stage = Stage.LEAVE;
        } else if (stage == Stage.LOADING) {
            verify(player);
            stage = Stage.PASSED;
        }
    }

    private static void prepare(ServerPlayer player) {
        var level = player.serverLevel();
        require(Infection.enabled() && RegionalOutbreak.get(level).day() == 1, "Day 1 profile");
        require(player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL, "survival mode");
        level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, level.getServer());
        cache = player.blockPosition().offset(0, 0, 2);
        level.setBlockAndUpdate(cache, Blocks.CHEST.defaultBlockState());
        var chest = (ChestBlockEntity) level.getBlockEntity(cache);
        for (long seed = 1; seed <= 32; seed++) {
            chest.clearContent();
            chest.setLootTable(BuiltInLootTables.VILLAGE_PLAINS_HOUSE, seed);
            chest.unpackLootTable(player);
            if (chest.countItem(Afterfall.BANDAGE.get()) > 0) break;
        }
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            if (chest.getItem(slot).is(Afterfall.BANDAGE.get())) {
                player.setItemInHand(InteractionHand.MAIN_HAND, chest.removeItem(slot, 1));
                break;
            }
        }
        chest.clearContent();
        chest.setChanged();
        require(player.getMainHandItem().is(Afterfall.BANDAGE.get()), "scavenging");
        var zombie = Population.ZOMBIE.get().create(level);
        zombie.moveTo(player.getX(), player.getY(), player.getZ() + 1);
        zombie.setNoAi(true);
        require(level.addFreshEntity(zombie), "zombie spawn");
        Infection.grab(player, zombie, level.getGameTime());
        player.hurt(level.damageSources().mobAttack(zombie), 4);
        zombie.discard();
        require(Wounds.remaining(player) > 0 && Infection.remaining(player) > 0, "exposure");
        Afterfall.BANDAGE.get().finishUsingItem(player.getMainHandItem(), level, player);
        require(Wounds.remaining(player) == 0 && Infection.reserve(player) == 0, "bandage treated infection");
        // Leave the target selector and navigation to the game. Spawn the resident only afterwards.
        pursuer = Population.ZOMBIE.get().create(level);
        pursuer.moveTo(player.getX() + 7, player.getY(), player.getZ());
        pursuer.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        pursuer.setPersistenceRequired();
        require(level.addFreshEntity(pursuer), "pursuer");
        LogUtils.getLogger().info("AF_CLIENT scavenging, bite and bleeding treatment verified");
    }

    private static Survivor resident(ServerPlayer player, double offset) {
        var level = player.serverLevel();
        var person = Population.HUMAN.get().create(level);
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
        staff.setRole(Survivor.MEDIC);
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
        var attacker = Population.ZOMBIE.get().create(level);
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
        var terminal = new ItemStack(Afterfall.TERMINAL.get());
        player.setItemInHand(InteractionHand.OFF_HAND, terminal);
        Afterfall.TERMINAL.get().interactLivingEntity(terminal, player, patient, InteractionHand.OFF_HAND);
        require(patient.squad.belongs(player), "squad recruitment");
        var insert=PlateItem.Rating.COMPOSITE.stack();
        insert.setDamageValue(13);
        ArmorRig.set(player,ArmorZone.RIGHT_LEG,insert);
        ArmorRig.set(patient,ArmorZone.LEFT_SHOULDER,PlateItem.Rating.ADVANCED.stack());
        PlateSync.open(player,player);
        Afterfall.TERMINAL.get().use(level, player, InteractionHand.OFF_HAND);
        require(FieldTerminal.power(FieldTerminal.data(terminal)) == 23, "pulse cost");
        LogUtils.getLogger().info("AF_CLIENT clinic exhausted, witness alerted and both patients treated");
    }

    private static void fieldSupply(ServerPlayer player) {
        var level = player.serverLevel();
        require(EmergencyDispatch.request(player, level, bell, RegionalOutbreak.get(level),
                DistrictService.HOSPITAL, true).equals("empty"), "hospital restocked");
        var input = CraftingInput.of(2, 2, List.of(new ItemStack(Items.SUGAR), new ItemStack(Items.CHARCOAL),
                ItemStack.EMPTY, new ItemStack(Items.PAPER)));
        var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level).orElseThrow().value();
        var reserve = recipe.assemble(input, level.registryAccess());
        require(reserve.is(Afterfall.SUPPRESSANT.get()) && reserve.getCount() == 1, "field dose after closure");
        player.setItemInHand(InteractionHand.MAIN_HAND, reserve);
        LogUtils.getLogger().info("AF_CLIENT nine bulletins, district offline, field reserve crafted");
    }

    private static void verify(ServerPlayer player) {
        var level = player.serverLevel();
        var data = RegionalOutbreak.get(level);
        require(data.readable() && data.day() == 9 && !OutbreakBroadcasts.deliver(player, data, level.getSeed()),
                "saved district and bulletin");
        require(level.getEntity(resident) instanceof Survivor patient && Infection.reserve(patient) > 0
                && Infection.remaining(patient) == Infection.ONSET, "missing resident or lost treatment");
        require(level.getEntity(resident) instanceof Survivor recruit && recruit.squad.belongs(player)
                && recruit.squad.order() == Squad.Order.FOLLOW, "lost squad order");
        require(ArmorRig.get(player,ArmorZone.RIGHT_LEG).getDamageValue()==13
                && level.getEntity(resident) instanceof Survivor armored
                && ArmorRig.get(armored,ArmorZone.LEFT_SHOULDER).is(PlateItem.Rating.ADVANCED.item.get()),
                "armor missing after rejoin");
        var saved=player.getInventory().getItem(35);
        require(hpSeen && saved.getItem() instanceof Firearm gun && gun.read(saved).count()==7
                && gun.read(saved).round()==Ballistics.Round.RIFLE_AP,"numeric health or saved ammo");
        LogUtils.getLogger().info("AF_AMMO PASS health layer replaced and loaded AP magazine restored");
        LogUtils.getLogger().info("AF_ARMOR PASS player wear and squad slots restored");
        require(player.getOffhandItem().is(Afterfall.TERMINAL.get())
                && FieldTerminal.power(FieldTerminal.data(player.getOffhandItem())) == 22, "lost terminal charge");
        LogUtils.getLogger().info("AF_FIELD PASS squad and pulse charge restored");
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
