package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import dev.afterfall.GuardDuty.Answer;
import dev.afterfall.GuardDuty.Saved;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * A guard comes back with the rounds it collected, but its barrel comes back from before the collection and holds them too.
 * A second guard with an empty gun stands next to that barrel. It must not get any of them until a person has counted.
 *
 * <p>Uses real save data and real TaCZ guns and rounds. No process is stopped. Runs without other GameTests, because it leaves
 * the settings on. Needs GameTestPace, because TaCZ counts milliseconds. Does not name GuardHold, so that the control without
 * that class still compiles. It then has to fail with "drew from an older depot".
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class GuardHoldCheck {
    /** One for each depot, because both can be in the same chunk and one test ends earlier. */
    private static final TicketType<BlockPos> TICKET =
            TicketType.create("afterfall_guard_hold", Comparator.comparingLong((BlockPos pos) -> pos.asLong()));
    /** Long enough for several tries, and the ticks in which nothing may change at the end. */
    private static final int DEATH = 20, BLOCKED = 120, CALM = 40;

    private final GameTestHelper helper;
    private final ServerLevel level;
    private final boolean dies;
    private final ResourceLocation name;
    private final String caliber;
    private final BlockPos depot;
    private final BarrelBlockEntity barrel;
    private final Responder first, second;
    private final GuardGoal secondGoal;
    private final int stock, needed;
    private boolean settled;
    private int waited;

    private GuardHoldCheck(GameTestHelper helper, boolean dies) {
        this.helper = helper;
        this.dies = dies;
        level = helper.getLevel();
        helper.assertTrue(level.getServer() instanceof GameTestServer, "isolated test only");
        for (var setting : List.of(AfterfallConfig.ALPHA1_OUTBREAK, AfterfallConfig.PERSONNEL, AfterfallConfig.ALPHA5_LOGISTICS))
            setting.set(true);

        name = plainGun();
        var ammo = TimelessAPI.getCommonGunIndex(name).orElseThrow().getGunData().getAmmoId();
        caliber = ammo.toString();
        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        helper.setBlock(new BlockPos(4, 1, 4), Blocks.BELL);
        helper.setBlock(new BlockPos(7, 1, 7), Blocks.BARREL);
        depot = helper.absolutePos(new BlockPos(7, 1, 7));
        // The depot also waits for its surroundings, which a GameTest does not load by itself.
        level.getChunkSource().addRegionTicket(TICKET, new ChunkPos(depot), 4, depot);
        barrel = (BarrelBlockEntity) level.getBlockEntity(depot);
        var round = AmmoItemBuilder.create().setId(ammo).setCount(1).build().copy();
        stock = 2 * round.getMaxStackSize();
        for (int slot = 0; slot < 2; slot++) barrel.setItem(slot, round.copyWithCount(stock / 2));

        var original = guard(new BlockPos(2, 1, 2));
        var goal = GuardGoal.assign(original, barrel);
        var gun = GuardWeapon.of(original).flatMap(weapon -> weapon.gun(original)).orElse(null);
        helper.assertTrue(gun != null, "TaCZ does not count an NPC's rounds, or its adapter is missing: " + name);
        needed = gun.capacity() - gun.loaded();
        helper.assertTrue(gun.loaded() == 1 && gun.capacity() >= 10 && 2 * needed <= stock, name + " does not suit this test: " + gun);

        // The barrel is saved before the collection, the guard after it. Then both come back from their saves.
        var request = UUID.randomUUID();
        helper.assertTrue(goal.reserve(request, null) == Answer.READY, "not reserved");
        var olderBarrel = barrel.saveWithFullMetadata(level.registryAccess()).copy();
        helper.assertTrue(goal.collect(request, null) == Answer.READY && stock() == stock - needed, "not collected");
        goal.save(new Saved(null, request, false));
        var newerGuard = original.saveWithoutId(new CompoundTag()).copy();
        original.discard();
        barrel.loadWithComponents(olderBarrel, level.registryAccess());
        first = Responder.Role.SOLDIER.type.get().create(level);
        first.load(newerGuard);
        helper.assertTrue(level.addFreshEntity(first), "first guard not restored");
        helper.assertTrue(stock() == stock && first.getUUID().equals(original.getUUID()) && carried(first) == needed + 2,
                "no mismatch to test: " + state());

        second = guard(new BlockPos(6, 1, 7));
        secondGoal = GuardGoal.assign(second, barrel);
    }

    private Responder guard(BlockPos pos) {
        var guard = Responder.Role.SOLDIER.type.get().create(level);
        guard.moveTo(helper.absolutePos(pos).getBottomCenter());
        guard.station(helper.absolutePos(new BlockPos(4, 1, 4)));
        guard.setItemSlot(EquipmentSlot.MAINHAND,
                GunItemBuilder.create().setId(name).setAmmoCount(1).setAmmoInBarrel(true).build());
        helper.assertTrue(level.addFreshEntity(guard), "no guard");
        return guard;
    }

    /** Blocked, then a person removes the surplus and settles the depot, and the second guard is served exactly once. */
    @GameTest(template = "dispatch", timeoutTicks = 2400)
    @PrefixGameTestTemplate(false)
    public static void aSecondGuardWaitsUntilAnOlderDepotIsSettled(GameTestHelper helper) {
        helper.onEachTick(new GuardHoldCheck(helper, false)::tick);
    }

    /** The guard with the unknown receipt was the only evidence. The block has to outlast it and a save of the barrel. */
    @GameTest(template = "dispatch", timeoutTicks = 600)
    @PrefixGameTestTemplate(false)
    public static void anOlderDepotStaysBlockedAfterItsGuardDied(GameTestHelper helper) {
        helper.onEachTick(new GuardHoldCheck(helper, true)::tick);
    }

    private void tick() {
        waited++;
        if (settled) {
            served();
            return;
        }
        helper.assertTrue(stock() == stock && carried(second) == 2, "the second guard drew from an older depot: " + state());
        helper.assertTrue(second.isAlive() && !secondGoal.duty().saved().held(), "the second guard is lost or held: " + state());
        if (dies && waited == DEATH) {
            first.kill();
            barrel.loadWithComponents(barrel.saveWithFullMetadata(level.registryAccess()).copy(), level.registryAccess());
        }
        if (waited < BLOCKED) return;
        helper.assertTrue(secondGoal.duty().saved().request() != null, "the second guard never tried: " + state());
        helper.assertTrue(blocked(), "nothing drawn, but the depot is not blocked: " + state());
        if (dies) {
            helper.assertTrue(!first.isAlive(), "the first guard did not die");
            finish();
            return;
        }
        // The person's part. The mod itself never removes or adds a round.
        helper.assertTrue(barrel.removeItem(0, needed).getCount() == needed, "surplus not removed");
        var server = level.getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                "afterfall_depot_settle " + depot.getX() + " " + depot.getY() + " " + depot.getZ());
        helper.assertTrue(!blocked() && stock() == stock - needed, "not settled, or the stock changed: " + state());
        settled = true;
        waited = 0;
    }

    private void served() {
        helper.assertTrue(first.isAlive() && second.isAlive() && carried(first) == needed + 2
                && stock() + carried(second) == stock - needed + 2, "rounds lost or doubled after settling: " + state());
        helper.assertTrue(!blocked(), "blocked again without a reason: " + state());
        if (carried(second) != needed + 2 || !second.getOffhandItem().isEmpty()) {
            waited = 0;
            return;
        }
        if (waited < CALM) return;
        var receipts = GuardGoal.ledger(barrel).save().stream().filter(GuardDepot.Entry::collected).toList();
        helper.assertTrue(receipts.size() == 1 && receipts.getFirst().guard().equals(second.getUUID())
                && receipts.getFirst().count() == needed, "wrong receipts: " + receipts);
        finish();
    }

    private void finish() {
        System.out.println("AF5 guard TaCZ hold " + name + (dies ? " died" : " settled") + " barrel=" + stock()
                + " first=" + (first.isAlive() ? carried(first) : "dead") + " second=" + carried(second) + " blocked=" + blocked());
        first.discard();
        second.discard();
        level.getChunkSource().removeRegionTicket(TICKET, new ChunkPos(depot), 4, depot);
        helper.succeed();
    }

    /** A reservation without an end. Ordinary ones run out after a minute. */
    private boolean blocked() {
        return GuardGoal.ledger(barrel).save().stream().anyMatch(entry -> !entry.collected() && entry.until() == Long.MAX_VALUE);
    }

    private int stock() {
        int count = 0;
        for (int slot = 0; slot < barrel.getContainerSize(); slot++) count += rounds(barrel.getItem(slot));
        return count;
    }

    private int rounds(ItemStack stack) {
        return GuardWeapon.KNOWN.stream().anyMatch(weapon -> weapon.ammo(stack).equals(caliber)) ? stack.getCount() : 0;
    }

    /** Magazine, chamber and hand. */
    private int carried(Responder guard) {
        var stack = guard.getMainHandItem();
        if (!(stack.getItem() instanceof AbstractGunItem type)) return -1;
        return type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) + rounds(guard.getOffhandItem());
    }

    private String state() {
        return name + ", barrel " + stock() + " of " + stock + ", first " + carried(first)
                + (second == null ? "" : ", second " + carried(second) + " " + secondGoal.duty().step())
                + ", ledger " + GuardGoal.ledger(barrel).save();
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
