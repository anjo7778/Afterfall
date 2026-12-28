package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunReloadEvent;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.fml.LogicalSide;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * TaCZ keeps one operator for each entity, but TaczGuardWeapon remembers by itself whether it has initialized it. Anything else
 * that uses the same guard's gun later does not know that, and would initialize the operator again. Here this happens exactly
 * once, at the three worst moments of the guard's own reload: while the gun is being drawn, while the magazine is being fed and
 * while the reload is finishing. No round may be lost or doubled, and the ordinary adapter has to finish loading.
 *
 * <p>Nobody shoots and nobody has a target. The second initialization is TaCZ's own pair of calls, the one that the adapter and
 * every earlier check use. Needs {@link GuardReloadPace}, because TaCZ counts milliseconds.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class GuardOperatorCheck {
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    /** Ticks without any change at the end. */
    private static final int CALM = 40;

    private enum Moment { DRAWING, FEEDING, FINISHING }

    private final GameTestHelper helper;
    private final Moment moment;
    private final Responder guard;
    private final GuardWeapon weapon;
    private final ItemStack gun;
    private final IGunOperator operator;
    private final Object holder;
    private final int total;
    private final List<String> states = new ArrayList<>();
    /** Server ticks since the adapter was first asked to load. */
    private int age, again = -1, loaded = -1, reloads;
    private final Consumer<GunReloadEvent> reload = this::reloading;

    private GuardOperatorCheck(GameTestHelper helper, Moment moment) {
        this.helper = helper;
        this.moment = moment;
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        for (int x = 1; x <= 7; x++) for (int z = 1; z <= 7; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        var caliber = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId();
        guard = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
        guard.moveTo(helper.absolutePos(new BlockPos(4, 1, 4)).getBottomCenter());
        guard.setNoAi(true);
        guard.setItemSlot(EquipmentSlot.MAINHAND, GunItemBuilder.create().setId(GUN).setAmmoCount(1).setAmmoInBarrel(true).build());
        gun = guard.getMainHandItem();
        helper.assertTrue(helper.getLevel().addFreshEntity(guard), "no guard");
        weapon = GuardWeapon.of(guard).orElseThrow(() -> new IllegalStateException("TaCZ does not count an NPC's rounds"));
        var counted = weapon.gun(guard).orElseThrow();
        guard.setItemSlot(EquipmentSlot.OFFHAND, AmmoItemBuilder.create().setId(caliber)
                .setCount(counted.capacity() - counted.loaded()).build());
        operator = IGunOperator.fromLivingEntity(guard);
        holder = operator.getDataHolder();
        total = rounds() + hand();
        NeoForge.EVENT_BUS.addListener(GunReloadEvent.class, reload);
    }

    @GameTest(template = "dispatch", timeoutTicks = 600)
    @PrefixGameTestTemplate(false)
    public static void anotherUserOfTheGunWhileItIsDrawn(GameTestHelper helper) {
        start(helper, Moment.DRAWING);
    }

    @GameTest(template = "dispatch", timeoutTicks = 600)
    @PrefixGameTestTemplate(false)
    public static void anotherUserOfTheGunWhileItIsFed(GameTestHelper helper) {
        start(helper, Moment.FEEDING);
    }

    @GameTest(template = "dispatch", timeoutTicks = 600)
    @PrefixGameTestTemplate(false)
    public static void anotherUserOfTheGunWhileTheReloadFinishes(GameTestHelper helper) {
        start(helper, Moment.FINISHING);
    }

    private static void start(GameTestHelper helper, Moment moment) {
        helper.onEachTick(new GuardOperatorCheck(helper, moment)::tick);
    }

    private void tick() {
        if (loaded >= 0 && age > loaded + CALM) return;
        age++;
        // What a guard does while it loads: it asks in every tick until its hand is empty.
        if (hand() > 0) weapon.reload(guard);
        var state = operator.getSynReloadState().getStateType();
        if (states.isEmpty() || !states.getLast().equals(state.name())) states.add(state.name());
        if (again < 0 && now(state.name())) {
            again = age;
            // Another user of the same gun, which cannot see what the adapter remembers.
            var other = IGunOperator.fromLivingEntity(guard);
            helper.assertTrue(other == operator && other.getDataHolder() == holder, "not the same operator, " + state());
            other.initialData();
            other.draw(guard::getMainHandItem);
            states.add("AGAIN");
        }
        helper.assertTrue(guard.isAlive() && rounds() + hand() == total, total + " rounds became " + (rounds() + hand()) + ", " + state());
        helper.assertTrue(guard.getMainHandItem() == gun && IGunOperator.fromLivingEntity(guard) == operator
                && operator.getDataHolder() == holder, "another gun or operator, " + state());

        if (loaded < 0) {
            // After that a guard gives up and only tries again later.
            helper.assertTrue(age < GuardDuty.RELOAD, "not loaded within the guard's own limit, " + state());
            if (hand() > 0 || operator.getSynReloadState().getStateType().isReloading()) return;
            helper.assertTrue(again >= 0, "loaded before the second initialization, fault of this test, " + state());
            helper.assertTrue(rounds() == total, "hand empty, but the gun is not full, " + state());
            loaded = age;
            return;
        }
        helper.assertTrue(hand() == 0 && rounds() == total && !operator.getSynReloadState().getStateType().isReloading(),
                "changed after loading, " + state());
        if (age < loaded + CALM) return;
        NeoForge.EVENT_BUS.unregister(reload);
        System.out.println("AF5 guard operator again=" + moment + " at=" + again + " loaded=" + loaded + " reloads=" + reloads
                + " total=" + total + " states=" + states);
        guard.discard();
        age++;
        helper.succeed();
    }

    private boolean now(String state) {
        return switch (moment) {
            // The adapter has initialized the operator in the first tick and cannot have started a reload yet.
            case DRAWING -> {
                if (age < 3) yield false;
                helper.assertTrue(reloads == 0, "a reload has started already, fault of this test, " + state());
                yield true;
            }
            case FEEDING -> state.endsWith("_FEEDING");
            case FINISHING -> state.endsWith("_FINISHING");
        };
    }

    private void reloading(GunReloadEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER && event.getEntity() == guard) reloads++;
    }

    private int hand() {
        return guard.getOffhandItem().getCount();
    }

    /** Magazine and chamber. */
    private int rounds() {
        var type = (AbstractGunItem) guard.getMainHandItem().getItem();
        return type.getCurrentAmmoCount(guard.getMainHandItem()) + (type.hasBulletInBarrel(guard.getMainHandItem()) ? 1 : 0);
    }

    private String state() {
        return moment + ", age " + age + ", again at " + again + ", gun " + rounds() + ", hand " + hand() + ", reloads " + reloads
                + ", states " + states;
    }
}
