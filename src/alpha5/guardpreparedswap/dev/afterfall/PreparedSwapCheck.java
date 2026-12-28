package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Two faults of {@link PreparedGuns} as it was first submitted for row GP1. It drew a gun that nobody had asked for if
 * something changed the hand inside initialData. And a late request for another gun ended the preparation of the current one,
 * so that the next request would have started TaCZ over. Uses a stand-in for TaCZ, because the real one offers no such moment
 * on demand.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class PreparedSwapCheck {
    /** Minecraft does not report a changed hand before an entity's first tick. */
    private static final int TICKED = 5;

    private PreparedSwapCheck() {}

    private static final class Case implements PreparedGuns.Access {
        final GameTestHelper helper;
        final String name;
        final Responder guard;
        final ItemStack gun = new ItemStack(Items.IRON_SWORD);
        final PreparedGuns guns = new PreparedGuns(this);
        final Object data = new Object();
        Object operator = new Object();
        Runnable during = () -> {};
        int initials, draws;

        Case(GameTestHelper helper, int place, String name) {
            this.helper = helper;
            this.name = name;
            guard = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
            guard.moveTo(helper.absolutePos(new BlockPos(1 + place % 3 * 2, 1, 1 + place / 3 * 2)).getBottomCenter());
            guard.setNoAi(true);
            hold(gun);
            helper.assertTrue(helper.getLevel().addFreshEntity(guard), "no guard");
            guns.listen();
        }

        @Override public Object operator(Responder guard) { return operator; }
        @Override public Object data(Responder guard) { return data; }

        @Override public void initialData(Responder guard) {
            initials++;
            during.run();
        }

        @Override public void draw(Responder guard) {
            draws++;
            require(guard.getMainHandItem() == gun, "drew " + guard.getMainHandItem() + ", which nobody asked for");
        }

        void hold(ItemStack stack) { guard.setItemSlot(EquipmentSlot.MAINHAND, stack); }

        void require(boolean ok, String reason) {
            helper.assertTrue(ok, name + ": " + reason + ", calls " + initials + "/" + draws);
        }

        /** Stopped between both calls, with nothing left behind. */
        void stopped() {
            require(!guns.prepare(guard, gun) && !guns.preparedFor(guard, gun) && guns.size() == 0, "prepared, or something left behind");
            require(initials == 1 && draws == 0, "drawn after the change");
        }

        /** Once everything is as before, only a new preparation helps. */
        void recovers() {
            during = () -> {};
            require(!guns.preparedFor(guard, gun), "prepared without a new call");
            require(guns.prepare(guard, gun) && guns.preparedFor(guard, gun) && initials == 2 && draws == 1, "cannot be prepared again");
        }
    }

    private static void floor(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
    }

    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aLateRequestLeavesTheCurrentGunAlone(GameTestHelper helper) {
        floor(helper);
        var current = new Case(helper, 0, "current gun");
        var departed = new Case(helper, 1, "departed gun");
        helper.runAfterDelay(TICKED, () -> {
            // The guard had another gun before, and a request for that one arrives late.
            var former = new ItemStack(Items.STONE_SWORD);
            current.hold(former);
            current.hold(current.gun);
            current.require(current.guns.prepare(current.guard, current.gun), "not prepared");
            var late = new ItemStack[] {former, current.gun.copy(), new ItemStack(Items.STICK), ItemStack.EMPTY};
            for (var stack : late) {
                current.require(!current.guns.prepare(current.guard, stack) && !current.guns.preparedFor(current.guard, stack),
                        "a late request for " + stack + " was accepted");
                current.require(current.guns.preparedFor(current.guard, current.gun) && current.guns.size() == 1,
                        "a late request for " + stack + " ended the current preparation");
            }
            // The next ordinary request must not start TaCZ over.
            current.require(current.guns.prepare(current.guard, current.gun) && current.initials == 1 && current.draws == 1,
                    "TaCZ was called again");

            // The other way round, a preparation that is really over is not kept. No event reports the equal copy.
            departed.require(departed.guns.prepare(departed.guard, departed.gun), "not prepared");
            departed.hold(departed.gun.copy());
            departed.require(!departed.guns.prepare(departed.guard, departed.gun) && departed.guns.size() == 0,
                    "a request kept a preparation that is over");
            departed.hold(departed.gun);
            departed.require(!departed.guns.preparedFor(departed.guard, departed.gun) && departed.initials == 1 && departed.draws == 1,
                    "prepared again without any call");

            for (var each : new Case[] {current, departed}) {
                each.guns.close();
                each.guard.discard();
            }
            System.out.println("AF5 prepared late requests=" + late.length + " current kept");
            helper.succeed();
        });
    }

    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void nothingIsDrawnAfterAChangeDuringInitialData(GameTestHelper helper) {
        floor(helper);
        var names = new String[] {"another item stays", "an equal gun stays", "another item and back", "another operator",
                "the guard is gone", "an equal gun and back"};
        var cases = new Case[names.length];
        for (int i = 0; i < names.length; i++) cases[i] = new Case(helper, i, names[i]);
        helper.runAfterDelay(TICKED, () -> {
            var other = cases[0];
            other.during = () -> other.hold(new ItemStack(Items.STICK));
            other.stopped();
            other.hold(other.gun);
            other.recovers();

            var equal = cases[1];
            equal.during = () -> equal.hold(equal.gun.copy());
            equal.stopped();
            equal.hold(equal.gun);
            equal.recovers();

            var back = cases[2];
            back.during = () -> {
                back.hold(new ItemStack(Items.STICK));
                back.hold(back.gun);
            };
            back.stopped();
            back.recovers();

            var operator = cases[3];
            var old = operator.operator;
            operator.during = () -> operator.operator = new Object();
            operator.stopped();
            operator.operator = old;
            operator.recovers();

            var gone = cases[4];
            gone.during = gone.guard::discard;
            gone.stopped();

            // Nobody can notice this one. It is harmless here, because the draw comes afterwards and draws the right gun.
            var unseen = cases[5];
            unseen.during = () -> {
                unseen.hold(unseen.gun.copy());
                unseen.hold(unseen.gun);
            };
            boolean prepared = unseen.guns.prepare(unseen.guard, unseen.gun);
            unseen.require(prepared == unseen.guns.preparedFor(unseen.guard, unseen.gun), "two different answers");

            for (var each : cases) {
                each.guns.close();
                if (!each.guard.isRemoved()) each.guard.discard();
            }
            System.out.println("AF5 prepared swap stopped=5 unseen=" + prepared);
            helper.succeed();
        });
    }
}
