package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Comparator;
import java.util.Set;
import java.util.HashSet;
import java.nio.file.Files;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** One controlled admission and five persistent husks. Only the initial server can create the cohort. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class SunRejoin {
    private static final String WORLD = "SunRejoin";
    private static final long START = System.nanoTime();
    private static final ChunkPos CELL = new ChunkPos(400, 400);
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_sun_rejoin", Comparator.comparingLong(ChunkPos::toLong));
    private static final Set<UUID> expected = new HashSet<>(), seen = new HashSet<>();
    private enum Phase { TITLE, CREATE, LOAD, SUN, DROP, LEAVE, CLOSED, OPEN, OFF, DONE, FINISH }
    private static volatile Phase phase = Phase.TITLE;
    private static ServerLevel first;
    private static BlockPos site;
    private static UUID id, owner;
    private static Zombie tracked;
    private static int pass, ticks, bright, lastAge, fresh, disk, finalized, removed;
    private static long clock;

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_SUN ERROR " + phase + " " + pass + " " + reason);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        require(System.nanoTime() - START < 480_000_000_000L, "timeout");
        if (mc.getOverlay() != null) return;
        if (phase == Phase.TITLE && mc.screen instanceof TitleScreen title) {
            require(mc.level == null && mc.getSingleplayerServer() == null, "unexpected session");
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
            rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                    rules, WorldDataConfiguration.DEFAULT);
            phase = Phase.CREATE;
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(7227L, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
        } else if (phase == Phase.LEAVE || phase == Phase.DONE) {
            boolean last = phase == Phase.DONE;
            phase = last ? Phase.FINISH : Phase.CLOSED;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            if (last) {
                LogUtils.getLogger().info("AF_SUN PASS admissions={} fresh={} disk={} protected=630", finalized, fresh, disk);
                mc.stop();
            } else mc.setScreen(new TitleScreen());
        } else if (phase == Phase.CLOSED && mc.screen instanceof TitleScreen && mc.getSingleplayerServer() == null) {
            var dir = mc.gameDirectory.toPath().resolve("saves").resolve(WORLD);
            require(Files.isRegularFile(dir.resolve("level.dat")) && Files.isRegularFile(dir.resolve("entities/r.12.12.mca")),
                    "missing region on disk");
            phase = Phase.OPEN;
            mc.createWorldOpenFlows().openWorld(WORLD, () -> require(false, "cancelled"));
        }
    }

    @SubscribeEvent
    public static void spawn(FinalizeSpawnEvent event) {
        if (event.getEntity() instanceof Zombie zombie && zombie.chunkPosition().equals(CELL)) {
            require(pass == 0 && event.getSpawnType() == MobSpawnType.NATURAL
                    && zombie.getUUID().equals(id) && ++finalized == 1, "unexpected finalization");
        }
    }

    @SubscribeEvent
    public static void join(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof Zombie zombie)
                || !zombie.chunkPosition().equals(CELL)) return;
        require(phase == Phase.LOAD && expected.contains(zombie.getUUID()) && seen.add(zombie.getUUID())
                && event.loadedFromDisk() == (pass != 0), "duplicate, replacement or wrong origin");
        if (pass == 0) fresh++;
        else {
            disk++;
            if (id.equals(zombie.getUUID())) {
                require(tracked != zombie && zombie.getType() == EntityType.ZOMBIE
                        && !CityStreet.protect(zombie), "reused object or inherited reference");
                // CityStreet protects one live instance. Rebind only after the loader supplies its original UUID.
                enroll(level, zombie);
            }
        }
    }

    @SubscribeEvent
    public static void left(EntityLeaveLevelEvent event) {
        if (phase == Phase.DROP && event.getLevel() == first && event.getEntity() instanceof Zombie zombie
                && expected.contains(zombie.getUUID())) removed++;
    }

    private static void enroll(ServerLevel level, Zombie zombie) {
        require(CityStreet.candidate(level, level.players().getFirst(), zombie) && CityStreet.protect(zombie),
                "enrollment failed");
        tracked = zombie;
    }

    private static void load(ServerLevel level) {
        seen.clear();
        phase = Phase.LOAD;
        bright = ticks = 0;
        level.getChunkSource().addRegionTicket(TICKET, CELL, 2, CELL);
    }

    private static void create(ServerLevel level) {
        require(level == first && expected.isEmpty() && id == null, "reseed");
        for (int i = -2; i <= 2; i++) {
            var h = EntityType.HUSK.create(level);
            h.moveTo(site.offset(i * 2, 0, 3).getBottomCenter());
            h.setNoAi(true);
            h.setPersistenceRequired();
            require(expected.add(h.getUUID()) && level.addFreshEntity(h), "witness");
        }
        var subject = EntityType.ZOMBIE.create(level);
        subject.moveTo(site.getBottomCenter());
        id = subject.getUUID();
        var cycle = new DaylightAdmission(level, new AABB(site));
        require(expected.add(id) && cycle.available() && level.noCollision(subject) && subject.checkSpawnObstruction(level)
                && cycle.admit(subject) && !cycle.available(), "first admission");
        // Standardize age and equipment only on the fresh arrival. No repair is allowed on either disk load.
        subject.stopRiding();
        subject.setBaby(false);
        subject.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        subject.setPersistenceRequired();
        subject.setCanPickUpLoot(false);
        subject.setHealth(subject.getMaxHealth());
        subject.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        enroll(level, subject);
        LogUtils.getLogger().info("AF_SUN FRESH subject={} witnesses=5", id);
    }

    private static void verify(ServerLevel level) {
        var local = level.getEntitiesOfClass(Zombie.class, new AABB(site).inflate(64, 32, 64), Entity::isAlive);
        var live = new HashSet<UUID>();
        for (var z : local) {
            require(live.add(z.getUUID()) && z.chunkPosition().equals(CELL) && level.canSeeSky(z.blockPosition())
                    && level.getEntity(z.getId()) == z && level.getEntity(z.getUUID()) == z
                    && (z == tracked ? z.getType() == EntityType.ZOMBIE : z.getType() == EntityType.HUSK), "live set");
        }
        require(expected.size() == 6 && live.equals(expected) && seen.equals(expected)
                && level.getEntity(id) == tracked && fresh == 6 && disk == pass * 6 && finalized == 1,
                "population mismatch");
        require(!new DaylightAdmission(level, new AABB(site)).available(), "exposure cap reopened");
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (phase == Phase.TITLE || phase == Phase.CLOSED || phase == Phase.LEAVE
                || phase == Phase.FINISH || phase == Phase.DONE) return;
        var level = event.getServer().overworld();
        if (level.players().isEmpty()) return;
        var player = level.players().getFirst();
        require(level.getSeed() == 7227L && level.players().size() == 1, "unexpected session");
        if (++ticks >= 1200) throw new IllegalStateException("AF_SUN ERROR deadline " + phase + " pass=" + pass
                + " seen=" + seen.size() + " removed=" + removed + " disk=" + disk);
        if (phase == Phase.CREATE || phase == Phase.OPEN) {
            if (player.tickCount < 60 || !player.onGround()) return;
            if (phase == Phase.CREATE) {
                first = level;
                owner = player.getUUID();
                site = new BlockPos(CELL.getMinBlockX() + 8, player.blockPosition().getY(), CELL.getMinBlockZ() + 8);
                level.setDayTime(6000);
            } else {
                require(pass == 1 && first != level && first.getServer() != event.getServer()
                        && player.getUUID().equals(owner) && finalized == 1 && disk == 6, "world replacement");
                pass++;
            }
            require(level.getDayTime() == 6000 && AfterfallConfig.ALPHA1_OUTBREAK.get(), "time or flag");
            load(level);
            return;
        }
        if (phase == Phase.LOAD) {
            if (!level.areEntitiesLoaded(CELL.toLong()) || !level.isPositionEntityTicking(site)) return;
            if (pass == 0) create(level);
            if (seen.size() < 6) return;
            verify(level);
            phase = Phase.SUN;
            ticks = 0;
            return;
        }
        if (phase == Phase.DROP) {
            if (level.hasChunkAt(site) || level.areEntitiesLoaded(CELL.toLong()) || removed != 6
                    || !tracked.isRemoved()) return;
            require(expected.stream().allMatch(u -> level.getEntity(u) == null)
                    && tracked.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK, "hidden only");
            LogUtils.getLogger().info("AF_SUN EMPTY removed={} tracked=false", removed);
            pass++;
            load(level);
            return;
        }
        require(level.getEntity(id) == tracked && tracked.isAlive() && !tracked.isNoAi() && !tracked.isBaby()
                && !tracked.isPassenger() && !tracked.isInvulnerable() && !tracked.fireImmune()
                && tracked.getItemBySlot(EquipmentSlot.HEAD).isEmpty() && tracked.blockPosition().equals(site)
                && level.canSeeSky(site) && level.isDay() && level.getMaxLocalRawBrightness(site) == 15
                && level.getBrightness(LightLayer.BLOCK, site) == 0 && !tracked.isInWaterRainOrBubble()
                && !tracked.isInLava() && !level.getBlockState(site).is(Blocks.FIRE), "exposure changed");
        if (phase == Phase.OFF) {
            require(ticks <= 500 && !CityStreet.protect(tracked), "missing disabled control");
            if (!tracked.isOnFire()) return;
            require(tracked.getRemainingFireTicks() >= 159, "unexpected fire");
            verify(level);
            LogUtils.getLogger().info("AF_SUN OFF delay={} subject={}", ticks, id);
            AfterfallConfig.ALPHA1_OUTBREAK.set(true);
            level.getChunkSource().removeRegionTicket(TICKET, CELL, 2, CELL);
            phase = Phase.DONE;
            return;
        }
        require(!tracked.isOnFire() && tracked.getRemainingFireTicks() <= 0
                && tracked.getHealth() == tracked.getMaxHealth(), "sunlight injury");
        if (!tracked.onGround() && bright == 0 && ticks <= 6) return;
        require(tracked.onGround() && (bright == 0 || tracked.tickCount == lastAge + 1
                && level.getGameTime() == clock + 1), "interrupted exposure");
        lastAge = tracked.tickCount;
        clock = level.getGameTime();
        if (++bright < 210) return;
        verify(level);
        LogUtils.getLogger().info("AF_SUN SAFE pass={} uuid={} fresh={} disk={} open=6 ticks=210",
                pass, id, fresh, disk);
        ticks = 0;
        if (pass == 0) {
            phase = Phase.DROP;
            level.getChunkSource().removeRegionTicket(TICKET, CELL, 2, CELL);
        } else if (pass == 1) {
            // Shutdown saves this loaded cohort. The next opening has no create path.
            phase = Phase.LEAVE;
        } else {
            AfterfallConfig.ALPHA1_OUTBREAK.set(false);
            phase = Phase.OFF;
        }
    }
}
