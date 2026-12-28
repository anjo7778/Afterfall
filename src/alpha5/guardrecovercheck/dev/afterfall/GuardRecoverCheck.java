package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import dev.afterfall.GuardDuty.Saved;
import dev.afterfall.GuardRecovery.Answer;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * GuardRecovery on a depot that GuardHold has blocked, with a real TaCZ gun and rounds and a pretend player who really opens
 * the barrel. Each test has its own batch, because GuardRecovery remembers one check only.
 *
 * <p>A GameTest server has no owner, so every command has to be refused here. The two steps behind it are called directly.
 * Whether the real owner is accepted can only be seen in a client. Needs GameTestPace and MockLogin.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class GuardRecoverCheck {
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<BlockPos> TICKET =
            TicketType.create("afterfall_guard_recover", Comparator.comparingLong((BlockPos pos) -> pos.asLong()));
    /** Long enough for the guard to ask, and for the surroundings to load. */
    private static final int BLOCKED = 120, CALM = 40;
    /** After settling: until the new goal runs, and until the guard is served. One walk and one reload take 800 at most. */
    private static final int START = 20, SERVED = 1000;
    private static final int LINES = 12;

    private final GameTestHelper helper;
    private final ServerLevel level;
    private final Consumer<GuardRecoverCheck> steps;
    private final BlockPos depot;
    private final Responder guard;
    private final ServerPlayer owner;
    private final String caliber;
    private final int needed;
    private BarrelBlockEntity barrel;
    /** What has to be in the barrel until the guard is served. */
    private int stock;
    private int waited;
    private boolean started, confirmed;
    /** Ticks since the depot was settled, and what was printed about them. */
    private int since, lines;
    private String progress = "";

    private GuardRecoverCheck(GameTestHelper helper, Consumer<GuardRecoverCheck> steps) {
        this.helper = helper;
        this.steps = steps;
        level = helper.getLevel();
        helper.assertTrue(level.getServer() instanceof GameTestServer, "isolated test only");
        for (var setting : List.of(AfterfallConfig.ALPHA1_OUTBREAK, AfterfallConfig.PERSONNEL, AfterfallConfig.ALPHA5_LOGISTICS))
            setting.set(true);

        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        helper.setBlock(new BlockPos(4, 1, 4), Blocks.BELL);
        helper.setBlock(new BlockPos(7, 1, 7), Blocks.BARREL);
        depot = helper.absolutePos(new BlockPos(7, 1, 7));
        level.getChunkSource().addRegionTicket(TICKET, new ChunkPos(depot), 4, depot);
        barrel = (BarrelBlockEntity) level.getBlockEntity(depot);

        var index = TimelessAPI.getCommonGunIndex(GUN);
        helper.assertTrue(index.isPresent(), "TaCZ has no gun " + GUN);
        var ammo = index.orElseThrow().getGunData().getAmmoId();
        caliber = ammo.toString();
        var round = AmmoItemBuilder.create().setId(ammo).setCount(1).build().copy();
        stock = 2 * round.getMaxStackSize();
        for (int slot = 0; slot < 2; slot++) barrel.setItem(slot, round.copyWithCount(stock / 2));

        guard = Responder.Role.SOLDIER.type.get().create(level);
        guard.moveTo(helper.absolutePos(new BlockPos(6, 1, 7)).getBottomCenter());
        guard.station(helper.absolutePos(new BlockPos(4, 1, 4)));
        guard.setItemSlot(EquipmentSlot.MAINHAND,
                GunItemBuilder.create().setId(GUN).setAmmoCount(1).setAmmoInBarrel(true).build());
        helper.assertTrue(level.addFreshEntity(guard), "no guard");
        var gun = GuardWeapon.of(guard).flatMap(weapon -> weapon.gun(guard)).orElse(null);
        helper.assertTrue(gun != null && gun.loaded() == 1, "TaCZ does not count this guard's rounds: " + gun);
        needed = gun.capacity() - gun.loaded();
        helper.assertTrue(needed > 1 && 2 * needed <= stock, "this gun does not suit the test: " + gun);
        // A receipt that the depot does not know, as after a crash between the two saves.
        GuardGoal.assign(guard, barrel).save(new Saved(null, UUID.randomUUID(), false));
        GuardGoal.attach(guard);

        owner = player();
    }

    private ServerPlayer player() {
        var player = helper.makeMockServerPlayerInLevel();
        player.moveTo(helper.absolutePos(new BlockPos(7, 1, 5)).getBottomCenter());
        return player;
    }

    /** Only the player's own command counts, and never on a server without an owner. Operators keep their command. */
    @GameTest(template = "dispatch", timeoutTicks = 1200, batch = "afterfall_recover_callers")
    @PrefixGameTestTemplate(false)
    public static void nobodyButTheLocalOwnerCanRecoverADepot(GameTestHelper helper) {
        helper.onEachTick(new GuardRecoverCheck(helper, GuardRecoverCheck::callers)::tick);
    }

    /** Every refusal leaves the depot blocked and its stock alone. */
    @GameTest(template = "dispatch", timeoutTicks = 3600, batch = "afterfall_recover_stale")
    @PrefixGameTestTemplate(false)
    public static void missingOrStaleEvidenceNeverSettlesADepot(GameTestHelper helper) {
        helper.onEachTick(new GuardRecoverCheck(helper, GuardRecoverCheck::refusals)::tick);
    }

    /** The owner removes the surplus, reads, confirms once, and the guard is then served exactly once. */
    @GameTest(template = "dispatch", timeoutTicks = 2400, batch = "afterfall_recover_confirmed")
    @PrefixGameTestTemplate(false)
    public static void aConfirmedDepotServesItsGuardOnce(GameTestHelper helper) {
        helper.onEachTick(new GuardRecoverCheck(helper, GuardRecoverCheck::recovery)::tick);
    }

    private void tick() {
        waited++;
        if (!confirmed) helper.assertTrue(stock() == stock && carried() == 2, "rounds moved while blocked: " + state());
        if (!started) {
            if (waited < BLOCKED) return;
            blocked("before the test");
            started = true;
            waited = 0;
        }
        steps.accept(this);
    }

    private void callers() {
        var own = owner.createCommandSourceStack();
        var server = level.getServer().createCommandSourceStack();
        helper.assertTrue(GuardRecovery.direct(own), "the player's own command does not count");
        helper.assertTrue(!GuardRecovery.direct(server), "the server console counts as a player");
        helper.assertTrue(!GuardRecovery.direct(server.withEntity(owner)), "a command run as the player counts");
        helper.assertTrue(!GuardRecovery.direct(own.withSuppressedOutput()), "a function or an advancement counts");
        helper.assertTrue(!GuardRecovery.direct(own.withEntity(guard)), "a player's command run as a guard counts");
        helper.assertTrue(!GuardRecovery.local(owner), "a player without an own world counts as its owner");

        // With valid evidence, so that only the caller can be the reason for a refusal.
        look(owner);
        expect(GuardRecovery.review(owner, depot), Answer.DONE);
        for (var source : List.of(own, own.withPermission(4), server, server.withEntity(owner), own.withSuppressedOutput())) {
            command(source, "afterfall_depot_recover", "");
            command(source, "afterfall_depot_recover", " confirm");
            blocked("after a refused caller");
        }
        command(own.withPermission(2), "afterfall_depot_settle", "");
        blocked("after settling without the operator level");
        command(own.withPermission(3), "afterfall_depot_settle", "");
        helper.assertTrue(!blocked() && stock() == stock, "operators can no longer settle: " + state());
        finish("callers");
    }

    private void refusals() {
        // Everything else happens in the first tick, which has the number 0.
        if (waited > 0) {
            expired();
            return;
        }
        refused(GuardRecovery.review(owner, depot), Answer.NOT_CHECKED);
        refused(GuardRecovery.confirm(owner, depot), Answer.NOT_CHECKED);

        look(owner);
        refused(GuardRecovery.confirm(owner, depot), Answer.NOT_REVIEWED);

        // Stock changed after the review, then put back. The old review must not come back with it.
        reviewed();
        var taken = barrel.removeItem(0, 1);
        expect(GuardRecovery.confirm(owner, depot), Answer.CHANGED);
        barrel.getItem(0).grow(taken.getCount());
        refused(GuardRecovery.confirm(owner, depot), Answer.NOT_CHECKED);

        // The same between looking and reading.
        look(owner);
        taken = barrel.removeItem(0, 1);
        expect(GuardRecovery.review(owner, depot), Answer.CHANGED);
        barrel.getItem(0).grow(taken.getCount());

        // The guard now has another receipt than the one that was reviewed.
        reviewed();
        var tag = guard.getPersistentData().getCompound(GuardGoal.GUARD);
        var last = tag.getUUID("last");
        tag.putUUID("last", UUID.randomUUID());
        refused(GuardRecovery.confirm(owner, depot), Answer.CHANGED);
        tag.putUUID("last", last);

        // Opened again after the review.
        reviewed();
        look(owner);
        refused(GuardRecovery.confirm(owner, depot), Answer.NOT_REVIEWED);

        // Another player cannot use the owner's review.
        reviewed();
        var other = player();
        refused(GuardRecovery.confirm(other, depot), Answer.NOT_CHECKED);
        other.discard();

        // Too far away, no barrel, and another barrel that is not blocked.
        var here = owner.position();
        owner.moveTo(here.add(24, 0, 0));
        refused(GuardRecovery.confirm(owner, depot), Answer.NOT_HERE);
        owner.moveTo(here);
        refused(GuardRecovery.confirm(owner, depot.below()), Answer.NOT_HERE);
        helper.setBlock(new BlockPos(7, 1, 3), Blocks.BARREL);
        refused(GuardRecovery.confirm(owner, helper.absolutePos(new BlockPos(7, 1, 3))), Answer.NOT_BLOCKED);

        // The same place with the same contents, but loaded again from a save.
        reviewed();
        barrel = (BarrelBlockEntity) BlockEntity.loadStatic(depot, level.getBlockState(depot),
                barrel.saveWithFullMetadata(level.registryAccess()), level.registryAccess());
        level.setBlockEntity(barrel);
        refused(GuardRecovery.confirm(owner, depot), Answer.NOT_CHECKED);

        // For the last case, which needs time.
        reviewed();
    }

    private void expired() {
        if (waited <= GuardRecovery.FRESH + 20) return;
        refused(GuardRecovery.confirm(owner, depot), Answer.NOT_CHECKED);
        finish("refused");
    }

    private void recovery() {
        if (!confirmed) {
            helper.assertTrue(owner.openMenu(barrel).isPresent(), "the barrel does not open");
            helper.assertTrue(barrel.removeItem(0, needed).getCount() == needed, "surplus not removed");
            stock -= needed;
            owner.closeContainer();
            refused(GuardRecovery.review(owner, depot), Answer.DONE);
            // Otherwise this would not test the change from one running goal to the next.
            helper.assertTrue(goals(true) == 1, "the guard's old goal is not running: " + state());
            expect(GuardRecovery.confirm(owner, depot), Answer.DONE);
            helper.assertTrue(goals(false) == 1 && goals(true) == 0, "the old goal was not replaced: " + state());
            confirmed = true;
            waited = 0;
            helper.assertTrue(!blocked() && stock() == stock, "not settled, or the stock changed: " + state());
            expect(GuardRecovery.confirm(owner, depot), Answer.NOT_BLOCKED);
            return;
        }
        since++;
        progress();
        helper.assertTrue(guard.isAlive() && stock() + carried() == stock + 2, "rounds lost or doubled: " + state());
        helper.assertTrue(!blocked(), "blocked again without a reason: " + state());
        helper.assertTrue(since != START || goals(true) == 1, "the guard's new goal never started: " + state());
        if (carried() != needed + 2 || !guard.getOffhandItem().isEmpty()) {
            helper.assertTrue(since < SERVED, "not served " + since + " ticks after settling: " + state());
            waited = 0;
            return;
        }
        if (waited < CALM) return;
        var receipts = GuardGoal.ledger(barrel).save().stream().filter(GuardDepot.Entry::collected).toList();
        helper.assertTrue(receipts.size() == 1 && receipts.getFirst().guard().equals(guard.getUUID())
                && receipts.getFirst().count() == needed, "wrong receipts: " + receipts);
        finish("confirmed");
    }

    /** One line for each new step of the guard, but never more than LINES. */
    private void progress() {
        var now = duty();
        if (now.equals(progress) || lines >= LINES) return;
        progress = now;
        lines++;
        System.out.println("AF5 guard TaCZ recover progress " + since + " " + now + " barrel=" + stock() + " guard=" + carried()
                + " hand=" + guard.getOffhandItem().getCount() + " at=" + guard.blockPosition().toShortString());
    }

    private long goals(boolean running) {
        return guard.goalSelector.getAvailableGoals().stream()
                .filter(goal -> goal.getGoal() instanceof GuardGoal && (!running || goal.isRunning())).count();
    }

    /** What the guard's goal is doing. Without the request, which is only a random number. */
    private String duty() {
        var text = new StringBuilder();
        for (var goal : guard.goalSelector.getAvailableGoals())
            if (goal.getGoal() instanceof GuardGoal own) text.append("step=").append(own.duty().step()).append(" running=")
                    .append(goal.isRunning()).append(" held=").append(own.duty().saved().held()).append(" asked=")
                    .append(own.duty().saved().request() != null).append(" duty=").append(guard.onDuty());
        return text.isEmpty() ? "no goal" : text.toString();
    }

    /** Through the menu, as a player does. */
    private void look(ServerPlayer player) {
        helper.assertTrue(player.openMenu(barrel).isPresent(), "the barrel does not open");
        player.closeContainer();
    }

    private void reviewed() {
        look(owner);
        refused(GuardRecovery.review(owner, depot), Answer.DONE);
    }

    private void command(CommandSourceStack source, String name, String end) {
        level.getServer().getCommands().performPrefixedCommand(source,
                name + " " + depot.getX() + " " + depot.getY() + " " + depot.getZ() + end);
    }

    private void expect(Answer answer, Answer expected) {
        helper.assertTrue(answer == expected, "answered " + answer + " instead of " + expected + ": " + state());
    }

    /** Also for a review, which must not settle anything by itself. */
    private void refused(Answer answer, Answer expected) {
        expect(answer, expected);
        blocked("after " + answer);
    }

    private void blocked(String when) {
        helper.assertTrue(blocked() && stock() == stock, "not blocked, or the stock changed, " + when + ": " + state());
    }

    private void finish(String name) {
        System.out.println("AF5 guard TaCZ recover " + name + " barrel=" + stock() + " guard=" + carried() + " blocked=" + blocked());
        guard.discard();
        owner.discard();
        level.getChunkSource().removeRegionTicket(TICKET, new ChunkPos(depot), 4, depot);
        helper.succeed();
    }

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
    private int carried() {
        var stack = guard.getMainHandItem();
        if (!(stack.getItem() instanceof AbstractGunItem type)) return -1;
        return type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) + rounds(guard.getOffhandItem());
    }

    private String state() {
        return "barrel " + stock() + " of " + stock + ", guard " + carried() + " at " + guard.blockPosition().toShortString()
                + " " + duty() + ", ledger " + GuardGoal.ledger(barrel).save();
    }
}
