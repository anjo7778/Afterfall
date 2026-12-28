package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.util.time.GunTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Whether an ID on a real TaCZ gun survives a shot, a native reload and changed attachments, and whether TaCZ does anything else
 * because of it. Every step runs with two equal guns at once, one with an ID and one without. Afterwards both have to be equal
 * in every respect except the ID. TaCZ does all the work, this class only starts it.
 *
 * <p>Needs a server at the normal tick rate, because TaCZ counts milliseconds.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class GunIdCheck {
    /** The gun and the two sights of row MT1. */
    private static final ResourceLocation GUN = tacz("aug"), FIRST = tacz("sight_exp3"), SECOND = tacz("sight_552");
    /** Ticks for drawing, for a shot to finish, and of calm after the reload. */
    private static final int DRAWN = 80, FINISHED = 40, CALM = 40;
    private static final int LOADED = 10, SPARE = 9;

    private GunIdCheck() {}

    // One shot by a player, handed to a guard, reloaded there, saved and loaded

    private static final class Shooter {
        final Player player;
        final Responder guard;
        int pulls, fires, posts;

        Shooter(GameTestHelper helper, int x, boolean marked) {
            player = helper.makeMockPlayer(GameType.SURVIVAL);
            player.moveTo(helper.absolutePos(new BlockPos(x, 3, 2)).getCenter());
            var gun = gun();
            if (marked) GunId.mark(gun);
            player.setItemInHand(InteractionHand.MAIN_HAND, gun);
            guard = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
            guard.moveTo(helper.absolutePos(new BlockPos(x, 1, 5)).getBottomCenter());
            guard.setNoAi(true);
            helper.assertTrue(helper.getLevel().addFreshEntity(guard), "no guard");
        }

        String events() { return pulls + "/" + fires + "/" + posts; }

        boolean reloading() {
            return !guard.getOffhandItem().isEmpty()
                    || IGunOperator.fromLivingEntity(guard).getSynReloadState().getStateType().isReloading();
        }
    }

    private static final class Course {
        final GameTestHelper helper;
        final Shooter marked, plain;
        final UUID id;
        final Consumer<GunShootEvent> pull = event -> of(event.getShooter()).forEach(each -> each.pulls++);
        final Consumer<GunFireEvent> fire = event -> of(event.getShooter()).forEach(each -> each.fires++);
        final Consumer<GunFirePostEvent> post = event -> of(event.getShooter()).forEach(each -> each.posts++);
        int age, calm;

        Course(GameTestHelper helper) {
            this.helper = helper;
            marked = new Shooter(helper, 2, true);
            plain = new Shooter(helper, 6, false);
            id = GunId.of(marked.player.getMainHandItem()).orElseThrow();
            for (var each : both()) {
                var operator = IGunOperator.fromLivingEntity(each.player);
                operator.initialData();
                operator.draw(each.player::getMainHandItem);
            }
        }

        List<Shooter> both() { return List.of(marked, plain); }

        Stream<Shooter> of(Object shooter) { return both().stream().filter(each -> each.player == shooter); }

        void tick() {
            age++;
            if (age < DRAWN) return;
            if (age == DRAWN) {
                shoot();
                return;
            }
            if (age < DRAWN + FINISHED) return;
            if (age == DRAWN + FINISHED) {
                handOver();
                return;
            }
            for (var each : both()) {
                helper.assertTrue(rounds(each.guard.getMainHandItem()) + each.guard.getOffhandItem().getCount() == LOADED + SPARE,
                        "rounds lost or doubled: " + each.guard.getMainHandItem() + " and " + each.guard.getOffhandItem());
                if (!each.guard.getOffhandItem().isEmpty()) GuardWeapon.of(each.guard).orElseThrow().reload(each.guard);
            }
            if (marked.reloading() || plain.reloading()) return;
            if (++calm < CALM) return;
            var gun = marked.guard.getMainHandItem();
            same(helper, "reload", id, gun, plain.guard.getMainHandItem());
            helper.assertTrue(rounds(gun) == LOADED + SPARE, "not reloaded, " + rounds(gun));

            var back = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
            back.load(marked.guard.saveWithoutId(new CompoundTag()));
            helper.assertTrue(ItemStack.matches(back.getMainHandItem(), gun), "saving changed the gun");
            same(helper, "save", id, back.getMainHandItem(), plain.guard.getMainHandItem());
            System.out.println("AF5 gun id shot=" + marked.events() + " reload=" + rounds(gun) + " kept, same as without");
            both().forEach(each -> each.guard.discard());
            helper.succeed();
        }

        private void shoot() {
            NeoForge.EVENT_BUS.addListener(GunShootEvent.class, pull);
            NeoForge.EVENT_BUS.addListener(GunFireEvent.class, fire);
            NeoForge.EVENT_BUS.addListener(GunFirePostEvent.class, post);
            for (var each : both()) {
                var operator = IGunOperator.fromLivingEntity(each.player);
                // Straight up, away from the other tests. The time is what a client in step with the server would send.
                var result = operator.shoot(() -> -90f, () -> 0f, GunTime.nowMillis() - operator.getDataHolder().baseTimestamp);
                helper.assertTrue(result == ShootResult.SUCCESS, (each == marked ? "with" : "without") + " ID: " + result);
            }
        }

        private void handOver() {
            NeoForge.EVENT_BUS.unregister(pull);
            NeoForge.EVENT_BUS.unregister(fire);
            NeoForge.EVENT_BUS.unregister(post);
            helper.assertTrue(marked.events().equals("1/1/1") && plain.events().equals("1/1/1"),
                    "events with " + marked.events() + ", without " + plain.events());
            same(helper, "shot", id, marked.player.getMainHandItem(), plain.player.getMainHandItem());
            helper.assertTrue(rounds(marked.player.getMainHandItem()) == LOADED, "not one round used");
            var caliber = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId();
            for (var each : both()) {
                // Not GuardHandover, only the same movement of the item.
                each.guard.setItemSlot(EquipmentSlot.MAINHAND, each.player.getMainHandItem().copy());
                each.player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                each.guard.setItemSlot(EquipmentSlot.OFFHAND, AmmoItemBuilder.create().setId(caliber).setCount(SPARE).build());
                helper.assertTrue(GuardWeapon.of(each.guard).isPresent(), "TaCZ does not count an NPC's rounds");
            }
        }
    }

    @GameTest(template = "dispatch", timeoutTicks = 1200)
    @PrefixGameTestTemplate(false)
    public static void anIdSurvivesAShotAndANativeReload(GameTestHelper helper) {
        isolated(helper);
        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        helper.onEachTick(new Course(helper)::tick);
    }

    // Attachments

    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void anIdSurvivesChangedAttachments(GameTestHelper helper) {
        isolated(helper);
        var type = AttachmentType.valueOf("SCOPE");
        var marked = gun();
        var plain = gun();
        var id = GunId.mark(marked);
        for (var sight : List.of(FIRST, SECOND)) {
            for (var each : List.of(marked, plain)) change(helper, each, "installAttachment", sight(sight));
            helper.assertTrue(sight.equals(attached(marked, type)), sight + " not installed, but " + attached(marked, type));
            same(helper, "install " + sight, id, marked, plain);
        }
        for (var each : List.of(marked, plain)) change(helper, each, "unloadAttachment", type);
        helper.assertTrue(!SECOND.equals(attached(marked, type)), SECOND + " still there");
        same(helper, "remove", id, marked, plain);
        System.out.println("AF5 gun id attachments kept, same as without");
        helper.succeed();
    }

    private static ResourceLocation attached(ItemStack gun, AttachmentType type) {
        return ((AbstractGunItem) gun.getItem()).getAttachmentId(gun, type);
    }

    /** By name, because the call report of TaCZ does not show this builder. */
    private static ItemStack sight(ResourceLocation id) {
        try {
            var type = Class.forName("com.tacz.guns.api.item.builder.AttachmentItemBuilder");
            var builder = type.getMethod("create").invoke(null);
            type.getMethod("setId", ResourceLocation.class).invoke(builder, id);
            return (ItemStack) type.getMethod("build").invoke(builder);
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IllegalStateException("AF5 gun id fixture: TaCZ builds attachments in another way", failure);
        }
    }

    /**
     * TaCZ's own method on the gun, by name, because the call report does not show it. The gun comes first, then the attachment
     * or its kind, and the registries wherever TaCZ asks for them.
     */
    private static void change(GameTestHelper helper, ItemStack gun, String name, Object what) {
        var registries = helper.getLevel().registryAccess();
        var methods = Arrays.stream(gun.getItem().getClass().getMethods())
                .filter(method -> method.getName().equals(name) && !method.isBridge()).toList();
        for (var method : methods) {
            var types = method.getParameterTypes();
            var values = new Object[types.length];
            int given = 0;
            boolean fits = true;
            for (int i = 0; i < types.length; i++) {
                if (types[i].isInstance(registries)) values[i] = registries;
                else if (given == 0 && types[i] == ItemStack.class) {
                    values[i] = gun;
                    given++;
                } else if (given == 1 && types[i].isInstance(what)) {
                    values[i] = what;
                    given++;
                } else fits = false;
            }
            if (!fits || given != 2) continue;
            try {
                method.invoke(gun.getItem(), values);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("AF5 gun id fixture: " + method + " failed", failure);
            }
            return;
        }
        throw new IllegalStateException("AF5 gun id fixture: no usable " + name + " among " + methods);
    }

    // What the ID is good for, and what not

    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void anIdTellsEqualGunsApartButNotCopies(GameTestHelper helper) {
        isolated(helper);
        var first = gun();
        var second = gun();
        helper.assertTrue(ItemStack.matches(first, second), "the guns are not equal");
        var id = GunId.mark(first);
        helper.assertTrue(GunId.mark(first).equals(id) && !GunId.mark(second).equals(id), "an ID was replaced or given twice");

        // One round less. The exact comparison of HandoverMatch fails, the ID still names the gun.
        var fired = first.copy();
        ((AbstractGunItem) fired.getItem()).setCurrentAmmoCount(fired, LOADED - 1);
        helper.assertTrue(rounds(fired) == LOADED && !ItemStack.matches(first, fired) && GunId.of(fired).orElseThrow().equals(id),
                "a changed gun is not recognized");
        // Both are the gun. The ID does not prevent a doubled gun, it only shows it.
        helper.assertTrue(Stream.of(first, second, fired).filter(each -> GunId.of(each).orElseThrow().equals(id)).count() == 2,
                "a copy has another ID");

        // TaCZ decides with this whether the gun in the hand is another one.
        var type = (AbstractGunItem) first.getItem();
        helper.assertTrue(type.isSame(first, gun()) && type.isSame(gun(), first), "TaCZ takes a gun with an ID for another gun");
        helper.assertTrue(ItemStack.matches(GunId.without(first), gun()), "something is left after removing the ID");

        var refused = false;
        try {
            GunId.mark(new ItemStack(Items.ARROW));
        } catch (IllegalArgumentException expected) {
            refused = true;
        }
        helper.assertTrue(refused, "marked something that stacks");
        helper.succeed();
    }

    /** The ID is still there, and nothing else differs from the gun without one. */
    private static void same(GameTestHelper helper, String step, UUID id, ItemStack marked, ItemStack plain) {
        helper.assertTrue(GunId.of(marked).filter(id::equals).isPresent(), step + ": the ID is gone");
        helper.assertTrue(GunId.of(plain).isEmpty(), step + ": the other gun got an ID");
        helper.assertTrue(ItemStack.matches(GunId.without(marked), plain),
                step + ": with ID " + marked.getComponentsPatch() + ", without " + plain.getComponentsPatch());
    }

    private static ItemStack gun() {
        var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
        if (data.getAmmoAmount() < LOADED + SPARE || !data.getFireModeSet().contains(FireMode.SEMI) || data.hasHeatData())
            throw new IllegalStateException("AF5 gun id fixture: " + GUN + " does not suit this test");
        var gun = GunItemBuilder.create().setId(GUN).setAmmoCount(LOADED).setAmmoInBarrel(true).setFireMode(FireMode.SEMI).build().copy();
        if (rounds(gun) != LOADED + 1) throw new IllegalStateException("AF5 gun id fixture: " + rounds(gun) + " rounds");
        return gun;
    }

    /** Magazine and chamber. */
    private static int rounds(ItemStack stack) {
        var type = (AbstractGunItem) stack.getItem();
        return type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0);
    }

    private static ResourceLocation tacz(String name) {
        return ResourceLocation.fromNamespaceAndPath("tacz", name);
    }

    private static void isolated(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
    }
}
