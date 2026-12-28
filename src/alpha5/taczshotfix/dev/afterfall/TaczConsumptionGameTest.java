package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.resource.index.CommonGunIndex;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import com.tacz.guns.util.time.GunTime;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameType;
import net.neoforged.fml.LogicalSide;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.wrapper.InvWrapper;

/**
 * TaCZ's own round counting next to a field magazine, and its shot events for real shots on the server. Afterfall
 * takes no rounds in any of this. There is no client, so nothing here shows what a single-player client adds.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class TaczConsumptionGameTest {
    /** Longer than any draw time expected in the default gun pack. */
    private static final int DRAWN = 80, FINISHED = 40, LOADED = 10;

    private TaczConsumptionGameTest() {}

    /** The search behind the native reload finds loose rounds once and never those inside a field magazine. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void taczReloadLeavesFieldMagazinesAlone(GameTestHelper helper) {
        isolated(helper);
        int checked = 0;
        for (var entry : TimelessAPI.getAllCommonGunIndex()) {
            var gun = GunItemBuilder.create().setId(entry.getKey()).build();
            var caliber = entry.getValue().getGunData().getAmmoId();
            if (!(gun.getItem() instanceof AbstractGunItem type) || TimelessAPI.getCommonAmmoIndex(caliber).isEmpty()) continue;
            var loose = AmmoItemBuilder.create().setId(caliber).setCount(5).build();
            var magazine = new ItemStack(BuiltInRegistries.ITEM.get(
                    ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, "field_magazine")));
            magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(loose.copyWithCount(4))));
            var store = new SimpleContainer(magazine.copy(), loose.copy());
            var what = " " + entry.getKey();

            helper.assertTrue(type.findAndExtractInventoryAmmo(new InvWrapper(store), gun, 9) == 5, "rounds found" + what);
            helper.assertTrue(store.getItem(1).isEmpty(), "loose rounds left" + what);
            helper.assertTrue(type.findAndExtractInventoryAmmo(new InvWrapper(store), gun, 9) == 0, "found twice" + what);
            helper.assertTrue(ItemStack.matches(store.getItem(0), magazine), "field magazine changed" + what);
            checked++;
        }
        helper.assertTrue(checked > 0, "no gun checked");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    @PrefixGameTestTemplate(false)
    public static void taczSingleShotIsReportedOnce(GameTestHelper helper) {
        shoot(helper, FireMode.SEMI, shot -> {
            helper.assertTrue(shot.used == 1, "rounds used " + shot);
            helper.assertTrue(shot.fires == 1, "fire events " + shot);
        });
    }

    /** One pull of the trigger, several rounds. Decides whether GunFireEvent counts rounds or pulls. */
    @GameTest(template = "empty", timeoutTicks = 200)
    @PrefixGameTestTemplate(false)
    public static void taczBurstReportsEveryRound(GameTestHelper helper) {
        shoot(helper, FireMode.BURST, shot -> {
            helper.assertTrue(shot.used > 1, "rounds used " + shot);
            helper.assertTrue(shot.fires == shot.used, "fire events " + shot);
        });
    }

    private static final class Shot {
        final String gun;
        int pulls, fires, posts, heard, client, used;

        Shot(String gun) { this.gun = gun; }

        void side(LogicalSide side) { if (side != LogicalSide.SERVER) client++; }

        @Override public String toString() {
            return gun + ": pulls=" + pulls + " fires=" + fires + " posts=" + posts + " heard=" + heard
                    + " client=" + client + " used=" + used;
        }
    }

    private static void shoot(GameTestHelper helper, FireMode mode, Consumer<Shot> check) {
        isolated(helper);
        var id = gun(helper, mode);
        var gun = GunItemBuilder.create().setId(id).setAmmoCount(LOADED).setAmmoInBarrel(true).setFireMode(mode).build();
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.moveTo(helper.absolutePos(new BlockPos(1, 2, 1)).getCenter());
        player.setItemInHand(InteractionHand.MAIN_HAND, gun);
        var operator = IGunOperator.fromLivingEntity(player);
        operator.initialData();
        operator.draw(player::getMainHandItem);
        helper.runAfterDelay(DRAWN, () -> fire(helper, player, operator, new Shot(id.toString()), check));
    }

    private static void fire(GameTestHelper helper, Player player, IGunOperator operator, Shot shot, Consumer<Shot> check) {
        // Without it TaCZ reports a successful shot but fires nothing. That would be a fault of this pretend player.
        helper.assertTrue(operator.getCacheProperty() != null, "test player has no gun properties, " + shot.gun);
        int before = rounds(player.getMainHandItem());
        Consumer<GunShootEvent> pull = event -> {
            if (event.getShooter() != player) return;
            shot.pulls++;
            shot.side(event.getLogicalSide());
        };
        Consumer<GunFireEvent> fire = event -> {
            if (event.getShooter() != player) return;
            shot.fires++;
            shot.side(event.getLogicalSide());
            if (heard(event)) shot.heard++;
        };
        Consumer<GunFirePostEvent> post = event -> {
            if (event.getShooter() != player) return;
            shot.posts++;
            shot.side(event.getLogicalSide());
        };
        NeoForge.EVENT_BUS.addListener(GunShootEvent.class, pull);
        NeoForge.EVENT_BUS.addListener(GunFireEvent.class, fire);
        NeoForge.EVENT_BUS.addListener(GunFirePostEvent.class, post);
        Runnable stop = () -> {
            NeoForge.EVENT_BUS.unregister(pull);
            NeoForge.EVENT_BUS.unregister(fire);
            NeoForge.EVENT_BUS.unregister(post);
        };
        ShootResult result;
        try {
            // Straight up, away from the other tests. The time is what a client in step with the server would send.
            result = operator.shoot(() -> -90f, () -> 0f, GunTime.nowMillis() - operator.getDataHolder().baseTimestamp);
        } catch (RuntimeException failure) {
            stop.run();
            throw failure;
        }
        if (result != ShootResult.SUCCESS) stop.run();
        helper.assertTrue(result == ShootResult.SUCCESS, shot.gun + " did not fire: " + result);
        // A burst goes on over the next ticks.
        helper.runAfterDelay(FINISHED, () -> {
            stop.run();
            shot.used = before - rounds(player.getMainHandItem());
            System.out.println("AF5 tacz shot " + shot);
            helper.assertTrue(shot.pulls == 1, "trigger events " + shot);
            helper.assertTrue(shot.posts == shot.fires && shot.client == 0, "events do not match " + shot);
            helper.assertTrue(shot.heard == shot.fires, "events the hearing rules let through " + shot);
            check.accept(shot);
            helper.succeed();
        });
    }

    /** Whether the adapter would report this event. NoiseWindow then merges those close together. */
    private static boolean heard(GunFireEvent event) {
        var outbreak = AfterfallConfig.ALPHA1_OUTBREAK;
        var logistics = AfterfallConfig.ALPHA5_LOGISTICS;
        boolean previousOutbreak = outbreak.get(), previousLogistics = logistics.get();
        try {
            outbreak.set(true);
            logistics.set(true);
            return TaczHearing.source(event).isPresent();
        } finally {
            outbreak.set(previousOutbreak);
            logistics.set(previousLogistics);
        }
    }

    private static int rounds(ItemStack stack) {
        var type = (AbstractGunItem) stack.getItem();
        return type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0);
    }

    /** The first plain magazine-fed gun by name with this mode. Scripts and charging would change what one pull does. */
    private static ResourceLocation gun(GameTestHelper helper, FireMode mode) {
        ResourceLocation found = null;
        for (var entry : TimelessAPI.getAllCommonGunIndex()) {
            var id = entry.getKey();
            if (plain(id, entry.getValue(), mode) && (found == null || id.compareTo(found) < 0)) found = id;
        }
        helper.assertTrue(found != null, "no plain gun with mode " + mode);
        return found;
    }

    private static boolean plain(ResourceLocation id, CommonGunIndex index, FireMode mode) {
        var data = index.getGunData();
        var stack = GunItemBuilder.create().setId(id).build();
        return unscripted(index) && data.getFireModeSet().contains(mode) && data.getChargeData(mode) == null
                && data.getBolt() == Bolt.CLOSED_BOLT && data.getAmmoAmount() >= LOADED
                && stack.getItem() instanceof AbstractGunItem type && !type.useInventoryAmmo(stack);
    }

    /**
     * Calls TaCZ's public getScript by name. It returns a class from a library inside the TaCZ JAR, which the game loads but
     * the compiler does not see. If the call fails, the test fails, so a gun with a script never counts as plain.
     */
    private static boolean unscripted(Object index) {
        try {
            return index.getClass().getMethod("getScript").invoke(index) == null;
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IllegalStateException("cannot tell whether this gun has a script", failure);
        }
    }

    private static void isolated(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
    }
}
