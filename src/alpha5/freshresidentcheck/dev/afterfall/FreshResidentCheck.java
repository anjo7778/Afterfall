package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Whether a resident with a TaCZ gun gives BD9's answers in the very tick in which it joins the world, before it has ticked itself, and
 * whether it matters who asks first. One resident reloads natively and is saved once, after that reload has ended. The same data then join
 * three times: read in the order of ResidentPermitReopen, read in the order of ResidentPermitFacts right before that, and not read at all
 * for some ticks. Every reading counts, also a wrong one that is right again a moment later.
 *
 * <p>Only about an entity that joins with a finished reload. No client, chunk loading, barrel or Phase 4 code, a made-up authority that
 * grants nothing, and nothing about the timing of a real server. Logs fixed words only. Needs a server at the normal tick rate, because
 * TaCZ counts milliseconds.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class FreshResidentCheck {
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final String OWN = "AfterfallPermitProbeHand";
    /** 1 + 1 rounds in a gun for 30 + 1, as in ResidentPermitProbe. */
    private static final int NEEDED = 29, FULL = 31;
    /** Ticks after the reload before saving, read after joining, and the first one read in the last case. */
    private static final int CALM = 100, ASKED = 10, ALONE = 6;

    private enum Order { PUBLISHED, OBSERVER_FIRST, LEFT_ALONE }

    private final GameTestHelper helper;
    private final ServerLevel level;
    private Responder resident;
    /** Of the original, taken before anything is saved. */
    private UUID uuid;
    private CompoundTag saved;
    /** What every reading has to give, by the fixed word for each part. */
    private Map<String, Object> wanted;
    private int calm, order, failures, before, moment = -1;

    private FreshResidentCheck(GameTestHelper helper) {
        this.helper = helper;
        level = helper.getLevel();
    }

    @GameTest(template = "dispatch", timeoutTicks = 1200)
    @PrefixGameTestTemplate(false)
    public static void aFreshResidentAnswersTheSameWhoeverAsksFirst(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        // Nothing else runs in this build, so all of this stays.
        AfterfallConfig.ALPHA1_OUTBREAK.set(true);
        AfterfallConfig.PERSONNEL.set(true);
        AfterfallConfig.ALPHA5_LOGISTICS.set(true);
        BellDuty.connect((level, resident) -> Optional.empty());
        SupplyPermit.connect(new SupplyPermit.Authority() {
            @Override public Optional<SupplyPermit.Grant> grant(ServerLevel level, Responder resident) { return Optional.empty(); }
            @Override public Optional<SupplyPermit.GunApproval> gun(ServerLevel level, SupplyPermit.Grant grant) { return Optional.empty(); }
            @Override public Optional<SupplyPermit.DepotApproval> depot(ServerLevel level, SupplyPermit.Grant grant) { return Optional.empty(); }
            @Override public boolean settled(ServerLevel level, UUID gunOrBarrel) { return false; }
        });
        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        var check = new FreshResidentCheck(helper);
        check.start();
        helper.onEachTick(check::tick);
    }

    private void start() {
        resident = helper.spawn(Responder.Role.SOLDIER.type.get(), new BlockPos(4, 1, 4));
        uuid = resident.getUUID();
        var held = GunItemBuilder.create().setId(GUN).setAmmoCount(1).setAmmoInBarrel(true).build();
        GunId.mark(held);
        resident.setItemSlot(EquipmentSlot.MAINHAND, held);
        var caliber = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId();
        resident.setItemSlot(EquipmentSlot.OFFHAND, AmmoItemBuilder.create().setId(caliber).setCount(NEEDED).build());
        // What GuardGoal and the probe leave behind. Without a post the guard goal has to stay idle.
        var tag = new CompoundTag();
        tag.putLong("depot", helper.absolutePos(new BlockPos(7, 1, 7)).asLong());
        tag.putUUID("last", UUID.randomUUID());
        tag.putBoolean("held", false);
        resident.getPersistentData().put(GuardGoal.GUARD, tag);
        resident.getPersistentData().put(OWN, new ItemStack(Items.IRON_SWORD).saveOptional(level.registryAccess()));
    }

    private void tick() {
        if (saved == null) {
            reload();
            return;
        }
        if (moment < 0) join();
        else moment++;
        // Neither of these asks the resident for anything it could set up, so they are also made in the ticks in which it is left alone.
        fixture(level.getEntity(uuid) == resident, "another resident in the world");
        fixture(resident.tickCount == moment, "the resident has not ticked once in every tick");
        var now = Order.values()[order];
        if (now != Order.LEFT_ALONE || moment >= ALONE) ask(now);
        if (moment < ASKED) return;
        if (failures == before) LogUtils.getLogger().info("AF5 fresh resident order={} clear", now);
        before = failures;
        // The same UUID can only come back once this one is gone.
        resident.discard();
        moment = -1;
        if (++order < Order.values().length) return;
        // Only now, so that a failure in one order does not hide what the others give.
        if (failures > 0) helper.fail("AF5 fresh resident FAILED, the readings are in the log");
        LogUtils.getLogger().info("AF5 fresh resident PASS orders={}", order);
        helper.succeed();
    }

    /** TaCZ's own reload, so that whatever it keeps about one can get into the saved data. */
    private void reload() {
        if (!resident.getOffhandItem().isEmpty()) {
            GuardWeapon.of(resident).orElseThrow().reload(resident);
            return;
        }
        if (reloading() || ++calm < CALM) return;
        fixture(rounds() == FULL, "the gun is not full");
        fixture(level.getEntity(uuid) == resident, "another resident before saving");
        wanted = new LinkedHashMap<>();
        items(wanted);
        wanted.put("rounds", FULL);
        wanted.put("logistics", true);
        wanted.put("duty", BellDuty.Answer.NOT_GRANTED);
        wanted.put("permit", SupplyPermit.Answer.NOT_GRANTED);
        wanted.put("allowed", false);
        wanted.put("guards", 1L);
        wanted.put("running", false);
        wanted.put("bellguard", false);
        wanted.put("post", false);
        wanted.put("reload", false);
        wanted.put("alive", true);
        saved = resident.saveWithoutId(new CompoundTag()).copy();
        fixture(saved.hasUUID("UUID") && saved.getUUID("UUID").equals(uuid), "saved under another UUID");
        resident.discard();
    }

    private void join() {
        fixture(level.getEntity(uuid) == null, "the one before is still in the world");
        resident = Responder.Role.SOLDIER.type.get().create(level);
        resident.load(saved.copy());
        fixture(resident.getUUID().equals(uuid), "loaded with another UUID");
        fixture(level.addFreshEntity(resident), "the resident did not join");
        moment = 0;
    }

    private void ask(Order now) {
        Map<String, Object> first = null;
        if (now == Order.OBSERVER_FIRST) {
            first = read(this::facts);
            report(now, "facts", first, wanted);
        }
        // Read again from the start, and nothing is taken over from the first reading.
        var second = read(this::published);
        report(now, "published", second, wanted);
        if (first != null) report(now, "between", first, second);
    }

    /** The order of ResidentPermitFacts.ticked, without Phase 4's grant and the barrel. */
    private void facts(Map<String, Object> now) {
        var goals = resident.goalSelector.getAvailableGoals();
        now.put("guards", goals.stream().filter(each -> each.getGoal() instanceof GuardGoal).count());
        items(now);
        now.put("rounds", rounds());
        now.put("logistics", AfterfallConfig.ALPHA5_LOGISTICS.get());
        now.put("duty", BellDuty.look(resident).answer());
        now.put("permit", SupplyPermit.look(resident).answer());
        now.put("running", goals.stream().anyMatch(each -> each.getGoal() instanceof GuardGoal && each.isRunning()));
        now.put("bellguard", goals.stream().anyMatch(each -> each.getGoal() instanceof BellGuardGoal));
        now.put("post", resident.onDuty());
        now.put("reload", reloading());
    }

    /** The order of ResidentPermitReopen.verify and of its log line, without founder, Phase 4's grant and records, bell and barrel. */
    private void published(Map<String, Object> now) {
        now.put("alive", resident.isAlive() && !resident.isRemoved() && resident.level() == level);
        now.put("logistics", AfterfallConfig.ALPHA5_LOGISTICS.get());
        now.put("duty", BellDuty.look(resident).answer());
        var supply = SupplyPermit.look(resident);
        now.put("allowed", supply.permit() != null);
        now.put("permit", supply.answer());
        var goals = resident.goalSelector.getAvailableGoals();
        now.put("bellguard", goals.stream().anyMatch(each -> each.getGoal() instanceof BellGuardGoal));
        now.put("guards", goals.stream().filter(each -> each.getGoal() instanceof GuardGoal).count());
        now.put("post", resident.onDuty());
        now.put("running", goals.stream().anyMatch(each -> each.getGoal() instanceof GuardGoal && each.isRunning()));
        now.put("reload", reloading());
        items(now);
        now.put("rounds", rounds());
    }

    /** Every slot, then assignment and own item, as both classes do it. */
    private void items(Map<String, Object> now) {
        for (var slot : EquipmentSlot.values()) now.put(slot.getName(), resident.getItemBySlot(slot).saveOptional(level.registryAccess()).copy());
        for (var part : List.of("assignment", "own")) {
            var tag = resident.getPersistentData().get(part.equals("own") ? OWN : GuardGoal.GUARD);
            now.put(part, tag == null ? "missing" : tag.copy());
        }
    }

    /** What was read before something threw stays in it, and the word "threw" fits nothing that is wanted. */
    private Map<String, Object> read(Consumer<Map<String, Object>> how) {
        var now = new LinkedHashMap<String, Object>();
        try {
            how.accept(now);
        } catch (RuntimeException | LinkageError unclear) {
            now.put("threw", true);
        }
        return now;
    }

    private void report(Order now, String by, Map<String, Object> got, Map<String, Object> expected) {
        // The two readings do not have all the same parts. Each one alone is held against everything that is wanted of it.
        var wrong = got.keySet().stream().filter(part -> by.equals("between") ? expected.containsKey(part) && !got.get(part).equals(expected.get(part))
                : !got.get(part).equals(expected.get(part))).toList();
        if (wrong.isEmpty()) return;
        failures++;
        LogUtils.getLogger().error("AF5 fresh resident FAILED order={} by={} moment={} {}", now, by, moment, wrong);
    }

    private void fixture(boolean holds, String otherwise) {
        if (holds) return;
        var text = "AF5 fresh resident FAILED fixture: " + otherwise;
        LogUtils.getLogger().error(text);
        helper.fail(text);
    }

    private boolean reloading() {
        return IGunOperator.fromLivingEntity(resident).getSynReloadState().getStateType().isReloading();
    }

    /** Magazine and chamber. */
    private int rounds() {
        var stack = resident.getMainHandItem();
        return stack.getItem() instanceof AbstractGunItem type ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : 0;
    }
}
