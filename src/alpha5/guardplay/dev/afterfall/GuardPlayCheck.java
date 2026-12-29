package dev.afterfall;

import com.mojang.logging.LogUtils;
import dev.afterfall.GuardDuty.Saved;
import dev.afterfall.GuardDuty.Step;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The guard's errand among the things that happen in ordinary play. The soldier is not made by the check: a villager knows the bell, and
 * Afterfall sends its own team. Then the bell goes missing, the barrel is broken and put back, a player takes rounds out of it, and at
 * last the district closes, each time while the soldier is on its way.
 *
 * <p>Three things are still the check's and not play: the assignment without the command's permission, the gun in the soldier's hand and
 * its use, by a lower number. The gun is made up as in GuardGameTest, so nothing here shows how TaCZ behaves.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class GuardPlayCheck {
    private static final int CAPACITY = 30, LOW = 5, STOCK = 64;
    /** Ticks in which nothing may happen, and until something has to. The guard waits 600 after a failed errand. */
    private static final int CALM = 100, LIMIT = GuardDuty.RETRY + 400;
    private static final BlockPos BELL = new BlockPos(4, 1, 4), DEPOT = new BlockPos(7, 1, 7), LOCAL = new BlockPos(1, 1, 7);

    private enum Phase { TEAM, UNARMED, BELL_GONE, BELL_BACK, BROKEN, REPLACED, PLAYER, PARTIAL, CLOSING, CLOSED }

    static {
        GuardWeapon.KNOWN.add(new TestGun());
    }

    /** A crossbow that counts rounds and loads paper after 20 ticks. */
    private static final class TestGun implements GuardWeapon {
        private final Map<Responder, Integer> ticks = new WeakHashMap<>();

        @Override public Optional<Gun> gun(Responder guard) {
            var stack = guard.getMainHandItem();
            return stack.is(Items.CROSSBOW) && data(stack).contains("TestLoaded")
                    ? Optional.of(new Gun("test:9mm", loaded(guard), CAPACITY)) : Optional.empty();
        }

        @Override public String ammo(ItemStack stack) {
            return stack.is(Items.PAPER) ? data(stack).getString("AmmoId") : "";
        }

        @Override public void reload(Responder guard) {
            if (ticks.merge(guard, 1, Integer::sum) < 20) return;
            ticks.remove(guard);
            int moved = Math.min(CAPACITY - loaded(guard), guard.getOffhandItem().getCount());
            guard.getOffhandItem().shrink(moved);
            guard.setItemSlot(EquipmentSlot.MAINHAND, crossbow(loaded(guard) + moved));
        }
    }

    private final GameTestHelper helper;
    private final ServerLevel level;
    private Phase phase = Phase.TEAM;
    /** Ticks in this phase, all rounds there have to be, and how many the player has put back. */
    private int since, rounds, back;
    private Responder guard;
    private GuardGoal goal;
    private ServerPlayer player;

    private GuardPlayCheck(GameTestHelper helper) {
        this.helper = helper;
        level = helper.getLevel();
    }

    @GameTest(template = "dispatch", timeoutTicks = 3400)
    @PrefixGameTestTemplate(false)
    public static void aDeployedSoldierIsSuppliedInOrdinaryPlay(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        var check = new GuardPlayCheck(helper);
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
        barrel().setItem(0, rounds(10));
        barrel().setItem(1, rounds(STOCK - 10));
        rounds = STOCK;
        // What a villager of a village remembers by itself. Afterfall looks for it in the villager's first tick.
        var local = helper.spawnWithNoFreeWill(EntityType.VILLAGER, LOCAL);
        local.getBrain().setMemory(MemoryModuleType.MEETING_POINT, GlobalPos.of(level.dimension(), helper.absolutePos(BELL)));
    }

    private void tick() {
        since++;
        if (guard != null) {
            helper.assertTrue(guard.isAlive(), "the soldier is gone, " + phase);
            int now = all();
            helper.assertTrue(now == rounds, rounds + " rounds became " + now + ", " + state());
            helper.assertTrue(!goal.duty().saved().held(), "held, " + state());
        }
        helper.assertTrue(since < LIMIT, "stuck, " + state());
        switch (phase) {
            case TEAM -> {
                var team = level.getEntitiesOfClass(Responder.class, area());
                if (team.isEmpty()) return;
                helper.assertTrue(team.size() == 4, "a team of " + team.size());
                guard = team.stream().filter(each -> each.role == Responder.Role.SOLDIER).findFirst().orElseThrow();
                helper.assertTrue(guard.onDuty() && guard.getMainHandItem().is(Items.IRON_SWORD) && guard.getOffhandItem().isEmpty(),
                        "another soldier than expected");
                helper.assertTrue(GuardTrial.assign(level, helper.absolutePos(DEPOT)), "nobody to assign");
                goal = (GuardGoal) guard.goalSelector.getAvailableGoals().stream().map(each -> each.getGoal())
                        .filter(each -> each instanceof GuardGoal).findFirst().orElseThrow();
                log("team=4 soldier=iron_sword assigned=true");
                next(Phase.UNARMED);
            }
            case UNARMED -> {
                if (since < CALM) return;
                // As the soldier really comes. It only patrols.
                helper.assertTrue(step() == Step.PATROL && goal.duty().saved().equals(Saved.NEW) && stock() == STOCK, "asked without a gun");
                use();
                next(Phase.BELL_GONE);
            }
            case BELL_GONE -> {
                if (!onTheWay()) return;
                helper.setBlock(BELL, Blocks.AIR);
                next(Phase.BELL_BACK);
            }
            case BELL_BACK -> {
                nothingMoved(STOCK);
                helper.assertTrue(step() == Step.WALK, "went on without a bell");
                if (since < CALM) return;
                log("bell gone, nothing moved for {} ticks", since);
                // Back on duty, and in the same moment the barrel is broken. Its rounds lie on the ground.
                helper.setBlock(BELL, Blocks.BELL);
                level.destroyBlock(helper.absolutePos(DEPOT), true);
                next(Phase.BROKEN);
            }
            case BROKEN -> {
                helper.assertTrue(guard.getOffhandItem().isEmpty() && loaded(guard) == LOW, "rounds without a barrel");
                if (since < CALM || step() != Step.PATROL) return;
                helper.assertTrue(goal.duty().saved().request() != null, "never asked");
                int lying = 0;
                for (var item : lying()) {
                    lying += item.getItem().getCount();
                    item.discard();
                }
                helper.setBlock(DEPOT, Blocks.BARREL);
                barrel().setItem(0, rounds(10));
                barrel().setItem(1, rounds(lying - 10));
                log("barrel broken, {} rounds put into a new one", lying);
                next(Phase.REPLACED);
            }
            case REPLACED -> {
                if (loaded(guard) != CAPACITY || step() != Step.PATROL) return;
                supplied(CAPACITY - LOW, STOCK - CAPACITY + LOW);
                log("supplied from the new barrel after {} ticks", since);
                use();
                next(Phase.PLAYER);
            }
            case PLAYER -> {
                if (!onTheWay()) return;
                int before = stock();
                takeHalf();
                helper.assertTrue(stock() > 0 && stock() < CAPACITY - LOW, "too much left for this check, " + stock() + " of " + before);
                log("player took {} of {}", before - stock(), before);
                next(Phase.PARTIAL);
            }
            case PARTIAL -> {
                if (stock() > 0 || !guard.getOffhandItem().isEmpty() || step() != Step.PATROL) return;
                int got = loaded(guard) - LOW;
                helper.assertTrue(got > 0 && got < CAPACITY - LOW, "got " + got);
                supplied(got, 0);
                // Calm again, so that a second withdrawal for the same shortage would show.
                if (since < 2 * CALM) return;
                log("supplied with the {} left", got);
                back = player.getInventory().clearOrCountMatchingItems(each -> each.is(Items.PAPER), -1, player.inventoryMenu.getCraftSlots());
                barrel().setItem(0, rounds(back));
                use();
                next(Phase.CLOSING);
            }
            case CLOSING -> {
                if (!onTheWay()) return;
                // Morning of the tenth day. By then every district is closed, with or without losses.
                level.setDayTime(9 * 24_000L + 1_000);
                next(Phase.CLOSED);
            }
            case CLOSED -> {
                nothingMoved(back);
                if (since < CALM) return;
                var stage = RegionalOutbreak.get(level).report(level.getSeed(), guard.district()).stage();
                helper.assertTrue(stage == District.Stage.OFFLINE && !guard.onDuty() && step() == Step.WALK,
                        "not closed as expected, " + stage + ", " + state());
                log("PASS deployed, bell, barrel, player, closed. rounds={} barrel={} gun={}", rounds, stock(), loaded(guard));
                level.getEntitiesOfClass(Responder.class, area()).forEach(Responder::discard);
                player.discard();
                helper.succeed();
            }
        }
    }

    private void next(Phase to) {
        phase = to;
        since = 0;
    }

    private Step step() {
        return goal.duty().step();
    }

    /** The guard ticks before the check, and it never collects in the tick in which it sets out. */
    private boolean onTheWay() {
        return step() == Step.WALK && guard.getOffhandItem().isEmpty();
    }

    private void nothingMoved(int stock) {
        helper.assertTrue(stock() == stock && guard.getOffhandItem().isEmpty() && loaded(guard) == LOW, "moved while off duty, " + state());
    }

    private void supplied(int count, int left) {
        var receipts = GuardGoal.ledger(barrel()).save();
        helper.assertTrue(stock() == left && guard.getOffhandItem().isEmpty() && receipts.size() == 1 && receipts.getFirst().collected()
                && receipts.getFirst().count() == count && receipts.getFirst().guard().equals(guard.getUUID()),
                "wrong supply, " + receipts + ", " + state());
    }

    /** Stands for shots, which no guard fires by itself. The rounds that go are no longer expected. */
    private void use() {
        rounds += LOW - loaded(guard);
        guard.setItemSlot(EquipmentSlot.MAINHAND, crossbow(LOW));
    }

    /** Through the barrel's own screen: a right-click on the first stack takes half of it, and closing puts that away. */
    @SuppressWarnings("removal")
    private void takeHalf() {
        player = helper.makeMockServerPlayerInLevel();
        player.getInventory().clearContent();
        player.moveTo(helper.absolutePos(DEPOT.offset(-1, 0, 1)).getBottomCenter());
        helper.assertTrue(player.openMenu(barrel()).isPresent(), "the barrel did not open");
        for (int slot = 0; slot < barrel().getContainerSize(); slot++) {
            if (barrel().getItem(slot).isEmpty()) continue;
            player.containerMenu.clicked(slot, 1, ClickType.PICKUP, player);
            break;
        }
        player.closeContainer();
    }

    private BarrelBlockEntity barrel() {
        return level.getBlockEntity(helper.absolutePos(DEPOT)) instanceof BarrelBlockEntity barrel ? barrel : null;
    }

    private AABB area() {
        return new AABB(helper.absolutePos(BELL)).inflate(12);
    }

    private Iterable<ItemEntity> lying() {
        return level.getEntitiesOfClass(ItemEntity.class, area(), each -> each.getItem().is(Items.PAPER));
    }

    private int stock() {
        int count = 0;
        var barrel = barrel();
        if (barrel != null) for (int slot = 0; slot < barrel.getContainerSize(); slot++) count += barrel.getItem(slot).getCount();
        return count;
    }

    private int all() {
        int count = stock() + loaded(guard) + guard.getOffhandItem().getCount();
        for (var item : lying()) count += item.getItem().getCount();
        return player == null ? count : count + player.getInventory().countItem(Items.PAPER);
    }

    private String state() {
        return guard == null ? phase + " without a team" : phase + " after " + since + ", " + step() + " loaded=" + loaded(guard) + " hand="
                + guard.getOffhandItem() + " barrel=" + stock() + " duty=" + guard.onDuty() + " at " + guard.position();
    }

    private static void log(String text, Object... with) {
        LogUtils.getLogger().info("AF5 guard play " + text, with);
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
