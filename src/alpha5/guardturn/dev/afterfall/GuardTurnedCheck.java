package dev.afterfall;

import dev.afterfall.GuardDuty.Answer;
import dev.afterfall.GuardDuty.Saved;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * An infected guard holds rounds from its depot when it leaves the world in one of three ways. Runs the real infection
 * timer, depot and save data, but a made-up gun: a crossbow that always holds 5 of 30 rounds. Each test runs within one
 * tick, so the guard never acts by itself.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class GuardTurnedCheck {
    private static final int STOCK = 64, COLLECTED = 25;

    static {
        GuardWeapon.KNOWN.add(new GuardWeapon() {
            @Override public Optional<Gun> gun(Responder guard) {
                return guard.getMainHandItem().is(Items.CROSSBOW) ? Optional.of(new Gun("test:9mm", 5, 30)) : Optional.empty();
            }
            @Override public String ammo(ItemStack stack) { return stack.is(Items.PAPER) ? "test:9mm" : ""; }
            @Override public void reload(Responder guard) {}
        });
    }

    private GuardTurnedCheck() {}

    private record Scene(GameTestHelper helper, Responder guard, BarrelBlockEntity barrel, UUID request) {
        <T extends Entity> List<T> near(Class<T> type) {
            return helper.getLevel().getEntitiesOfClass(type, guard.getBoundingBox().inflate(2));
        }

        int dropped() {
            return near(ItemEntity.class).stream().map(ItemEntity::getItem).filter(stack -> stack.is(Items.PAPER))
                    .mapToInt(ItemStack::getCount).sum();
        }

        /** Every round exists once, either in the barrel, on the ground or in the hand. */
        void rounds(int ground, int hand, String when) {
            int stock = barrel.countItem(Items.PAPER);
            int held = guard.getOffhandItem().getCount();
            helper.assertTrue(stock + dropped() + held == STOCK,
                    when + ": " + STOCK + " rounds became " + (stock + dropped() + held));
            helper.assertTrue(dropped() == ground && held == hand, when + ": dropped " + dropped() + ", in the hand " + held);
        }

        /** For a guard that was replaced. Whatever its removed object still holds is lost, so its hand does not count. */
        void recoverable(String when) {
            int left = barrel.countItem(Items.PAPER) + dropped();
            helper.assertTrue(left == STOCK, when + ": " + STOCK + " rounds became " + left);
        }
    }

    /** The fault: turning is no death, so nothing dropped. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aGuardThatTurnsDropsItsRounds(GameTestHelper helper) {
        scene(helper, scene -> {
            Infection.second(scene.guard());
            var zombies = scene.near(Zombie.class);
            helper.assertTrue(scene.guard().isRemoved() && zombies.size() == 1, "did not turn once: " + zombies.size());
            scene.recoverable("turned");
            helper.assertTrue(scene.guard().getOffhandItem().isEmpty(), "the removed guard still holds rounds");
            scene.rounds(COLLECTED, 0, "turned");
            helper.assertTrue(zombies.getFirst().getOffhandItem().isEmpty(), "the zombie has rounds too");
            helper.assertTrue(GuardGoal.ledger(scene.barrel()).save().isEmpty(), "the depot still waits for the guard");
        });
    }

    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aGuardThatDiesDropsItsRoundsOnce(GameTestHelper helper) {
        scene(helper, scene -> {
            scene.guard().hurt(helper.getLevel().damageSources().genericKill(), Float.MAX_VALUE);
            helper.assertTrue(scene.guard().isDeadOrDying(), "survived");
            scene.rounds(COLLECTED, 0, "died");
            helper.assertTrue(GuardGoal.ledger(scene.barrel()).save().isEmpty(), "the depot still waits for the guard");
            scene.guard().discard();
            scene.rounds(COLLECTED, 0, "removed after its death");
        });
    }

    /** An unloading guard keeps its rounds in the save, so dropping them as well would double them. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aGuardThatUnloadsKeepsItsRounds(GameTestHelper helper) {
        scene(helper, scene -> {
            scene.guard().setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            scene.rounds(0, COLLECTED, "unloaded");
            helper.assertTrue(scene.request().equals(GuardGoal.ledger(scene.barrel()).receipt(scene.guard().getUUID())),
                    "the depot forgot the guard");
        });
    }

    /** A guard with 25 collected rounds, once saved and loaded, in the last second of its infection. */
    private static void scene(GameTestHelper helper, Consumer<Scene> check) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        var settings = List.of(AfterfallConfig.ALPHA1_OUTBREAK, AfterfallConfig.PERSONNEL, AfterfallConfig.INFECTION,
                AfterfallConfig.ALPHA5_LOGISTICS);
        var before = settings.stream().map(setting -> setting.get()).toList();
        settings.forEach(setting -> setting.set(true));
        try {
            helper.assertTrue(Infection.enabled(), "another infection mod is loaded");
            var scene = prepare(helper);
            check.accept(scene);
            scene.near(Zombie.class).forEach(Entity::discard);
            scene.near(ItemEntity.class).forEach(Entity::discard);
        } finally {
            for (int i = 0; i < settings.size(); i++) settings.get(i).set(before.get(i));
        }
        helper.succeed();
    }

    private static Scene prepare(GameTestHelper helper) {
        var level = helper.getLevel();
        var depot = new BlockPos(7, 1, 7);
        var bell = new BlockPos(2, 1, 2);
        helper.setBlock(bell, Blocks.BELL);
        helper.setBlock(depot, Blocks.BARREL);
        var barrel = (BarrelBlockEntity) level.getBlockEntity(helper.absolutePos(depot));
        barrel.setItem(0, new ItemStack(Items.PAPER, STOCK));

        var first = Responder.Role.SOLDIER.type.get().create(level);
        first.moveTo(helper.absolutePos(new BlockPos(4, 1, 4)).getBottomCenter());
        first.station(helper.absolutePos(bell));
        first.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.CROSSBOW));
        helper.assertTrue(level.addFreshEntity(first), "no guard");
        var goal = GuardGoal.assign(first, barrel);
        var request = UUID.randomUUID();
        helper.assertTrue(goal.reserve(request, null) == Answer.READY && goal.collect(request, null) == Answer.READY,
                "nothing collected");
        goal.save(new Saved(null, request, false));
        helper.assertTrue(Infection.expose(first, Exposure.BITE, EquipmentSlot.HEAD, 0), "not infected");

        // Real save data. The join event has to bring the assignment back.
        var saved = first.saveWithoutId(new CompoundTag()).copy();
        first.discard();
        var guard = Responder.Role.SOLDIER.type.get().create(level);
        guard.load(saved);
        helper.assertTrue(level.addFreshEntity(guard) && guard.getUUID().equals(first.getUUID()), "guard not restored");
        var goals = guard.goalSelector.getAvailableGoals().stream().map(wrapped -> wrapped.getGoal())
                .filter(GuardGoal.class::isInstance).map(GuardGoal.class::cast).toList();
        helper.assertTrue(goals.size() == 1 && goals.getFirst().duty().saved().equals(new Saved(null, request, false))
                && guard.assignedTo(helper.absolutePos(bell)), "assignment or post not restored");

        for (int i = 1; i < Infection.ONSET; i++) Infection.second(guard);
        helper.assertTrue(guard.isAlive() && Infection.remaining(guard) == 1, "wrong infection time");
        var scene = new Scene(helper, guard, barrel, request);
        scene.rounds(0, COLLECTED, "before");
        return scene;
    }
}
