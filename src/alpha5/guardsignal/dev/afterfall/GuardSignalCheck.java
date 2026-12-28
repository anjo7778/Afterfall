package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.util.time.GunTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.goal.MoveThroughVillageGoal;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.event.VanillaGameEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * One real TaCZ round fired by a soldier in single-player, next to Zombie Awareness. Records which signals the shot itself
 * sends and what the zombies then do. It sends no sound, game event or marker, and reports nothing to ZombieHearing.
 *
 * <p>The run fails if the shot was not fired and paid for once, or if the scene was not quiet before. A provider that does
 * not react is a finding and does not fail the run, see the line "finding=".
 *
 * <p>Only for a hosted runner. It creates its own world in a new folder and uses no keys or mouse.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardSignalCheck {
    private static final String WORLD = "guard-signal-" + UUID.randomUUID();
    private static final String PROVIDER = "zombieawareness";
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final int LOADED = 10, ZOMBIES = 4;
    /** Ticks. LISTEN is as long as in the chest comparison. The last one counts ticks of the client. */
    private static final int SETTLE = 40, QUIET = 100, SHOT = 40, AT_LEAST = 200, LISTEN = 500, CLIENT = 20 * 60 * 8;
    /** A signal belongs to the shot if it comes this soon after it and this close to the guard. */
    private static final int PROMPT = 5, NEAR = 8;
    private static final int REACHED = 5;

    private enum Stage { TITLE, GENERATING, DRAWING, SETTLING, QUIET, LISTENING, QUIT, CLOSED }

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int guardId = -1;
    private static volatile UUID shooter;
    private static volatile boolean shown;
    /** TaCZ's events for this guard. In single-player both sides send them in the same JVM. */
    private static final AtomicInteger pulls = new AtomicInteger(), fires = new AtomicInteger(), posts = new AtomicInteger(),
            clientPulls = new AtomicInteger(), clientFires = new AtomicInteger(), clientPosts = new AtomicInteger();
    /** Guarded by itself. */
    private static final Map<String, Integer> clientSounds = new TreeMap<>();

    // Client thread
    private static int clientTicks;

    // Server thread
    private static final class Seen {
        private int count, first;
        private boolean prompt;
    }

    private static final class Watched {
        private final Zombie zombie;
        private double start;
        private boolean reached, target;

        Watched(Zombie zombie) { this.zombie = zombie; }
    }

    private static final Map<String, Seen> signals = new LinkedHashMap<>();
    private static final List<Watched> zombies = new ArrayList<>();
    private static Responder guard;
    private static Vec3 guardAt;
    private static int waited, before, events, sounds, markers;
    private static long drawn;

    private GuardSignalCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (stage == Stage.CLOSED) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        if (stage == Stage.TITLE && mc.screen instanceof TitleScreen title) create(mc, title);
        // TaCZ may send its sound only to clients that know the shooter.
        if (stage == Stage.DRAWING && mc.level != null && mc.level.getEntity(guardId) instanceof Responder) shown = true;
        if (stage == Stage.QUIT) {
            stage = Stage.CLOSED;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            LogUtils.getLogger().info("AF5 signal PASS measured, world closed");
            mc.stop();
        }
    }

    private static void create(Minecraft mc, TitleScreen title) {
        stage = Stage.GENERATING;
        var rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
        rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
        rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
        // The owner only watches, as in the chest comparison.
        var settings = new LevelSettings(WORLD, GameType.CREATIVE, false, Difficulty.NORMAL, false,
                rules, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(5L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                        .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer()) return;
        var now = stage;
        if (now == Stage.TITLE || now == Stage.QUIT || now == Stage.CLOSED) return;
        var players = server.getPlayerList().getPlayers();
        if (now == Stage.GENERATING) {
            if (!players.isEmpty() && players.getFirst().tickCount >= 100) build(players.getFirst());
            return;
        }
        waited++;
        // Zombies that arrive may push the guard, so its place only matters up to the shot.
        require(players.size() == 1 && guard.isAlive()
                && (now == Stage.LISTENING || guard.position().distanceTo(guardAt) < 0.5), "the scene changed");
        switch (now) {
            case DRAWING -> {
                require(waited < 2400, "the client never saw the guard");
                // TaCZ measures the draw in real time, and a slow runner makes up for lost ticks.
                if (shown && waited >= 100 && System.nanoTime() - drawn > TimeUnit.SECONDS.toNanos(8)) placeZombies();
            }
            case SETTLING -> {
                if (waited < SETTLE) return;
                for (var watched : zombies) {
                    require(watched.zombie.onGround(), "a zombie has not landed");
                    watched.start = distance(watched);
                }
                begin(Stage.QUIET);
            }
            case QUIET -> {
                for (var watched : zombies)
                    require(watched.zombie.isAlive() && watched.zombie.getTarget() == null
                            && Math.abs(distance(watched) - watched.start) < 1, "not quiet, a zombie moved or found a target");
                require(markers == 0, "not quiet, " + PROVIDER + " already placed a marker");
                if (waited < QUIET) return;
                print("quiet");
                fire();
            }
            case LISTENING -> listen();
            default -> { }
        }
    }

    private static void build(ServerPlayer player) {
        var server = player.server;
        require(server.isSingleplayer() && !server.isPublished() && player.isCreative(), "not a closed single-player world");
        var mods = ModList.get();
        require(mods.isLoaded(PROVIDER), PROVIDER + " is missing");
        for (var id : List.of("pointblank", "taczmagazines", "mts"))
            require(!mods.isLoaded(id), id + " does not belong in this check");
        LogUtils.getLogger().info("AF5 signal mods {}", mods.getMods().stream()
                .map(mod -> mod.getModId() + "=" + mod.getVersion()).toList());

        var level = player.serverLevel();
        level.setDayTime(18000);
        var post = player.blockPosition().east(4);
        // Opaque, four blocks high, halfway between the guard and the zombies.
        for (int z = -7; z <= 7; z++) for (int y = 0; y < 4; y++)
            level.setBlockAndUpdate(post.offset(8, y, z), Blocks.STONE.defaultBlockState());

        guard = Responder.Role.SOLDIER.type.get().create(level);
        guard.moveTo(post.getBottomCenter());
        guardAt = guard.position();
        // Without a post it stays here and looks for no enemies. Vanilla zombies do not target an invulnerable mob, so only
        // the provider can bring them.
        guard.setInvulnerable(true);
        guard.setItemSlot(EquipmentSlot.MAINHAND, GunItemBuilder.create().setId(GUN).setAmmoCount(LOADED)
                .setAmmoInBarrel(true).setFireMode(FireMode.SEMI).build());
        require(level.addFreshEntity(guard), "no guard");
        guardId = guard.getId();
        shooter = guard.getUUID();
        var operator = IGunOperator.fromLivingEntity(guard);
        operator.initialData();
        operator.draw(guard::getMainHandItem);
        drawn = System.nanoTime();
        next(Stage.DRAWING);
    }

    private static void placeZombies() {
        var level = level();
        for (int i = 0; i < ZOMBIES; i++) {
            var zombie = EntityType.ZOMBIE.create(level);
            zombie.moveTo(BlockPos.containing(guardAt).offset(16, 0, 2 * i - 3).getBottomCenter());
            zombie.setPersistenceRequired();
            zombie.setSilent(true);
            require(level.addFreshEntity(zombie), "no zombie");
            zombie.goalSelector.removeAllGoals(goal -> goal instanceof RandomStrollGoal || goal instanceof MoveThroughVillageGoal);
            require(!zombie.hasLineOfSight(guard), "a zombie sees the guard");
            zombies.add(new Watched(zombie));
        }
        next(Stage.SETTLING);
    }

    /** TaCZ's own call, as in row F2. Nothing else is told about the shot. */
    private static void fire() {
        var operator = IGunOperator.fromLivingEntity(guard);
        require(operator.getCacheProperty() != null, "the guard has no gun properties");
        require(operator.needCheckAmmo() && operator.consumesAmmoOrNot(), "TaCZ would let this guard shoot for free");
        require(pulls.get() + fires.get() + posts.get() == 0, "shot too early");
        before = rounds();
        require(before == LOADED + 1, "wrong number of rounds, " + before);
        begin(Stage.LISTENING);
        // Straight up, away from the wall and the zombies.
        var result = operator.shoot(() -> -90f, () -> 0f, GunTime.nowMillis() - operator.getDataHolder().baseTimestamp);
        require(result == ShootResult.SUCCESS, "did not fire, " + result);
    }

    private static void listen() {
        for (var watched : zombies) {
            require(watched.zombie.isAlive(), "a zombie died");
            watched.reached |= distance(watched) <= REACHED;
            watched.target |= watched.zombie.getTarget() != null;
        }
        int paid = before - rounds();
        if (waited == SHOT) {
            LogUtils.getLogger().info("AF5 signal shot gun={} pulls={} fires={} posts={} paid={}", GUN,
                    pulls, fires, posts, paid);
            require(pulls.get() == 1 && fires.get() == 1 && posts.get() == 1 && paid == 1, "not one paid shot");
        }
        long reached = zombies.stream().filter(watched -> watched.reached).count();
        if (waited < AT_LEAST || waited < LISTEN && reached < ZOMBIES) return;

        require(pulls.get() == 1 && fires.get() == 1 && posts.get() == 1 && paid == 1, "a second shot");
        require(!fallback(), "Afterfall's own hearing was told as well");
        print("shot");
        synchronized (clientSounds) {
            clientSounds.forEach((sound, count) -> LogUtils.getLogger().info("AF5 signal client sound={} count={}", sound, count));
            LogUtils.getLogger().info("AF5 signal native events={} sounds={} clientSounds={} clientPulls={} clientFires={} clientPosts={}",
                    events, sounds, clientSounds.values().stream().mapToInt(Integer::intValue).sum(),
                    clientPulls, clientFires, clientPosts);
        }
        LogUtils.getLogger().info("AF5 signal provider markers={} reached={} targets={} fallback=0 after={} finding={}", markers, reached,
                zombies.stream().filter(watched -> watched.target).count(), waited,
                markers > 0 && reached == ZOMBIES ? "heard" : markers == 0 && reached == 0 ? "absent" : "mixed");
        next(Stage.QUIT);
    }

    // Observers. They only write down what others send.

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void gameEvent(VanillaGameEvent event) {
        var name = event.getVanillaEvent().unwrapKey().map(key -> key.location().toString()).orElse("unnamed");
        if (note(event.getLevel(), "event " + name + " cause=" + type(event.getCause()), event.getEventPosition())) events++;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void entitySound(PlayLevelSoundEvent.AtEntity event) {
        if (note(event.getLevel(), "sound " + sound(event) + " entity=" + type(event.getEntity()), event.getEntity().position()))
            sounds++;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void placedSound(PlayLevelSoundEvent.AtPosition event) {
        if (note(event.getLevel(), "sound " + sound(event) + " position", event.getPosition())) sounds++;
    }

    /** Every new entity, so that a marker with an unexpected name is seen too. */
    @SubscribeEvent
    public static void joined(EntityJoinLevelEvent event) {
        if (!recording(event.getLevel())) return;
        var type = BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType());
        if (type.getNamespace().equals(PROVIDER)) markers++;
        note(event.getLevel(), "entity " + type, event.getEntity().position());
    }

    @SubscribeEvent
    public static void clientSound(PlaySoundEvent event) {
        if (stage != Stage.LISTENING) return;
        synchronized (clientSounds) {
            clientSounds.merge(event.getOriginalSound().getLocation().toString(), 1, Integer::sum);
        }
    }

    @SubscribeEvent
    public static void pulled(GunShootEvent event) {
        if (event.getShooter().getUUID().equals(shooter)) count(event.getLogicalSide(), pulls, clientPulls);
    }

    @SubscribeEvent
    public static void fired(GunFireEvent event) {
        if (event.getShooter().getUUID().equals(shooter)) count(event.getLogicalSide(), fires, clientFires);
    }

    @SubscribeEvent
    public static void posted(GunFirePostEvent event) {
        if (event.getShooter().getUUID().equals(shooter)) count(event.getLogicalSide(), posts, clientPosts);
    }

    private static void count(LogicalSide side, AtomicInteger server, AtomicInteger client) {
        (side == LogicalSide.SERVER ? server : client).incrementAndGet();
    }

    private static boolean recording(Level level) {
        return level instanceof ServerLevel server && server.getServer().isSameThread()
                && (stage == Stage.QUIET || stage == Stage.LISTENING);
    }

    /** Whether this signal belongs to the shot. */
    private static boolean note(Level level, String what, Vec3 at) {
        if (!recording(level)) return false;
        boolean near = at.distanceTo(guardAt) <= NEAR;
        var seen = signals.computeIfAbsent(what + (near ? " near" : " far"), ignored -> new Seen());
        if (seen.count++ == 0) seen.first = waited;
        boolean prompt = stage == Stage.LISTENING && near && waited <= PROMPT;
        seen.prompt |= prompt;
        return prompt;
    }

    private static void print(String window) {
        signals.forEach((what, seen) -> LogUtils.getLogger().info("AF5 signal window={} {} count={} first={} withShot={}",
                window, what, seen.count, seen.first, seen.prompt));
        LogUtils.getLogger().info("AF5 signal window={} kinds={}", window, signals.size());
    }

    private static String sound(PlayLevelSoundEvent event) {
        return event.getSound() == null ? "none" : event.getSound().value().getLocation().toString();
    }

    private static String type(Entity entity) {
        return entity == null ? "none" : BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
    }

    /** ZombieHearing.investigate creates this entry on the first report, whether or not a zombie then moves. */
    private static boolean fallback() {
        try {
            var noises = ZombieHearing.class.getDeclaredField("noises");
            noises.setAccessible(true);
            return ((Map<?, ?>) noises.get(null)).containsKey(level());
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Afterfall's hearing has changed, so this check cannot see its reports", failure);
        }
    }

    private static void begin(Stage to) {
        signals.clear();
        events = sounds = markers = 0;
        next(to);
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 signal stage={} after={}", to, waited);
        waited = 0;
        stage = to;
    }

    private static double distance(Watched watched) {
        return watched.zombie.position().distanceTo(guardAt);
    }

    private static ServerLevel level() {
        return (ServerLevel) guard.level();
    }

    /** Magazine and chamber. */
    private static int rounds() {
        var stack = guard.getMainHandItem();
        var type = (AbstractGunItem) stack.getItem();
        return type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 signal at " + stage + " after " + waited + ": " + reason);
    }
}
