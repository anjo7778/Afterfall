package dev.afterfall;

import com.mojang.logging.LogUtils;
import dev.afterfall.BellDuty.Answer;
import dev.afterfall.BellDuty.Grant;
import dev.afterfall.GuardDuty.Place;
import dev.afterfall.GuardDuty.Step;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * BellGuardGoal with a soldier that has no post, a made-up authority and a made-up gun. GuardGoal alone has to stay idle. A revocation
 * has to stop it on its way, and also in the very tick before it would take the rounds.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class BellGuardCheck {
    private static final int CAPACITY = 30, LOW = 5, NEEDED = CAPACITY - LOW, STOCK = 64, CALM = 100, LIMIT = 1000;
    private static final BlockPos BELL = new BlockPos(4, 1, 4), DEPOT = new BlockPos(7, 1, 7), START = new BlockPos(1, 1, 1);

    private enum Phase { NO_POST, ON_THE_WAY, REVOKED, RESUMED, AT_DEPOT, REVOKED_THERE, NEW_GRANT, BEGUN_AGAIN, PATROL }

    static {
        GuardWeapon.KNOWN.add(new TestGun());
    }

    /** A crossbow that counts rounds and loads paper after 20 ticks, as in GuardPlayCheck. */
    private static final class TestGun implements GuardWeapon {
        private final Map<Responder, Integer> ticks = new WeakHashMap<>();

        @Override public Optional<Gun> gun(Responder guard) {
            var stack = guard.getMainHandItem();
            return stack.is(Items.CROSSBOW) && data(stack).contains("TestLoaded")
                    ? Optional.of(new Gun("test:9mm", BellGuardCheck.loaded(guard), CAPACITY)) : Optional.empty();
        }

        @Override public String ammo(ItemStack stack) {
            return stack.is(Items.PAPER) ? data(stack).getString("AmmoId") : "";
        }

        @Override public void reload(Responder guard) {
            if (ticks.merge(guard, 1, Integer::sum) < 20) return;
            ticks.remove(guard);
            int moved = Math.min(CAPACITY - BellGuardCheck.loaded(guard), guard.getOffhandItem().getCount());
            guard.getOffhandItem().shrink(moved);
            guard.setItemSlot(EquipmentSlot.MAINHAND, crossbow(BellGuardCheck.loaded(guard) + moved));
        }
    }

    private final GameTestHelper helper;
    private final ServerLevel level;
    private final BlockPos bell;
    private Phase phase = Phase.NO_POST;
    private int since, rounds = STOCK + LOW;
    private Responder guard;
    private BarrelBlockEntity barrel;
    /** What the made-up authority answers. */
    private Grant grant, revoked;
    private BellGuardGoal goal;
    private Vec3 from;
    private List<GuardDepot.Entry> promised;

    private BellGuardCheck(GameTestHelper helper) {
        this.helper = helper;
        level = helper.getLevel();
        bell = helper.absolutePos(BELL);
    }

    @GameTest(template = "dispatch", timeoutTicks = 3400)
    @PrefixGameTestTemplate(false)
    public static void aGrantAloneMovesASoldierWithoutAPost(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        var check = new BellGuardCheck(helper);
        check.build();
        helper.onEachTick(check::tick);
    }

    private void build() {
        // Nothing else runs in this build, so they stay on.
        AfterfallConfig.ALPHA1_OUTBREAK.set(true);
        AfterfallConfig.PERSONNEL.set(true);
        AfterfallConfig.ALPHA5_LOGISTICS.set(true);
        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        helper.setBlock(BELL, Blocks.BELL);
        helper.setBlock(DEPOT, Blocks.BARREL);
        barrel = (BarrelBlockEntity) level.getBlockEntity(helper.absolutePos(DEPOT));
        barrel.setItem(0, rounds(STOCK));
        // Never stationed, so it has no post, like a recruited one.
        guard = helper.spawn(Responder.Role.SOLDIER.type.get(), START);
        guard.setItemSlot(EquipmentSlot.MAINHAND, crossbow(LOW));
        BellDuty.connect((where, resident) -> Optional.ofNullable(grant));
        grant = fresh();
        helper.assertTrue(BellDuty.begin(guard).isPresent() && begin().isEmpty(), "began without a depot");
        grant = null;
        GuardGoal.assign(guard, barrel);
        helper.assertTrue(begin().isEmpty(), "began without a grant");
        from = guard.position();
    }

    private void tick() {
        since++;
        helper.assertTrue(guard.isAlive() && !guard.onDuty() && all() == rounds, "soldier, post or rounds wrong, " + state());
        helper.assertTrue(goal == null || !goal.duty().saved().held(), "held, " + state());
        helper.assertTrue(bell.closerToCenterThan(guard.position(), 8), "left the bell, " + state());
        helper.assertTrue(since < LIMIT, "stuck, " + state());
        switch (phase) {
            case NO_POST -> {
                // The control: a low gun, a full depot and an assignment, but no post.
                still(STOCK);
                if (since < CALM) return;
                log("GuardGoal alone is idle without a post");
                grant = fresh();
                goal = begin().orElse(null);
                helper.assertTrue(goal != null, "refused with a grant");
                next(Phase.ON_THE_WAY);
            }
            case ON_THE_WAY -> {
                if (!walking() || guard.position().distanceTo(from) < 1.5) return;
                helper.assertTrue(!goal.at(Place.DEPOT) && !guard.getNavigation().isDone(), "too late for this check, " + state());
                revoke();
                next(Phase.REVOKED);
            }
            case REVOKED -> {
                still(STOCK);
                if (since < CALM) return;
                log("stopped on the way");
                // The same grant again, as after the founder's return. Nobody begins anew.
                grant = revoked;
                next(Phase.RESUMED);
            }
            case RESUMED -> {
                if (loaded(guard) != CAPACITY || goal.duty().step() != Step.PATROL) return;
                supplied(STOCK - NEEDED);
                log("went on with the same grant");
                use();
                next(Phase.AT_DEPOT);
            }
            case AT_DEPOT -> {
                // The guard has arrived with the last step of this tick. It would collect at the start of the next one.
                if (!walking() || !goal.at(Place.DEPOT)) return;
                revoke();
                next(Phase.REVOKED_THERE);
            }
            case REVOKED_THERE -> {
                still(STOCK - NEEDED);
                if (since < CALM) return;
                log("stopped in front of the depot, nothing taken");
                grant = fresh();
                next(Phase.NEW_GRANT);
            }
            case NEW_GRANT -> {
                still(STOCK - NEEDED);
                if (since < CALM) return;
                log("a new grant does not revive the old stay");
                goal = begin().orElse(null);
                helper.assertTrue(goal != null, "refused with a new grant");
                next(Phase.BEGUN_AGAIN);
            }
            case BEGUN_AGAIN -> {
                if (loaded(guard) != CAPACITY || goal.duty().step() != Step.PATROL) return;
                supplied(STOCK - 2 * NEEDED);
                from = guard.position();
                next(Phase.PATROL);
            }
            case PATROL -> {
                if (guard.position().distanceTo(from) < 3) return;
                helper.assertTrue(barrel.countItem(Items.PAPER) == STOCK - 2 * NEEDED, "supplied twice, " + state());
                refusals();
                log("PASS barrel=" + barrel.countItem(Items.PAPER) + " gun=" + loaded(guard));
                guard.discard();
                helper.succeed();
            }
        }
    }

    /** All in one tick, at the end. */
    private void refusals() {
        helper.assertTrue(goal.canUse(), "not usable before the refusals");
        var zombie = helper.spawnWithNoFreeWill(EntityType.ZOMBIE, START);
        guard.setTarget(zombie);
        helper.assertTrue(!goal.canUse(), "keeps the soldier from its target");
        guard.setTarget(null);
        zombie.discard();
        AfterfallConfig.ALPHA5_LOGISTICS.set(false);
        helper.assertTrue(!goal.canUse(), "runs with the setting off");
        AfterfallConfig.ALPHA5_LOGISTICS.set(true);
        helper.assertTrue(goal.canUse(), "not usable again");
        GuardGoal.attach(guard);
        helper.assertTrue(!goal.canUse(), "runs on after another assignment");
        goal = begin().orElseThrow();
        helper.assertTrue(goal.canUse() && guard.goalSelector.getAvailableGoals().stream()
                .filter(each -> each.getGoal() instanceof BellGuardGoal).count() == 1, "two bell guards in one soldier");
        // Also changes the item in its hand, so the gun is put back for the last line.
        var gun = guard.getMainHandItem().copy();
        guard.station(bell);
        guard.setItemSlot(EquipmentSlot.MAINHAND, gun);
        helper.assertTrue(guard.onDuty() && !goal.canUse() && begin().isEmpty(), "both guards at once with a post");
    }

    private Optional<BellGuardGoal> begin() {
        return BellDuty.begin(guard).flatMap(duty ->
                BellGuardGoal.begin(guard, duty.grant().bell(), () -> BellDuty.check(duty) == Answer.ON_DUTY));
    }

    private Grant fresh() {
        return new Grant(UUID.randomUUID(), new UUID(0, 1), guard.getUUID(), Level.OVERWORLD, bell);
    }

    private void revoke() {
        revoked = grant;
        grant = null;
    }

    private void next(Phase to) {
        phase = to;
        since = 0;
        if (to == Phase.REVOKED || to == Phase.REVOKED_THERE) {
            from = guard.position();
            promised = GuardGoal.ledger(barrel).save();
        }
    }

    private boolean walking() {
        return goal.duty().step() == Step.WALK && guard.getOffhandItem().isEmpty();
    }

    /** From the first tick on. A little sliding is no step. */
    private void still(int stock) {
        helper.assertTrue(guard.getNavigation().isDone() && guard.position().distanceTo(from) < 1, "walks without a grant, " + state());
        helper.assertTrue(barrel.countItem(Items.PAPER) == stock && guard.getOffhandItem().isEmpty() && loaded(guard) == LOW
                && (promised == null || GuardGoal.ledger(barrel).save().equals(promised)), "moved rounds without a grant, " + state());
    }

    private void supplied(int left) {
        var receipts = GuardGoal.ledger(barrel).save();
        helper.assertTrue(barrel.countItem(Items.PAPER) == left && guard.getOffhandItem().isEmpty() && receipts.size() == 1
                && receipts.getFirst().collected() && receipts.getFirst().count() == NEEDED, "wrong supply, " + receipts + ", " + state());
    }

    /** Stands for shots, which no guard fires here. */
    private void use() {
        rounds += LOW - loaded(guard);
        guard.setItemSlot(EquipmentSlot.MAINHAND, crossbow(LOW));
    }

    private int all() {
        int count = barrel.countItem(Items.PAPER) + loaded(guard) + guard.getOffhandItem().getCount();
        for (var item : level.getEntitiesOfClass(ItemEntity.class, new AABB(bell).inflate(12), each -> each.getItem().is(Items.PAPER)))
            count += item.getItem().getCount();
        return count;
    }

    private String state() {
        return phase + " after " + since + ", " + (goal == null ? "no goal" : goal.duty().step()) + " loaded=" + loaded(guard) + " hand="
                + guard.getOffhandItem() + " barrel=" + barrel.countItem(Items.PAPER) + " at " + guard.position();
    }

    private static void log(String text) {
        LogUtils.getLogger().info("AF5 bell guard {}", text);
    }

    private static CompoundTag data(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
    }

    private static int loaded(Responder guard) {
        return data(guard.getMainHandItem()).getInt("TestLoaded");
    }

    private static ItemStack crossbow(int loaded) {
        var data = new CompoundTag();
        data.putInt("TestLoaded", loaded);
        var stack = new ItemStack(Items.CROSSBOW);
        CustomData.set(DataComponents.CUSTOM_DATA, stack, data);
        return stack;
    }

    private static ItemStack rounds(int count) {
        var data = new CompoundTag();
        data.putString("AmmoId", "test:9mm");
        var stack = new ItemStack(Items.PAPER, count);
        CustomData.set(DataComponents.CUSTOM_DATA, stack, data);
        return stack;
    }
}
