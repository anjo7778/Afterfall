package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.resource.index.CommonGunIndex;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import com.tacz.guns.util.time.GunTime;
import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Real TaCZ shots, and what Afterfall's zombies do about them. This class never reports a shot itself. Without Phase 1's
 * bridge both tests have to fail with "no noise reported".
 *
 * <p>NoiseWindow hides a second report of the same shot, so zombies alone cannot show a doubled listener. Therefore the
 * reports that reach ZombieHearing are counted as well as the routes the zombies start.
 *
 * <p>Runs without other GameTests, because it changes a setting and counts every noise in the level. Needs GameTestPace.
 */
@GameTestHolder(Afterfall.MOD_ID)
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class ShotHearingCheck {
    private static final int LOADED = 10;
    /** Ticks after the start. The second pull comes long after the noise window, but within a zombie's 60 tick cooldown. */
    private static final int FIRST = 80, SECOND = FIRST + 30, END = SECOND + 40;
    /** NoiseWindow.WINDOW_TICKS. */
    private static final int WINDOW = 5;
    /** The two tests take turns, because the zombies of one could hear the shots of the other. */
    private static ShotHearingCheck active;

    private final GameTestHelper helper;
    private final FireMode mode;
    private final List<Listener> near = new ArrayList<>();
    /** Has no AI, and so no ears, until a round of the first pull has been reported. Only a later noise can move it. */
    private Listener late;
    private ResourceLocation gun;
    private Player shooter;
    private IGunOperator operator;
    private Reports reports;
    private NoiseWindow previousWindow;
    private boolean previousOutbreak;
    private int tick, before, pulls, client;
    /** Game times of the rounds fired by the current pull. */
    private final List<Long> fired = new ArrayList<>();

    private ShotHearingCheck(GameTestHelper helper, FireMode mode) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        this.helper = helper;
        this.mode = mode;
    }

    @GameTest(template = "hearing", timeoutTicks = 600, skyAccess = true)
    @PrefixGameTestTemplate(false)
    public static void zombiesInvestigateOneSingleShotOnce(GameTestHelper helper) {
        helper.onEachTick(new ShotHearingCheck(helper, FireMode.SEMI)::tick);
    }

    @GameTest(template = "hearing", timeoutTicks = 600, skyAccess = true)
    @PrefixGameTestTemplate(false)
    public static void zombiesInvestigateOneBurstOnce(GameTestHelper helper) {
        helper.onEachTick(new ShotHearingCheck(helper, FireMode.BURST)::tick);
    }

    @SubscribeEvent
    public static void pulled(GunShootEvent event) {
        if (active == null || event.getShooter() != active.shooter) return;
        active.pulls++;
        if (event.getLogicalSide() != LogicalSide.SERVER) active.client++;
    }

    /** Before the bridge, so the late zombie can hear every round after the first. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void roundFired(GunFirePostEvent event) {
        if (active == null || event.getShooter() != active.shooter) return;
        if (event.getLogicalSide() != LogicalSide.SERVER) active.client++;
        if (!active.fired.isEmpty()) active.late.setNoAi(false);
        active.fired.add(active.helper.getLevel().getGameTime());
    }

    private void tick() {
        if (active != null && active != this) return;
        try {
            if (active == null) {
                active = this;
                previousOutbreak = AfterfallConfig.ALPHA1_OUTBREAK.get();
                prepare();
                return;
            }
            tick++;
            if (tick == FIRST) {
                quiet();
                late.setNoAi(true);
                fire();
            } else if (tick == SECOND) {
                check(1);
                late.setNoAi(false);
                fire();
            } else if (tick == END) {
                check(2);
                for (var zombie : near) helper.assertTrue(zombie.distanceTo(shooter) < zombie.start - 2,
                        "a zombie started a route but did not come closer: " + zombie.start + " to " + zombie.distanceTo(shooter));
                close();
                helper.succeed();
            }
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    private void prepare() {
        for (int x = 0; x <= 22; x++) for (int z = 0; z <= 12; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        gun = plainGun();
        shooter = helper.makeMockPlayer(GameType.SURVIVAL);
        shooter.moveTo(helper.absolutePos(new BlockPos(3, 1, 6)).getBottomCenter());
        shooter.setItemInHand(InteractionHand.MAIN_HAND, GunItemBuilder.create().setId(gun).setAmmoCount(LOADED)
                .setAmmoInBarrel(true).setFireMode(mode).build());
        operator = IGunOperator.fromLivingEntity(shooter);
        operator.initialData();
        operator.draw(shooter::getMainHandItem);

        near.add(zombie(4));
        near.add(zombie(8));
        late = zombie(6);
        AfterfallConfig.ALPHA1_OUTBREAK.set(true);
        reports = new Reports();
        previousWindow = windows().put(helper.getLevel(), countingWindow(reports));
    }

    private Listener zombie(int z) {
        var zombie = new Listener(helper.getLevel());
        zombie.moveTo(helper.absolutePos(new BlockPos(13, 1, z)).getBottomCenter());
        zombie.setPersistenceRequired();
        zombie.start = zombie.distanceTo(shooter);
        helper.assertTrue(helper.getLevel().addFreshEntity(zombie), "no zombie");
        return zombie;
    }

    /** Before the first shot. Drawing the gun must not be a noise, and nothing else may have moved the zombies. */
    private void quiet() {
        helper.assertTrue(operator.getCacheProperty() != null, "test player has no gun properties, " + gun);
        helper.assertTrue(reports.heard == 0, "a noise before the first shot, " + gun);
        for (var zombie : all()) {
            helper.assertTrue(zombie.isAlive() && zombie.onGround() && zombie.getTarget() == null, "zombie not ready");
            helper.assertTrue(zombie.ear().routes.isEmpty(), "a zombie moved before the first shot");
        }
    }

    private void fire() {
        fired.clear();
        pulls = 0;
        client = 0;
        reports.heard = 0;
        before = rounds();
        // Straight up, so no hit near the zombies adds a noise. The time is what a client in step with the server would send.
        var result = operator.shoot(() -> -90f, () -> 0f, GunTime.nowMillis() - operator.getDataHolder().baseTimestamp);
        helper.assertTrue(result == ShootResult.SUCCESS, gun + " did not fire: " + result);
    }

    private void check(int pull) {
        int used = before - rounds();
        var state = mode + " " + gun + " pull=" + pull + " triggers=" + pulls + " rounds=" + used + " posts=" + fired.size()
                + " client=" + client + " reports=" + reports.heard + " near=" + near.get(0).ear().routes.size() + ","
                + near.get(1).ear().routes.size() + " late=" + late.ear().routes.size();
        System.out.println("AF5 shot hearing " + state);

        // First the shot itself, so that a gun that did not fire is never mistaken for a missing bridge.
        helper.assertTrue(pulls == 1 && client == 0 && used == fired.size(), "shot not counted once: " + state);
        helper.assertTrue(mode == FireMode.SEMI ? used == 1 : used > 1, "wrong number of rounds: " + state);
        helper.assertTrue(fired.getLast() - fired.getFirst() < WINDOW, "this burst outlasts one noise window: " + state);

        helper.assertTrue(reports.heard > 0, "no noise reported: " + state);
        helper.assertTrue(reports.heard == used, "not one report per round fired: " + state);

        // The near zombies heard the first pull and are still on their way at the second. The late one hears only the second.
        for (var zombie : near)
            helper.assertTrue(zombie.ear().routes.size() == 1, "a near zombie did not react exactly once: " + state);
        helper.assertTrue(late.ear().routes.size() == pull - 1, "wrong reaction of the late zombie: " + state);
        for (var zombie : all()) {
            helper.assertTrue(zombie.isAlive() && zombie.getTarget() == null, "a zombie died or found a target: " + state);
            helper.assertTrue(zombie.ear().routes.stream().allMatch(end -> end.closerThan(shooter.blockPosition(), 2.5)),
                    "a zombie looked in the wrong place: " + zombie.ear().routes + ", " + state);
        }
    }

    private void close() {
        all().forEach(Entity::discard);
        AfterfallConfig.ALPHA1_OUTBREAK.set(previousOutbreak);
        if (reports != null) {
            if (previousWindow == null) windows().remove(helper.getLevel());
            else windows().put(helper.getLevel(), previousWindow);
        }
        active = null;
    }

    private List<Listener> all() {
        var all = new ArrayList<>(near);
        if (late != null) all.add(late);
        return all;
    }

    /** An ordinary zombie to ZombieHearing, but without goals of its own and safe from the sun. */
    private static final class Listener extends Zombie {
        private float start;

        Listener(Level level) { super(EntityType.ZOMBIE, level); }

        @Override protected void registerGoals() {}

        @Override protected boolean isSunSensitive() { return false; }

        @Override protected PathNavigation createNavigation(Level level) { return new Ear(this, level); }

        Ear ear() { return (Ear) getNavigation(); }
    }

    /** The zombie's normal navigation, which also remembers where each new route leads. */
    private static final class Ear extends GroundPathNavigation {
        private final List<BlockPos> routes = new ArrayList<>();

        Ear(Mob mob, Level level) { super(mob, level); }

        @Override
        public boolean moveTo(Path path, double speed) {
            boolean started = super.moveTo(path, speed);
            if (started) routes.add(path.getTarget());
            return started;
        }
    }

    /** NoiseWindow.admit goes through its recent noises once for every report, also for those it then refuses. */
    private static final class Reports extends ArrayDeque<Object> {
        private int heard;

        @Override
        public Iterator<Object> iterator() {
            heard++;
            return super.iterator();
        }
    }

    private static NoiseWindow countingWindow(Reports reports) {
        var window = new NoiseWindow();
        try {
            field(NoiseWindow.class, "recent").set(window, reports);
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException("cannot count the reports", failure);
        }
        return window;
    }

    @SuppressWarnings("unchecked")
    private static Map<ServerLevel, NoiseWindow> windows() {
        try {
            return (Map<ServerLevel, NoiseWindow>) field(ZombieHearing.class, "noises").get(null);
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException("cannot count the reports", failure);
        }
    }

    private static Field field(Class<?> type, String name) {
        try {
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException failure) {
            throw new IllegalStateException("Afterfall's hearing has changed, so this check cannot count its reports", failure);
        }
    }

    private int rounds() {
        var stack = shooter.getMainHandItem();
        var type = (AbstractGunItem) stack.getItem();
        return type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0);
    }

    /** The same choice as in row F2: the first plain magazine-fed gun by name with this mode. */
    private ResourceLocation plainGun() {
        ResourceLocation found = null;
        for (var entry : TimelessAPI.getAllCommonGunIndex()) {
            var id = entry.getKey();
            if (plain(id, entry.getValue()) && (found == null || id.compareTo(found) < 0)) found = id;
        }
        helper.assertTrue(found != null, "no plain gun with mode " + mode);
        return found;
    }

    private boolean plain(ResourceLocation id, CommonGunIndex index) {
        var data = index.getGunData();
        var stack = GunItemBuilder.create().setId(id).build();
        return unscripted(index) && data.getFireModeSet().contains(mode) && data.getChargeData(mode) == null
                && data.getBolt() == Bolt.CLOSED_BOLT && data.getAmmoAmount() >= LOADED
                && stack.getItem() instanceof AbstractGunItem type && !type.useInventoryAmmo(stack);
    }

    /** By name, because the compiler does not see the library class it returns. A failed call fails the test. */
    private static boolean unscripted(Object index) {
        try {
            return index.getClass().getMethod("getScript").invoke(index) == null;
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IllegalStateException("cannot tell whether this gun has a script", failure);
        }
    }
}
