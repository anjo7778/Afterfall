package dev.afterfall;

import dev.afterfall.GuardDuty.Answer;
import dev.afterfall.GuardDuty.Saved;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Something else removes a living guard in the last second of its infection and brings it back from its data, like a mod
 * that lets a player pick up and put down a mob. The mod is imitated here. Made-up gun: a bow that always holds 5 of 30
 * rounds. Each test runs within one tick.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class GuardDiscardCheck {
    private static final int STOCK = 64, COLLECTED = 25;

    static {
        GuardWeapon.KNOWN.add(new GuardWeapon() {
            @Override public Optional<Gun> gun(Responder guard) {
                return guard.getMainHandItem().is(Items.BOW) ? Optional.of(new Gun("test:flint", 5, 30)) : Optional.empty();
            }
            @Override public String ammo(ItemStack stack) { return stack.is(Items.FLINT) ? "test:flint" : ""; }
            @Override public void reload(Responder guard) {}
        });
    }

    private GuardDiscardCheck() {}

    private record Post(Responder guard, UUID request) {}

    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aGuardPickedUpKeepsItsRounds(GameTestHelper helper) {
        run(helper, () -> {
            var barrel = depot(helper);
            var post = guard(helper, new BlockPos(4, 1, 4), barrel);
            pickedUp(helper, barrel, post, 0);
        });
    }

    /** One guard turns, another is picked up in the same tick. Only the first may drop its rounds. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aTurningGuardDoesNotAffectAnother(GameTestHelper helper) {
        run(helper, () -> {
            var barrel = depot(helper);
            var other = guard(helper, new BlockPos(6, 1, 2), barrel);
            var turned = guard(helper, new BlockPos(2, 1, 6), barrel);
            Infection.second(turned.guard());
            helper.assertTrue(turned.guard().isRemoved() && near(helper, Zombie.class).size() == 1, "did not turn once");
            helper.assertTrue(GuardGoal.ledger(barrel).receipt(turned.guard().getUUID()) == null, "turned guard not forgotten");
            pickedUp(helper, barrel, other, COLLECTED);
        });
    }

    /** @param ground rounds that another guard has dropped before */
    private static void pickedUp(GameTestHelper helper, BarrelBlockEntity barrel, Post post, int ground) {
        var id = post.guard().getUUID();
        var data = post.guard().saveWithoutId(new CompoundTag()).copy();
        post.guard().discard();
        helper.assertTrue(post.guard().isRemoved(), "not picked up");
        var back = restore(helper, data);

        int dropped = near(helper, ItemEntity.class).stream().map(ItemEntity::getItem).filter(stack -> stack.is(Items.FLINT))
                .mapToInt(ItemStack::getCount).sum();
        int held = back.getOffhandItem().getCount();
        int total = barrel.countItem(Items.FLINT) + dropped + held;
        helper.assertTrue(total == STOCK, "put down: " + STOCK + " rounds became " + total);
        helper.assertTrue(dropped == ground && held == COLLECTED, "dropped " + dropped + ", in the hand " + held);
        helper.assertTrue(back.getUUID().equals(id) && Infection.remaining(back) == 1, "another guard came back");
        helper.assertTrue(post.request().equals(GuardGoal.ledger(barrel).receipt(id)), "the depot forgot a living guard");

        // Without its receipt the depot would hold this guard until someone assigns it again.
        back.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        var answer = GuardGoal.attach(back).reserve(UUID.randomUUID(), post.request());
        helper.assertTrue(answer == Answer.READY, "the depot answers " + answer);
        back.discard();
    }

    private static void run(GameTestHelper helper, Runnable check) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        var settings = List.of(AfterfallConfig.ALPHA1_OUTBREAK, AfterfallConfig.PERSONNEL, AfterfallConfig.INFECTION,
                AfterfallConfig.ALPHA5_LOGISTICS);
        var before = settings.stream().map(setting -> setting.get()).toList();
        settings.forEach(setting -> setting.set(true));
        try {
            helper.assertTrue(Infection.enabled(), "another infection mod is loaded");
            check.run();
            near(helper, Zombie.class).forEach(Entity::discard);
            near(helper, ItemEntity.class).forEach(Entity::discard);
        } finally {
            for (int i = 0; i < settings.size(); i++) settings.get(i).set(before.get(i));
        }
        helper.succeed();
    }

    private static <T extends Entity> List<T> near(GameTestHelper helper, Class<T> type) {
        return helper.getLevel().getEntitiesOfClass(type, new AABB(helper.absolutePos(new BlockPos(4, 1, 4))).inflate(4));
    }

    private static BarrelBlockEntity depot(GameTestHelper helper) {
        var pos = new BlockPos(7, 1, 7);
        helper.setBlock(new BlockPos(4, 1, 1), Blocks.BELL);
        helper.setBlock(pos, Blocks.BARREL);
        var barrel = (BarrelBlockEntity) helper.getLevel().getBlockEntity(helper.absolutePos(pos));
        barrel.setItem(0, new ItemStack(Items.FLINT, STOCK));
        return barrel;
    }

    /** A guard with 25 collected rounds in the last second of its infection. */
    private static Post guard(GameTestHelper helper, BlockPos pos, BarrelBlockEntity barrel) {
        var guard = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
        guard.moveTo(helper.absolutePos(pos).getBottomCenter());
        guard.station(helper.absolutePos(new BlockPos(4, 1, 1)));
        guard.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
        helper.assertTrue(helper.getLevel().addFreshEntity(guard), "no guard");
        var goal = GuardGoal.assign(guard, barrel);
        var request = UUID.randomUUID();
        helper.assertTrue(goal.reserve(request, null) == Answer.READY && goal.collect(request, null) == Answer.READY
                && guard.getOffhandItem().getCount() == COLLECTED, "nothing collected");
        goal.save(new Saved(null, request, false));
        helper.assertTrue(Infection.expose(guard, Exposure.BITE, EquipmentSlot.HEAD, 0), "not infected");
        for (int i = 1; i < Infection.ONSET; i++) Infection.second(guard);
        helper.assertTrue(guard.isAlive() && Infection.remaining(guard) == 1, "wrong infection time");
        return new Post(guard, request);
    }

    private static Responder restore(GameTestHelper helper, CompoundTag data) {
        var guard = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
        guard.load(data);
        helper.assertTrue(helper.getLevel().addFreshEntity(guard), "not put down");
        return guard;
    }
}
