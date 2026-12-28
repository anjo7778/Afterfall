package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunReloadEvent;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.LogicalSide;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The contract of {@link PreparedGuns}. Two tests use a stand-in for TaCZ, because only that can fail or be replaced on demand.
 * The third uses the real TaCZ and shows that asking disturbs neither its cooldown nor its reload. Nobody shoots.
 *
 * <p>Needs {@link GuardReloadPace}, because TaCZ counts milliseconds.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class PreparedGunsCheck {
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    /** Minecraft does not report a changed hand before an entity's first tick. Then ticks of calm at the end. */
    private static final int TICKED = 5, CALM = 40;

    private PreparedGunsCheck() {}

    /** Counts the calls, and can do something else during each. */
    private static final class StandIn implements PreparedGuns.Access {
        Object operator = new Object(), data = new Object();
        int initials, draws;
        Runnable duringInitial = () -> {}, duringDraw = () -> {};

        @Override public Object operator(Responder guard) { return operator; }
        @Override public Object data(Responder guard) { return data; }

        @Override public void initialData(Responder guard) {
            initials++;
            duringInitial.run();
        }

        @Override public void draw(Responder guard) {
            draws++;
            duringDraw.run();
        }
    }

    /** One guard with an ordinary item in its hand, and its own contract. */
    private static final class Case {
        final GameTestHelper helper;
        final String name;
        final Responder guard;
        final ItemStack gun = new ItemStack(Items.IRON_SWORD);
        final StandIn tacz = new StandIn();
        final PreparedGuns guns = new PreparedGuns(tacz);

        Case(GameTestHelper helper, int place, String name) {
            this.helper = helper;
            this.name = name;
            guard = soldier(helper, new BlockPos(1 + place % 4 * 2, 1, 1 + place / 4 * 2), gun);
            guns.listen();
        }

        void hold(ItemStack stack) { guard.setItemSlot(EquipmentSlot.MAINHAND, stack); }

        boolean prepare() { return guns.prepare(guard, gun); }

        boolean prepared() { return guns.preparedFor(guard, gun); }

        void calls(int count) {
            require(tacz.initials == count && tacz.draws == count, "calls " + tacz.initials + "/" + tacz.draws + " instead of " + count);
        }

        void require(boolean ok, String reason) { helper.assertTrue(ok, name + ": " + reason); }

        void end() {
            guns.close();
            if (!guard.isRemoved()) guard.discard();
        }
    }

    // Completion

    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void onlyAFinishedPreparationCounts(GameTestHelper helper) {
        floor(helper);
        var names = new String[] {"plain", "initial fails", "draw fails", "other gun", "gun left and returned", "other operator",
                "guard gone", "called again", "not in the hand"};
        var cases = new Case[names.length];
        for (int i = 0; i < names.length; i++) cases[i] = new Case(helper, i, names[i]);
        helper.runAfterDelay(TICKED, () -> {
            for (var each : cases) each.require(!each.prepared(), "prepared without any call");

            var plain = cases[0];
            plain.tacz.duringInitial = () -> plain.require(!plain.prepared(), "prepared before initialData returned");
            plain.tacz.duringDraw = () -> plain.require(!plain.prepared(), "prepared before draw returned");
            plain.require(plain.prepare() && plain.prepared(), "not prepared");
            plain.require(!plain.guns.preparedFor(plain.guard, plain.gun.copy()), "an equal gun counts");
            plain.require(!plain.guns.preparedFor(cases[1].guard, plain.gun), "another guard counts");
            plain.require(plain.prepare(), "not prepared any more");
            plain.calls(1);

            var initial = cases[1];
            initial.tacz.duringInitial = () -> { throw new IllegalStateException("wanted"); };
            fails(initial);
            initial.require(initial.tacz.draws == 0, "drawn after a failure");
            initial.tacz.duringInitial = () -> {};
            initial.require(initial.prepare() && initial.prepared(), "no second attempt");

            var draw = cases[2];
            draw.tacz.duringDraw = () -> { throw new IllegalStateException("wanted"); };
            fails(draw);
            draw.calls(1);

            var other = cases[3];
            other.tacz.duringDraw = () -> other.hold(new ItemStack(Items.STICK));
            refused(other, 1);
            other.hold(other.gun);
            other.require(!other.prepared(), "prepared once the gun is back");

            var back = cases[4];
            back.tacz.duringDraw = () -> {
                back.hold(new ItemStack(Items.STICK));
                back.hold(back.gun);
            };
            refused(back, 1);

            var operator = cases[5];
            operator.tacz.duringDraw = () -> operator.tacz.operator = new Object();
            refused(operator, 1);

            var gone = cases[6];
            gone.tacz.duringDraw = gone.guard::discard;
            refused(gone, 1);

            var again = cases[7];
            again.tacz.duringDraw = () -> again.require(!again.prepare(), "the inner call answered yes");
            again.require(again.prepare() && again.prepared(), "the outer call did not finish");
            again.calls(1);

            var absent = cases[8];
            absent.hold(new ItemStack(Items.STICK));
            refused(absent, 0);

            for (var each : cases) each.end();
            System.out.println("AF5 prepared completion cases=" + cases.length);
            helper.succeed();
        });
    }

    private static void fails(Case each) {
        boolean thrown = false;
        try {
            each.prepare();
        } catch (IllegalStateException wanted) {
            thrown = true;
        }
        each.require(thrown && !each.prepared() && each.guns.size() == 0, "a failure was hidden or left something behind");
    }

    private static void refused(Case each, int calls) {
        each.require(!each.prepare() && !each.prepared() && each.guns.size() == 0, "prepared, or something left behind");
        each.calls(calls);
    }

    // Invalidation

    @GameTest(template = "dispatch", timeoutTicks = 200)
    @PrefixGameTestTemplate(false)
    public static void aPreparationEndsForGood(GameTestHelper helper) {
        floor(helper);
        var names = new String[] {"stays", "left and returned at once", "equal gun for a tick", "operator for a tick",
                "data for a tick", "discarded", "unloaded", "other world"};
        var cases = new Case[names.length];
        for (int i = 0; i < names.length; i++) cases[i] = new Case(helper, i, names[i]);
        var stays = cases[0];
        var once = cases[1];
        var equal = cases[2];
        var operator = cases[3];
        var data = cases[4];
        var oldOperator = operator.tacz.operator;
        var oldData = data.tacz.data;

        helper.runAfterDelay(TICKED, () -> {
            for (var each : cases) each.require(each.prepare() && each.prepared(), "not prepared");
            // TaCZ changes a gun in place with every shot and reload. That is no departure.
            stays.gun.setDamageValue(3);

            once.hold(new ItemStack(Items.STICK));
            once.hold(once.gun);
            once.require(!once.prepared(), "still prepared");
            once.require(once.prepare() && once.prepared(), "cannot be prepared again");
            once.calls(2);

            equal.hold(equal.gun.copy());
            operator.tacz.operator = new Object();
            data.tacz.data = new Object();
            for (var each : new Case[] {equal, operator, data}) each.require(!each.prepared(), "still prepared");

            cases[5].guard.discard();
            cases[6].guard.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            var nether = helper.getLevel().getServer().getLevel(Level.NETHER);
            cases[7].require(nether != null, "no second world, fault of this test");
            var moved = cases[7].guard.changeDimension(new DimensionTransition(nether, new Vec3(8, 100, 8), Vec3.ZERO, 0, 0,
                    DimensionTransition.DO_NOTHING));
            cases[7].require(moved instanceof Responder && moved != cases[7].guard, "did not change the world, fault of this test");
            var there = (Responder) moved;
            cases[7].require(!cases[7].guns.preparedFor(there, there.getMainHandItem())
                    && !cases[7].guns.preparedFor(there, cases[7].gun), "prepared in the other world");
            there.discard();
            for (int i = 5; i < 8; i++) cases[i].require(!cases[i].prepared() && cases[i].guns.size() == 0, "still prepared or known");
        });
        helper.runAfterDelay(TICKED + 2, () -> {
            equal.hold(equal.gun);
            operator.tacz.operator = oldOperator;
            data.tacz.data = oldData;
            for (var each : new Case[] {equal, operator, data})
                each.require(!each.prepared() && each.guns.size() == 0, "prepared again without any call");
        });
        helper.runAfterDelay(TICKED + CALM, () -> {
            stays.require(stays.prepared() && stays.guns.size() == 1, "ended without a reason");
            stays.calls(1);
            once.require(once.prepared(), "the second preparation ended");
            for (var each : new Case[] {equal, operator, data}) {
                each.calls(1);
                each.require(!each.prepared(), "prepared again without any call");
            }
            for (var each : cases) each.end();
            System.out.println("AF5 prepared invalidation cases=" + cases.length);
            helper.succeed();
        });
    }

    // Real TaCZ

    private static final class Native {
        final GameTestHelper helper;
        final Responder guard;
        final ItemStack gun;
        final IGunOperator operator;
        final PreparedGuns guns;
        final int total;
        int age, calls, reloads, refusals, loaded = -1;
        final Consumer<GunReloadEvent> reload = event -> begun(event.getLogicalSide(), event.getEntity());

        Native(GameTestHelper helper) {
            this.helper = helper;
            var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
            guard = soldier(helper, new BlockPos(4, 1, 4),
                    GunItemBuilder.create().setId(GUN).setAmmoCount(1).setAmmoInBarrel(true).build());
            gun = guard.getMainHandItem();
            guard.setItemSlot(EquipmentSlot.OFFHAND,
                    AmmoItemBuilder.create().setId(data.getAmmoId()).setCount(data.getAmmoAmount() - 1).build());
            operator = IGunOperator.fromLivingEntity(guard);
            total = rounds() + hand();
            // The real calls, only counted.
            guns = new PreparedGuns(new PreparedGuns.Access() {
                @Override public Object operator(Responder guard) { return PreparedGuns.TACZ.operator(guard); }
                @Override public Object data(Responder guard) { return PreparedGuns.TACZ.data(guard); }

                @Override public void initialData(Responder guard) {
                    calls++;
                    PreparedGuns.TACZ.initialData(guard);
                }

                @Override public void draw(Responder guard) {
                    calls++;
                    PreparedGuns.TACZ.draw(guard);
                }
            });
            guns.listen();
            NeoForge.EVENT_BUS.addListener(GunReloadEvent.class, reload);
        }

        void tick() {
            if (guard.isRemoved()) return;
            if (++age <= TICKED) return;
            // The owner may ask for the preparation in every tick.
            helper.assertTrue(guns.prepare(guard, gun), "not prepared, " + state());
            for (int i = 0; i < 100; i++) helper.assertTrue(guns.preparedFor(guard, gun), "answer changed, " + state());
            helper.assertTrue(calls == 2, "TaCZ was called again, " + state());
            helper.assertTrue(rounds() + hand() == total && guard.getMainHandItem() == gun, "rounds or gun changed, " + state());

            boolean reloading = operator.getSynReloadState().getStateType().isReloading();
            if (loaded < 0) {
                if (hand() > 0 && !reloading) {
                    int before = reloads;
                    operator.reload();
                    if (reloads == before) refusals++;
                    // Prepared, but still being drawn. TaCZ has to refuse, and this contract must not hide that.
                    helper.assertTrue(age > TICKED + 1 || reloads == 0, "TaCZ reloads a gun that is still being drawn, " + state());
                }
                helper.assertTrue(age < TICKED + GuardDuty.RELOAD, "not loaded in time, " + state());
                if (hand() > 0 || reloading) return;
                loaded = age;
            }
            helper.assertTrue(hand() == 0 && rounds() == total && !reloading, "not full, or not at rest, " + state());
            if (age < loaded + CALM) return;
            helper.assertTrue(reloads == 1, "not one reload, " + state());
            NeoForge.EVENT_BUS.unregister(reload);
            guard.discard();
            helper.assertTrue(!guns.preparedFor(guard, gun) && guns.size() == 0, "prepared after the guard has gone");
            guns.close();
            System.out.println("AF5 prepared native calls=" + calls + " refused=" + refusals + " reloads=" + reloads + " total=" + total);
            helper.succeed();
        }

        void begun(LogicalSide side, Entity who) {
            if (side == LogicalSide.SERVER && who == guard) reloads++;
        }

        int hand() { return guard.getOffhandItem().getCount(); }

        /** Magazine and chamber. */
        int rounds() {
            var stack = guard.getMainHandItem();
            return stack.getItem() instanceof AbstractGunItem type
                    ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : -1;
        }

        String state() {
            return "age " + age + ", gun " + rounds() + ", hand " + hand() + ", calls " + calls + ", refused " + refusals
                    + ", reloads " + reloads + ", loaded at " + loaded;
        }
    }

    @GameTest(template = "dispatch", timeoutTicks = 600)
    @PrefixGameTestTemplate(false)
    public static void askingLeavesTaczAlone(GameTestHelper helper) {
        floor(helper);
        helper.onEachTick(new Native(helper)::tick);
    }

    private static void floor(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
    }

    private static Responder soldier(GameTestHelper helper, BlockPos at, ItemStack gun) {
        var guard = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
        guard.moveTo(helper.absolutePos(at).getBottomCenter());
        guard.setNoAi(true);
        guard.setItemSlot(EquipmentSlot.MAINHAND, gun);
        helper.assertTrue(helper.getLevel().addFreshEntity(guard), "no guard");
        return guard;
    }
}
