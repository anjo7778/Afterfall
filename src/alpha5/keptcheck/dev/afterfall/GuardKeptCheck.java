package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunReloadEvent;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import java.util.Comparator;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.fml.LogicalSide;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * GuardHiddenCheck showed that a guard whose chunk is hidden and returns at once draws its gun again and starts its reload over.
 * {@link KeptReloadWeapon} has to let TaCZ finish that reload. The chunk is handled exactly as there.
 *
 * <p>The other two tests are the limit of that: once the gun has left the hand, the running reload no longer belongs to it, and it
 * has to be drawn again. Nobody shoots. Needs {@link GuardReloadPace}, because TaCZ counts milliseconds.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class GuardKeptCheck {
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guard_kept", Comparator.comparingLong(ChunkPos::toLong));
    /** Distance of a ticket. With the near one the chunk stays loaded, but its entities stand still. */
    private static final int NEAR = 0, WIDE = 2;
    /** Ticks before the first request, inside the reload, standing still, of calm, and at most for drawing. */
    private static final int TICKED = 5, DEEP = 5, STILL = 5, CALM = 40, DRAWING = 100;
    /** One round in the magazine and one in the chamber. */
    private static final int LOADED = 2;

    /** What happens to the gun right after the return. */
    private enum Change {
        NONE,
        /** Another gun with equal data takes its place. Minecraft reports nothing. */
        COPY,
        /** It leaves the hand and returns within one tick. */
        PUT_BACK
    }

    private enum Stage { LOADING, SPAWNED, BEFORE, STANDING, AFTER, DRAWN, DONE }

    private final GameTestHelper helper;
    private final ServerLevel level;
    private final Change change;
    private final ChunkPos chunk;
    private final BlockPos at;
    private final PreparedGuns guns;
    private final KeptReloadWeapon weapon;
    private Responder guard;
    /** The other gun is the one that was replaced, if any. */
    private ItemStack gun, other = ItemStack.EMPTY;
    private int total;
    private Stage stage = Stage.LOADING;
    private int waited, deep, calm, initials, draws, reloads, leaves;
    private boolean drawing;

    private final Consumer<GunReloadEvent> reload = event -> {
        if (event.getLogicalSide() == LogicalSide.SERVER && event.getEntity() == guard) reloads++;
    };
    private final Consumer<EntityLeaveLevelEvent> leave = event -> {
        if (event.getEntity() == guard) leaves++;
    };

    private GuardKeptCheck(GameTestHelper helper, Change change) {
        this.helper = helper;
        this.change = change;
        level = helper.getLevel();
        // Far from the spawn point and from each other, so that only this test's tickets load it.
        chunk = new ChunkPos(400, 400 + 40 * change.ordinal());
        at = chunk.getBlockAt(5, -60, 5);
        // The real calls, only counted.
        guns = new PreparedGuns(new PreparedGuns.Access() {
            @Override public Object operator(Responder guard) { return PreparedGuns.TACZ.operator(guard); }
            @Override public Object data(Responder guard) { return PreparedGuns.TACZ.data(guard); }

            @Override public void initialData(Responder guard) {
                initials++;
                PreparedGuns.TACZ.initialData(guard);
            }

            @Override public void draw(Responder guard) {
                draws++;
                PreparedGuns.TACZ.draw(guard);
            }
        });
        weapon = new KeptReloadWeapon(guns);
    }

    // One batch each, so they run one after another. While one waits for its chunk, TaCZ's clock would go on for the others.
    @GameTest(template = "empty", batch = "guardkept1", timeoutTicks = 1200)
    @PrefixGameTestTemplate(false)
    public static void aReloadGoesOnWhenItsChunkReturnsAtOnce(GameTestHelper helper) {
        start(helper, Change.NONE);
    }

    @GameTest(template = "empty", batch = "guardkept2", timeoutTicks = 1200)
    @PrefixGameTestTemplate(false)
    public static void anotherGunDoesNotInheritTheReload(GameTestHelper helper) {
        start(helper, Change.COPY);
    }

    @GameTest(template = "empty", batch = "guardkept3", timeoutTicks = 1200)
    @PrefixGameTestTemplate(false)
    public static void aGunThatLeftTheHandIsDrawnAgain(GameTestHelper helper) {
        start(helper, Change.PUT_BACK);
    }

    private static void start(GameTestHelper helper, Change change) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        var check = new GuardKeptCheck(helper, change);
        check.level.getChunkSource().addRegionTicket(TICKET, check.chunk, WIDE, check.chunk);
        helper.onEachTick(check::tick);
    }

    private void enter(Stage next) {
        stage = next;
        waited = 0;
    }

    private void tick() {
        if (stage == Stage.DONE) return;
        waited++;
        if (stage != Stage.LOADING) {
            unchanged();
            require(!weapon.ready(guard) || prepared() && !busy(), "ready while loading or not prepared");
        }
        switch (stage) {
            case LOADING -> {
                require(waited < 600, "the chunk did not load");
                if (!level.areEntitiesLoaded(chunk.toLong()) || !level.isPositionEntityTicking(at)) return;
                spawn();
                enter(Stage.SPAWNED);
            }
            case SPAWNED -> {
                if (waited >= TICKED) enter(Stage.BEFORE);
            }
            case BEFORE -> {
                require(waited < GuardDuty.RELOAD, "no reload");
                require(hand() == total - LOADED, "TaCZ filled the gun before the chunk was hidden");
                weapon.reload(guard);
                if (!busy() || ++deep < DEEP) return;
                require(called(1) && prepared() && reloads == 1, "not prepared or reloaded once");
                // Leaves the chunk loaded, but lets its entities stand still, like at the edge of what a player loads.
                level.getChunkSource().addRegionTicket(TICKET, chunk, NEAR, chunk);
                level.getChunkSource().removeRegionTicket(TICKET, chunk, WIDE, chunk);
                enter(Stage.STANDING);
            }
            case STANDING -> {
                require(!level.isPositionEntityTicking(at) && present() && prepared() && leaves == 0, "not only standing still");
                if (waited < STILL) return;
                hideAndReturn();
                if (change != Change.NONE) exchange();
                enter(Stage.AFTER);
            }
            case AFTER -> after();
            case DRAWN -> {
                boolean ready = weapon.ready(guard);
                long left = IGunOperator.fromLivingEntity(guard).getSynDrawCoolDown();
                if (left > 0) drawing = true;
                require(!ready || drawing && left == 0, "ready while drawing");
                require(called(2) && reloads == 1, "drawn or reloaded again");
                require(waited < DRAWING, "never ready");
                if (ready) end();
            }
            case DONE -> { }
        }
    }

    private void spawn() {
        guard = Responder.Role.SOLDIER.type.get().create(level);
        guard.moveTo(at.getBottomCenter());
        guard.setNoAi(true);
        guard.setItemSlot(EquipmentSlot.MAINHAND,
                GunItemBuilder.create().setId(GUN).setAmmoCount(1).setAmmoInBarrel(true).build());
        gun = guard.getMainHandItem();
        helper.assertTrue(level.addFreshEntity(guard), "no guard");
        var counted = weapon.gun(guard).orElseThrow(() -> new IllegalStateException("TaCZ does not count an NPC's rounds"));
        var caliber = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId();
        guard.setItemSlot(EquipmentSlot.OFFHAND,
                AmmoItemBuilder.create().setId(caliber).setCount(counted.capacity() - counted.loaded()).build());
        total = rounds(gun) + hand();
        weapon.listen();
        NeoForge.EVENT_BUS.addListener(GunReloadEvent.class, reload);
        NeoForge.EVENT_BUS.addListener(EntityLeaveLevelEvent.class, leave);
    }

    /** All between two ticks of the level, which alone could remove the entities of a hidden chunk. As in GuardHiddenCheck. */
    private void hideAndReturn() {
        var chunks = level.getChunkSource();
        chunks.removeRegionTicket(TICKET, chunk, NEAR, chunk);
        poll(() -> !present(), "the chunk was not hidden, fault of this test");
        require(leaves == 1 && !guard.isRemoved() && !prepared() && !weapon.ready(guard), "removed, or still prepared while hidden");
        chunks.addRegionTicket(TICKET, chunk, WIDE, chunk);
        poll(() -> present() && level.isPositionEntityTicking(at), "the chunk did not return");
        unchanged();
        require(leaves == 1 && !guard.isRemoved() && !prepared() && guns.size() == 0, "not the plain return of the same guard");
        require(called(1) && reloads == 1 && busy() && hand() == total - LOADED, "no running reload after the return");
        System.out.println("AF5 kept " + change + " returned busy=" + busy() + " prepared=" + prepared() + " ready=" + weapon.ready(guard)
                + " hand=" + hand());
    }

    /** Here TaCZ still reports the old reload as running. It must not count for what is in the hand now. */
    private void exchange() {
        if (change == Change.COPY) {
            other = gun;
            gun = other.copy();
        } else guard.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        guard.setItemSlot(EquipmentSlot.MAINHAND, gun);
        unchanged();
        weapon.reload(guard);
        require(called(2) && prepared(), "kept the reload of a gun that had left the hand");
        require(!weapon.ready(guard), "ready right after drawing");
    }

    private void after() {
        boolean kept = change == Change.NONE;
        // The first shot's owner may ask at any time. It must not be able to draw into the reload either.
        if (kept && busy()) require(!weapon.prepare(guard), "prepared during a reload");
        // What a guard does while it loads: it asks in every tick until its hand is empty.
        if (hand() > 0) weapon.reload(guard);
        require(called(kept ? 1 : 2), kept ? "drawn during a reload" : "drawn more than once after the change");
        if (kept) require(!prepared() && !weapon.ready(guard) && reloads == 1, "prepared, ready or reloaded again without a request");
        if (hand() > 0 || busy()) {
            // After that a guard gives up and only tries again later.
            require(waited < GuardDuty.RELOAD, "not loaded within the guard's own limit");
            calm = 0;
            return;
        }
        if (++calm < CALM) return;
        require(rounds(gun) == total, "hand empty, but the gun is not full");
        require(reloads == (kept ? 1 : 2), "another number of reloads");
        System.out.println("AF5 kept " + change + " loaded calls=" + draws + " reloads=" + reloads + " total=" + total + " prepared="
                + prepared() + " ready=" + weapon.ready(guard));
        if (!kept) {
            require(weapon.ready(guard), "not ready after a complete reload");
            end();
            return;
        }
        // Nothing prepares a full gun by itself. When that should happen is not decided here.
        require(weapon.prepare(guard) && called(2) && prepared(), "cannot be prepared after the reload");
        require(!weapon.ready(guard), "ready right after drawing");
        enter(Stage.DRAWN);
    }

    /** Handles tickets and chunk tasks as the server does between two ticks. Never ticks the level. */
    private void poll(BooleanSupplier done, String failure) {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!done.getAsBoolean()) {
            require(System.nanoTime() - limit < 0, failure);
            if (!level.getChunkSource().pollTask()) LockSupport.parkNanos(100_000);
        }
    }

    private void end() {
        stage = Stage.DONE;
        NeoForge.EVENT_BUS.unregister(reload);
        NeoForge.EVENT_BUS.unregister(leave);
        weapon.close();
        guard.discard();
        level.getChunkSource().removeRegionTicket(TICKET, chunk, WIDE, chunk);
        System.out.println("AF5 kept " + change + " PASS calls=" + draws + " reloads=" + reloads);
        helper.succeed();
    }

    private int hand() { return guard.getOffhandItem().getCount(); }

    /** Magazine and chamber. */
    private static int rounds(ItemStack gun) {
        var type = (AbstractGunItem) gun.getItem();
        return type.getCurrentAmmoCount(gun) + (type.hasBulletInBarrel(gun) ? 1 : 0);
    }

    private boolean busy() { return IGunOperator.fromLivingEntity(guard).getSynReloadState().getStateType().isReloading(); }

    private boolean present() { return level.getEntity(guard.getUUID()) == guard; }

    private boolean prepared() { return guns.preparedFor(guard, gun); }

    private boolean called(int times) { return initials == times && draws == times; }

    private void unchanged() {
        require(guard.isAlive() && guard.getMainHandItem() == gun && rounds(gun) + hand() == total
                && (other.isEmpty() || rounds(other) == LOADED), "guard, gun or rounds changed");
    }

    private void require(boolean ok, String reason) {
        if (ok) return;
        var text = reason + ", " + change + " " + stage + " after " + waited + ", calls " + initials + "/" + draws + ", reloads " + reloads
                + ", known " + guns.size() + ", leaves " + leaves;
        if (guard != null && gun != null) text += ", gun " + rounds(gun) + ", hand " + hand() + ", busy " + busy() + ", prepared " + prepared()
                + ", drawing " + IGunOperator.fromLivingEntity(guard).getSynDrawCoolDown();
        helper.fail(text);
    }
}
