package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import dev.afterfall.GuardDuty.Saved;
import dev.afterfall.GuardDuty.Step;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingConversionEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * A guard with rounds collected for its real TaCZ gun should turn into a zombie, but another mod keeps that zombie out of the
 * world. The same guard has to stay, exactly as it was. Needs Phase 1's Infection, which removes the guard only after the
 * zombie has joined. The Infection of this branch removes it in any case, as GuardConvertCheck has already shown.
 *
 * <p>Runs without other GameTests, because it leaves the settings on. Needs GameTestPace, because TaCZ counts milliseconds.
 */
@GameTestHolder(Afterfall.MOD_ID)
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class GuardRefusedCheck {
    /** Two of the guard's infection seconds after the refusal, and the ticks in which nothing may change at the end. */
    private static final int HOLD = 45, CALM = 40;
    private static final List<GuardRefusedCheck> tests = new ArrayList<>();

    private enum Phase { ERRAND, REFUSED, TURNED, TREATED }

    private final GameTestHelper helper;
    /** Whether the guard is treated after the refusal. Otherwise the next attempt is allowed. */
    private final boolean treated;
    private final ResourceLocation name;
    private final String caliber;
    private final BarrelBlockEntity barrel;
    private final Responder guard;
    private final GuardGoal goal;
    private final GuardWeapon weapon;
    private final AABB area;
    private final int stock, needed;
    private Phase phase = Phase.ERRAND;
    private boolean refusing = true;
    /** Zombies that tried to join in the guard's place, and conversions reported as done. */
    private int attempts, attemptsBefore, converted;
    private int waited;
    private List<GuardDepot.Entry> receipt;

    private GuardRefusedCheck(GameTestHelper helper, boolean treated) {
        this.helper = helper;
        this.treated = treated;
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        for (var setting : List.of(AfterfallConfig.ALPHA1_OUTBREAK, AfterfallConfig.PERSONNEL, AfterfallConfig.INFECTION,
                AfterfallConfig.ALPHA5_LOGISTICS)) setting.set(true);
        helper.assertTrue(Infection.enabled(), "another infection mod is loaded");

        name = plainGun();
        var ammo = TimelessAPI.getCommonGunIndex(name).orElseThrow().getGunData().getAmmoId();
        caliber = ammo.toString();
        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        var bell = new BlockPos(4, 1, 4);
        var depot = new BlockPos(7, 1, 7);
        helper.setBlock(bell, Blocks.BELL);
        helper.setBlock(depot, Blocks.BARREL);
        area = new AABB(helper.absolutePos(bell)).inflate(6);
        barrel = (BarrelBlockEntity) helper.getLevel().getBlockEntity(helper.absolutePos(depot));
        var round = AmmoItemBuilder.create().setId(ammo).setCount(1).build().copy();
        // Enough for two collections, so that an empty barrel cannot hide a second one.
        stock = 2 * round.getMaxStackSize();
        for (int slot = 0; slot < 2; slot++) barrel.setItem(slot, round.copyWithCount(stock / 2));

        guard = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
        guard.moveTo(helper.absolutePos(new BlockPos(2, 1, 2)).getBottomCenter());
        guard.station(helper.absolutePos(bell));
        guard.setItemSlot(EquipmentSlot.MAINHAND,
                GunItemBuilder.create().setId(name).setAmmoCount(1).setAmmoInBarrel(true).build());
        helper.assertTrue(helper.getLevel().addFreshEntity(guard), "no guard");
        goal = GuardGoal.assign(guard, barrel);
        weapon = GuardWeapon.of(guard).orElse(null);
        helper.assertTrue(weapon != null, "TaCZ does not count an NPC's rounds, or its adapter is missing: " + name);
        var gun = weapon.gun(guard).orElseThrow();
        needed = gun.capacity() - gun.loaded();
        helper.assertTrue(gun.loaded() == 1 && gun.capacity() >= 10 && 2 * needed <= stock, name + " does not suit this test: " + gun);
        tests.add(this);
    }

    /** Refused every second, then allowed once. The refusal must not leave anything behind that drops or counts rounds twice. */
    @GameTest(template = "dispatch", timeoutTicks = 1200)
    @PrefixGameTestTemplate(false)
    public static void aRefusedGuardKeepsItsRoundsAndTurnsOnceLater(GameTestHelper helper) {
        helper.onEachTick(new GuardRefusedCheck(helper, false)::tick);
    }

    /** Refused, then treated. The guard loads the rounds it already has and does not collect again. */
    @GameTest(template = "dispatch", timeoutTicks = 2400)
    @PrefixGameTestTemplate(false)
    public static void aRefusedAndTreatedGuardLoadsWithoutASecondReceipt(GameTestHelper helper) {
        helper.onEachTick(new GuardRefusedCheck(helper, true)::tick);
    }

    /** Minecraft gives the zombie the guard's exact position, and GuardReplaced recognizes it the same way. */
    @SubscribeEvent
    public static void joining(EntityJoinLevelEvent event) {
        var zombie = event.getEntity();
        if (zombie.getType() != EntityType.ZOMBIE || event.getLevel().isClientSide()) return;
        for (var test : tests) {
            if (test.guard.isRemoved() || !zombie.position().equals(test.guard.position())) continue;
            test.attempts++;
            if (test.refusing) event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void converted(LivingConversionEvent.Post event) {
        for (var test : tests) if (event.getEntity() == test.guard) test.converted++;
    }

    private void tick() {
        switch (phase) {
            case ERRAND -> {
                int hand = guard.getOffhandItem().getCount();
                helper.assertTrue(guard.isAlive() && stock() + hand + gun() == stock + 2, "before the refusal: " + state());
                if (hand > 0) refuse();
                else helper.assertTrue(goal.duty().step() != Step.RETURN, "loaded before it could turn: " + state());
            }
            case REFUSED -> {
                kept();
                if (++waited < HOLD) return;
                waited = 0;
                helper.assertTrue(attempts > 1, "the infection did not try again by itself: " + state());
                if (treated) treat();
                else turn();
            }
            case TURNED -> {
                turned();
                if (++waited >= CALM) finish();
            }
            case TREATED -> {
                working();
                boolean done = guard.getOffhandItem().isEmpty() && goal.duty().step() == Step.PATROL;
                waited = done ? waited + 1 : 0;
                if (waited < CALM) return;
                helper.assertTrue(gun() == needed + 2 && stock() == stock - needed, "not loaded once: " + state());
                finish();
            }
        }
    }

    private void refuse() {
        receipt = GuardGoal.ledger(barrel).save();
        helper.assertTrue(guard.getOffhandItem().getCount() == needed && gun() == 2 && receipt.size() == 1
                && receipt.getFirst().collected() && receipt.getFirst().count() == needed, "wrong collection: " + receipt + ", " + state());
        helper.assertTrue(Infection.expose(guard, Exposure.BITE, EquipmentSlot.HEAD, 0), "not infected");
        for (int i = 1; i < Infection.ONSET; i++) Infection.second(guard);
        helper.assertTrue(guard.isAlive() && Infection.remaining(guard) == 1 && attempts == 0, "wrong infection time");
        var main = guard.getMainHandItem().copy();
        var off = guard.getOffhandItem().copy();
        Infection.second(guard);

        int zombies = clearZombies();
        helper.assertTrue(attempts == 1 && zombies == 0, "not refused once: zombies=" + zombies + ", " + state());
        helper.assertTrue(!guard.isRemoved(), "the refused guard was removed, so Phase 1's Infection is missing: " + state());
        helper.assertTrue(ItemStack.matches(main, guard.getMainHandItem()) && ItemStack.matches(off, guard.getOffhandItem()),
                "equipment changed: " + state());
        phase = Phase.REFUSED;
        kept();
    }

    /** The infected guard is off duty with one second left. The infection tries again every second and is refused each time. */
    private void kept() {
        helper.assertTrue(Infection.remaining(guard) == 1 && !guard.onDuty(), "not off duty with one second left, but "
                + Infection.remaining(guard) + ": " + state());
        helper.assertTrue(guard.getOffhandItem().getCount() == needed && gun() == 2 && stock() == stock - needed,
                "the refusal cost or moved rounds: " + state());
        helper.assertTrue(near(Zombie.class).isEmpty(), "a zombie in spite of the refusal: " + state());
        same();
    }

    /** The original guard, not a copy with the same data, and no second one next to it. */
    private void same() {
        helper.assertTrue(guard.isAlive() && !guard.isRemoved() && helper.getLevel().getEntity(guard.getUUID()) == guard
                && near(Responder.class).equals(List.of(guard)), "not the original guard any more: " + state());
        helper.assertTrue(converted == 0, "a refused conversion was reported as done: " + state());
        helper.assertTrue(near(ItemEntity.class).isEmpty(), "the refused guard dropped something: " + state());
        helper.assertTrue(GuardGoal.ledger(barrel).save().equals(receipt)
                        && goal.duty().saved().equals(new Saved(null, receipt.getFirst().request(), false)),
                "receipt changed: " + GuardGoal.ledger(barrel).save() + ", guard " + goal.duty().saved());
    }

    /** Exactly one more attempt, this time allowed. */
    private void turn() {
        refusing = false;
        attemptsBefore = attempts;
        Infection.second(guard);
        var offhands = near(Zombie.class).stream().map(Zombie::getOffhandItem).toList();
        int zombies = clearZombies();
        helper.assertTrue(attempts == attemptsBefore + 1, "not tried exactly once more: " + state());
        helper.assertTrue(guard.isRemoved() && zombies == 1 && offhands.getFirst().isEmpty(),
                "did not turn once: zombies=" + zombies + ", " + state());
        phase = Phase.TURNED;
        turned();
    }

    private void turned() {
        helper.assertTrue(stock() + dropped() == stock && dropped() == needed && guard.getOffhandItem().isEmpty(),
                "rounds lost or doubled after the retry: " + state());
        helper.assertTrue(GuardGoal.ledger(barrel).save().isEmpty(), "the depot still waits for the guard");
        helper.assertTrue(attempts == attemptsBefore + 1 && converted == 1 && near(Zombie.class).isEmpty(),
                "not turned and reported exactly once: " + state());
    }

    /** A dose stops the infection, so the guard goes back to work with the rounds in its hand. */
    private void treat() {
        helper.assertTrue(Infection.suppress(guard) && guard.onDuty(), "cannot be treated or does not return to duty: " + state());
        attemptsBefore = attempts;
        phase = Phase.TREATED;
    }

    private void working() {
        helper.assertTrue(stock() + guard.getOffhandItem().getCount() + gun() == stock + 2 && stock() == stock - needed,
                "collected again or lost rounds: " + state());
        helper.assertTrue(attempts == attemptsBefore, "tried to turn in spite of the dose: " + state());
        same();
    }

    private void finish() {
        System.out.println("AF5 guard TaCZ refused " + name + (treated ? " treated" : " retried") + " attempts=" + attempts
                + " converted=" + converted + " gun=" + (guard.isRemoved() ? "lost" : gun()) + " barrel=" + stock() + " dropped=" + dropped()
                + " receipts=" + GuardGoal.ledger(barrel).save().size() + " guard=" + (guard.isRemoved() ? "removed" : "kept"));
        guard.discard();
        near(ItemEntity.class).forEach(Entity::discard);
        tests.remove(this);
        helper.succeed();
    }

    private int clearZombies() {
        var zombies = near(Zombie.class);
        zombies.forEach(Entity::discard);
        return zombies.size();
    }

    private <T extends Entity> List<T> near(Class<T> type) {
        return helper.getLevel().getEntitiesOfClass(type, area);
    }

    private int dropped() {
        return near(ItemEntity.class).stream().map(ItemEntity::getItem).mapToInt(this::rounds).sum();
    }

    private int stock() {
        int count = 0;
        for (int slot = 0; slot < barrel.getContainerSize(); slot++) count += rounds(barrel.getItem(slot));
        return count;
    }

    private int rounds(ItemStack stack) {
        return weapon.ammo(stack).equals(caliber) ? stack.getCount() : 0;
    }

    /** -1 without a gun, so that a lost gun is a failed check and not an exception. */
    private int gun() {
        var stack = guard.getMainHandItem();
        if (!(stack.getItem() instanceof AbstractGunItem type)) return -1;
        return type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0);
    }

    private String state() {
        return name + " " + phase + " " + goal.duty().step() + ", attempts " + attempts + ", converted " + converted
                + ", barrel " + stock() + " of " + stock + ", hand " + guard.getOffhandItem() + ", gun " + gun() + ", dropped " + dropped() + ", removed " + guard.isRemoved();
    }

    /** The same choice as in K9: the first plain magazine-fed gun by name. */
    private ResourceLocation plainGun() {
        ResourceLocation found = null;
        for (var entry : TimelessAPI.getAllCommonGunIndex()) {
            var data = entry.getValue().getGunData();
            var stack = GunItemBuilder.create().setId(entry.getKey()).build();
            if (unscripted(entry.getValue()) && data.getBolt() == Bolt.CLOSED_BOLT && data.getAmmoAmount() >= 10
                    && stack.getItem() instanceof AbstractGunItem type && !type.useInventoryAmmo(stack)
                    && (found == null || entry.getKey().compareTo(found) < 0)) found = entry.getKey();
        }
        helper.assertTrue(found != null, "no plain gun");
        return found;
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
