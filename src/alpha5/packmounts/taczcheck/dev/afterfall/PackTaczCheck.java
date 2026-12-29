package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.GunTabType;
import com.tacz.guns.api.item.IAmmo;
import com.tacz.guns.api.item.IAmmoBox;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The same rules with every gun and caliber of the real TaCZ build. The guns are those TaCZ puts into its creative tabs, with
 * their default attachments.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class PackTaczCheck {
    private static final int CHEST = 38;
    private static final ResourceLocation GUN = tacz("aug"), SIGHT = tacz("sight_exp3");

    private PackTaczCheck() {}

    private static ResourceLocation tacz(String name) {
        return ResourceLocation.fromNamespaceAndPath("tacz", name);
    }

    /** Every gun has a known class. The log lists the ones that count as compact, for a person to look at. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void everyGunHasAKnownSize(GameTestHelper helper) {
        isolated(helper);
        var sizes = new TreeMap<PackMounts.Size, Integer>();
        var seen = new HashSet<ResourceLocation>();
        // Everything is collected and logged before the first assertion, so that one run names every open class and gun.
        var classes = new TreeMap<String, List<String>>();
        var unknown = new ArrayList<String>();
        for (var gun : guns()) {
            var id = ((AbstractGunItem) gun.getItem()).getGunId(gun);
            var size = PackHost.current().size(gun);
            var kind = TaczPackHost.classOf(gun).orElse("no index");
            classes.computeIfAbsent(kind, each -> new ArrayList<>()).add(id.toString());
            seen.add(id);
            if (size.isEmpty()) {
                unknown.add(id + " class=\"" + kind + "\"");
                continue;
            }
            sizes.merge(size.get(), 1, Integer::sum);
            if (size.get() == PackMounts.Size.COMPACT) LogUtils.getLogger().info("AF5 pack compact {}", id);
        }
        LogUtils.getLogger().info("AF5 pack tabs {}", List.of(GunTabType.values()));
        classes.forEach((kind, ids) -> LogUtils.getLogger().info("AF5 pack class \"{}\" {}", kind, ids));
        helper.assertTrue(unknown.isEmpty(), "no size for " + unknown);
        var hidden = new ArrayList<String>();
        TimelessAPI.getAllCommonGunIndex().forEach(each -> {
            if (!seen.contains(each.getKey())) hidden.add(each.getKey() + " class=\"" + each.getValue().getType() + "\"");
        });
        int all = TimelessAPI.getAllCommonGunIndex().size();
        helper.assertTrue(seen.size() == all, seen.size() + " of " + all + " guns are in a tab, not " + hidden);
        helper.assertTrue(sizes.containsKey(PackMounts.Size.COMPACT) && sizes.containsKey(PackMounts.Size.LONG), "sizes " + sizes);
        LogUtils.getLogger().info("AF5 pack sizes {}", sizes);
        helper.succeed();
    }

    /** On the pack, saved with the player, and back in the hand by the ordinary actions. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void everyGunComesBackUnchanged(GameTestHelper helper) {
        playing(helper, player -> {
            var guns = new ArrayList<>(guns());
            guns.add(sighted(helper));
            for (var gun : guns) {
                var inventory = player.getInventory();
                inventory.clearContent();
                inventory.setItem(CHEST, TrialPacks.create(PackMounts.Pack.HEAVY));
                inventory.setItem(0, gun.copy());
                long weight = weight(player);
                move(helper, player, PackActions.Action.STOW);
                helper.assertTrue(inventory.getItem(0).isEmpty() && weight(player) == weight, "not stowed: " + gun.getComponentsPatch());
                var saved = new Inventory(player);
                saved.load(inventory.save(new ListTag()));
                var back = PackMounts.gun(saved.getItem(CHEST), 0);
                helper.assertTrue(ItemStack.matches(gun, back), "saving changed " + gun.getComponentsPatch() + " to " + back.getComponentsPatch());
                inventory.setItem(CHEST, saved.getItem(CHEST));
                move(helper, player, PackActions.Action.DRAW);
                helper.assertTrue(ItemStack.matches(gun, inventory.getItem(0)) && !PackMounts.loaded(inventory.getItem(CHEST)),
                        "came back as " + inventory.getItem(0).getComponentsPatch());
            }
            LogUtils.getLogger().info("AF5 pack guns kept={}", guns.size());
            helper.succeed();
        });
    }

    private static void move(GameTestHelper helper, ServerPlayer player, PackActions.Action action) {
        // Taken before the request, because the request may already change some of it.
        var state = state(player);
        PackActions.request(player, action, 0);
        helper.assertTrue(PackActions.active(player), action + " refused, " + state);
        for (int i = 0; i < PackActions.ticks(PackHost.current(), action); i++) PackActions.tick(player);
    }

    /** Every condition for which PackActions can refuse to stow or draw, and the gun it is about. */
    private static String state(ServerPlayer player) {
        var host = PackHost.current();
        var pack = host.read(player, host.packSlot());
        var hand = player.getMainHandItem();
        // While drawing, the gun is on the pack.
        var gun = hand.isEmpty() ? PackMounts.gun(pack, 0) : hand;
        var id = gun.getItem() instanceof AbstractGunItem item ? item.getGunId(gun).toString() : gun.toString();
        var kind = host.kind(pack);
        var size = host.size(gun);
        var operator = IGunOperator.fromLivingEntity(player);
        return "gun=" + id + " class=" + TaczPackHost.classOf(gun) + " size=" + size + " count=" + gun.getCount()
                + " inHand=" + !hand.isEmpty() + " pack=" + kind + " packLoaded=" + PackMounts.loaded(pack)
                + " mountRefusal=" + kind.map(each -> String.valueOf(PackMounts.refusal(pack, each, gun, size))).orElse("no pack")
                + " locked=" + host.locked(player) + " reload=" + operator.getSynReloadState().getStateType()
                + " bolting=" + operator.getSynIsBolting() + " drawCoolDown=" + operator.getSynDrawCoolDown()
                + " enabled=" + AfterfallConfig.ALPHA5_LOGISTICS.get() + " alreadyActive=" + PackActions.active(player)
                + " alive=" + player.isAlive() + " removed=" + player.isRemoved() + " spectator=" + player.isSpectator()
                + " sprinting=" + player.isSprinting() + " sleeping=" + player.isSleeping() + " using=" + player.isUsingItem()
                + " ownMenu=" + (player.containerMenu == player.inventoryMenu);
    }

    /** Chamber, magazine and a sight that is not the default one. */
    private static ItemStack sighted(GameTestHelper helper) {
        var type = AttachmentType.valueOf("SCOPE");
        var sights = new EnumMap<AttachmentType, ResourceLocation>(AttachmentType.class);
        sights.put(type, SIGHT);
        var gun = GunItemBuilder.create().setId(GUN).setAmmoCount(17).setAmmoInBarrel(true).putAllVirtualAttachment(sights).build().copy();
        var item = (AbstractGunItem) gun.getItem();
        helper.assertTrue(item.getCurrentAmmoCount(gun) == 17 && item.hasBulletInBarrel(gun) && SIGHT.equals(item.getAttachmentId(gun, type)),
                "the fixture has no chamber, rounds or sight: " + gun.getComponentsPatch());
        return gun;
    }

    /**
     * TaCZ must not find rounds in a box, or a reload in combat would skip the magazines. Loose rounds are the control.
     *
     * <p>TaCZ asks in two ways. canReload is the one before a reload and refuses guns that fire straight from the inventory.
     * hasInventoryAmmo is only for those and says no to every gun with a magazine, whatever the player carries.
     */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aReloadDoesNotSeeTheBox(GameTestHelper helper) {
        playing(helper, player -> {
            var fitted = GunItemBuilder.create().setId(GUN).setAmmoCount(0).build().copy();
            helper.assertTrue(!((AbstractGunItem) fitted.getItem()).useInventoryAmmo(fitted), GUN + " has no magazine");
            onlyLooseRoundsCount(helper, player, fitted);
            int direct = 0;
            for (var entry : TimelessAPI.getAllCommonGunIndex()) {
                var gun = GunItemBuilder.create().setId(entry.getKey()).setAmmoCount(0).build().copy();
                if (!((AbstractGunItem) gun.getItem()).useInventoryAmmo(gun)) continue;
                onlyLooseRoundsCount(helper, player, gun);
                direct++;
            }
            LogUtils.getLogger().info("AF5 pack box unseen by {} and {} guns fed from the inventory", GUN, direct);
            helper.succeed();
        });
    }

    /** Nothing, then the box, then one loose round beside it: only the last one may count, and only it may be taken. */
    private static void onlyLooseRoundsCount(GameTestHelper helper, ServerPlayer player, ItemStack gun) {
        var item = (AbstractGunItem) gun.getItem();
        var caliber = TimelessAPI.getCommonGunIndex(item.getGunId(gun)).orElseThrow().getGunData().getAmmoId();
        var loose = AmmoItemBuilder.create().setId(caliber).setCount(1).build().copy();
        helper.assertTrue(loose.getItem() instanceof IAmmo ammo && caliber.equals(ammo.getAmmoId(loose)), "the control is no round of " + caliber);
        var box = box(helper, loose, 30);
        helper.assertTrue(!(box.getItem() instanceof IAmmo) && !(box.getItem() instanceof IAmmoBox), "the box is TaCZ ammunition");

        var inventory = player.getInventory();
        inventory.clearContent();
        inventory.setItem(0, gun);
        // The same inventory that TaCZ asks the player for.
        var handler = player.getCapability(Capabilities.ItemHandler.ENTITY);
        helper.assertTrue(handler != null, "the pretend player has no inventory for TaCZ");
        helper.assertTrue(!finds(player, gun), "rounds without any, so this proves nothing, " + ammo(player, gun));
        inventory.setItem(9, box);
        helper.assertTrue(ItemStack.matches(handler.getStackInSlot(9), box), "TaCZ is not shown the box, so this proves nothing");
        helper.assertTrue(!finds(player, gun), "TaCZ finds rounds in the box, " + ammo(player, gun));
        helper.assertTrue(item.findAndExtractInventoryAmmo(handler, gun, 5) == 0 && ReserveBox.count(inventory.getItem(9)) == 30,
                "TaCZ takes rounds out of the box, " + ammo(player, gun));
        inventory.setItem(10, loose.copy());
        helper.assertTrue(finds(player, gun), "TaCZ does not find loose rounds either, so this proves nothing, " + ammo(player, gun));
        helper.assertTrue(item.findAndExtractInventoryAmmo(handler, gun, 5) == 1 && inventory.getItem(10).isEmpty()
                && ReserveBox.count(inventory.getItem(9)) == 30, "not exactly the loose round was taken, " + ammo(player, gun));
    }

    /** The question TaCZ itself asks for this kind of gun. */
    private static boolean finds(ServerPlayer player, ItemStack gun) {
        var item = (AbstractGunItem) gun.getItem();
        return item.useInventoryAmmo(gun) ? item.hasInventoryAmmo(player, gun, true) : item.canReload(player, gun);
    }

    private static String ammo(ServerPlayer player, ItemStack gun) {
        var item = (AbstractGunItem) gun.getItem();
        var data = TimelessAPI.getCommonGunIndex(item.getGunId(gun)).orElseThrow().getGunData();
        return "gun=" + item.getGunId(gun) + " ammo=" + data.getAmmoId() + " feed=" + data.getReloadData().getType()
                + " infinite=" + data.getReloadData().isInfinite() + " dummy=" + item.useDummyAmmo(gun)
                + " loaded=" + item.getCurrentAmmoCount(gun) + " of " + data.getAmmoAmount() + " canReload=" + item.canReload(player, gun)
                + " hasInventoryAmmo=" + item.hasInventoryAmmo(player, gun, true) + " slot9=" + player.getInventory().getItem(9)
                + " slot10=" + player.getInventory().getItem(10) + " " + player.getInventory().getItem(10).getComponentsPatch();
    }

    /** Every caliber through box and field magazine, with another one beside it. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void everyCaliberIsRepackedWithoutLoss(GameTestHelper helper) {
        playing(helper, player -> {
            var kinds = new HashSet<ResourceLocation>();
            TimelessAPI.getAllCommonGunIndex().forEach(each -> kinds.add(each.getValue().getGunData().getAmmoId()));
            var calibers = List.copyOf(kinds);
            helper.assertTrue(calibers.size() > 1, "needs two calibers");
            var inventory = player.getInventory();
            for (int i = 0; i < calibers.size(); i++) {
                var round = AmmoItemBuilder.create().setId(calibers.get(i)).setCount(1).build().copy();
                var other = AmmoItemBuilder.create().setId(calibers.get((i + 1) % calibers.size())).setCount(1).build().copy();
                inventory.clearContent();
                var magazine = new ItemStack(BuiltInRegistries.ITEM.get(PackMounts.id("field_magazine")));
                inventory.setItem(0, magazine);
                inventory.setItem(9, box(helper, other, 1));
                inventory.setItem(10, box(helper, round, 40));
                magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(round.copy())));
                int full = Math.min(FieldMagazine.CAPACITY, round.getMaxStackSize());
                PackActions.request(player, PackActions.Action.REFILL_HELD, 0);
                helper.assertTrue(PackActions.active(player) == full > 1, calibers.get(i) + " refused");
                for (int tick = 1; tick <= full * PackActions.REFILL_TICKS; tick++) {
                    PackActions.tick(player);
                    var inside = inventory.getItem(0).getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne();
                    helper.assertTrue(ItemStack.isSameItemSameComponents(inside, round)
                            && inside.getCount() + ReserveBox.count(inventory.getItem(10)) == 41
                            && ReserveBox.count(inventory.getItem(9)) == 1, calibers.get(i) + " lost, doubled or mixed after " + tick);
                }
                helper.assertTrue(ReserveBox.count(inventory.getItem(10)) == 41 - full && !PackActions.active(player),
                        calibers.get(i) + " not filled to " + full);
            }
            LogUtils.getLogger().info("AF5 pack calibers kept={}", calibers.size());
            helper.succeed();
        });
    }

    private static ItemStack box(GameTestHelper helper, ItemStack round, int count) {
        var box = ReserveBox.empty(0);
        // One at a time, because some calibers do not stack to this number.
        for (int i = 0; i < count; i++) ReserveBox.put(box, round.copy());
        helper.assertTrue(ReserveBox.count(box) == count, "box holds " + ReserveBox.count(box));
        return box;
    }

    private static List<ItemStack> guns() {
        var guns = new ArrayList<ItemStack>();
        for (var tab : GunTabType.values()) for (var gun : AbstractGunItem.fillItemCategory(tab)) guns.add(gun.copy());
        return guns;
    }

    private static long weight(ServerPlayer player) {
        var inventory = player.getInventory();
        var carried = new ArrayList<ItemStack>();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) carried.add(inventory.getItem(slot));
        return PackWeight.total(carried, PackHost.current()::grams);
    }

    private interface Case { void run(ServerPlayer player); }

    @SuppressWarnings("removal")
    private static void playing(GameTestHelper helper, Case what) {
        isolated(helper);
        var flag = AfterfallConfig.ALPHA5_LOGISTICS;
        boolean previous = flag.get();
        var player = helper.makeMockServerPlayerInLevel();
        try {
            flag.set(true);
            player.getInventory().clearContent();
            player.getInventory().selected = 0;
            what.run(player);
        } finally {
            flag.set(previous);
            PackActions.stop(player, "stopped");
            player.discard();
        }
    }

    private static void isolated(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        helper.assertTrue(PackHost.current() instanceof TaczPackHost, "another host");
    }
}
