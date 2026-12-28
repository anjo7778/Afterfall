package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunReloadEvent;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import java.util.Comparator;
import java.util.List;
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
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * A chunk that is hidden and returns before Minecraft removes its entities. The guard then leaves the world for Minecraft's
 * events, but the same object comes back and no event reports its return. {@link PreparedGuns} has to forget it all the same.
 *
 * <p>Minecraft hides a chunk while it handles tickets, and removes the entities only at the end of a level's tick. This test
 * runs between two ticks and handles the tickets itself, so nothing can be removed in between and no luck is needed.
 *
 * <p>Two guards stand in that chunk, one with the test adapter {@link PreparedGuardWeapon}, one with the ordinary
 * {@link TaczGuardWeapon} for comparison. It happens once during their reload and once with full guns. Nobody shoots.
 * Needs {@link GuardReloadPace}, because TaCZ counts milliseconds.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class GuardHiddenCheck {
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guard_hidden", Comparator.comparingLong(ChunkPos::toLong));
    /** Far from the spawn point and from other tests, so that only this test's tickets load it. */
    private static final ChunkPos CHUNK = new ChunkPos(400, 400);
    private static final BlockPos AT = CHUNK.getBlockAt(5, -60, 5);
    /** Distance of a ticket. With the near one the chunk stays loaded, but its entities stand still. */
    private static final int NEAR = 0, WIDE = 2;
    /**
     * Ticks before the first request, ticks inside the reload, ticks standing still, ticks of calm. A guard that ticks looks up
     * blocks, and each look keeps its chunk loaded for a moment. That has to run out before the chunk can be hidden at all.
     */
    private static final int TICKED = 5, DEEP = 5, STILL = 5, CALM = 40;

    private enum Stage { LOADING, SPAWNED, ACTING, STANDING, RESTING, DONE }

    /** One guard with its own adapter. */
    private final class Person {
        final String name;
        final GuardWeapon weapon;
        final Responder guard;
        final ItemStack gun;
        final int total;
        int reloads, leaves, joins;
        /** What was already true when others heard that the guard had left. */
        boolean removed, answered;

        Person(String name, GuardWeapon weapon, BlockPos at) {
            this.name = name;
            this.weapon = weapon;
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
            total = rounds() + hand();
        }

        int hand() { return guard.getOffhandItem().getCount(); }

        /** Magazine and chamber. */
        int rounds() {
            var type = (AbstractGunItem) gun.getItem();
            return type.getCurrentAmmoCount(gun) + (type.hasBulletInBarrel(gun) ? 1 : 0);
        }

        boolean busy() { return IGunOperator.fromLivingEntity(guard).getSynReloadState().getStateType().isReloading(); }

        boolean present() { return level.getEntity(guard.getUUID()) == guard; }

        String state() {
            return name + " gun " + rounds() + " hand " + hand() + " busy " + busy() + " reloads " + reloads + " leaves " + leaves
                    + " joins " + joins + " removed " + guard.getRemovalReason();
        }
    }

    private final GameTestHelper helper;
    private final ServerLevel level;
    private final PreparedGuns guns;
    private Person sole, ordinary;
    private List<Person> all = List.of();
    private Stage stage = Stage.LOADING;
    private int waited, deep, calm, initials, draws, returns;

    private final Consumer<GunReloadEvent> reload = event -> {
        if (event.getLogicalSide() != LogicalSide.SERVER) return;
        for (var each : all) if (event.getEntity() == each.guard) each.reloads++;
    };
    private final Consumer<EntityLeaveLevelEvent> leave = event -> {
        for (var each : all) if (event.getEntity() == each.guard) {
            each.leaves++;
            each.removed = each.guard.isRemoved();
            each.answered = prepared();
        }
    };
    private final Consumer<EntityJoinLevelEvent> join = event -> {
        for (var each : all) if (event.getEntity() == each.guard) each.joins++;
    };

    private GuardHiddenCheck(GameTestHelper helper) {
        this.helper = helper;
        level = helper.getLevel();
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
    }

    @GameTest(template = "empty", timeoutTicks = 1200)
    @PrefixGameTestTemplate(false)
    public static void aChunkThatReturnsAtOnceEndsThePreparation(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        var check = new GuardHiddenCheck(helper);
        check.level.getChunkSource().addRegionTicket(TICKET, CHUNK, WIDE, CHUNK);
        helper.onEachTick(check::tick);
    }

    private void enter(Stage next) {
        stage = next;
        waited = 0;
    }

    private void tick() {
        if (stage == Stage.DONE) return;
        waited++;
        if (stage != Stage.LOADING) unchanged();
        switch (stage) {
            case LOADING -> {
                require(waited < 600, "the chunk did not load");
                if (!level.areEntitiesLoaded(CHUNK.toLong()) || !level.isPositionEntityTicking(AT)) return;
                sole = new Person("sole", new PreparedGuardWeapon(guns), AT);
                ordinary = new Person("ordinary", new TaczGuardWeapon(), AT.offset(4, 0, 0));
                all = List.of(sole, ordinary);
                guns.listen();
                NeoForge.EVENT_BUS.addListener(GunReloadEvent.class, reload);
                NeoForge.EVENT_BUS.addListener(EntityLeaveLevelEvent.class, leave);
                NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, join);
                enter(Stage.SPAWNED);
            }
            case SPAWNED -> {
                if (waited >= TICKED) enter(Stage.ACTING);
            }
            case ACTING -> act();
            case STANDING -> {
                // Only the entities stand still. Minecraft reports no departure, so the preparation has to stay.
                require(!level.isPositionEntityTicking(AT) && sole.present() && ordinary.present(), "not only standing still");
                require(sole.leaves == returns && prepared() && guns.size() == 1, "ended without a departure");
                if (waited < STILL) return;
                hideAndReturn();
                enter(returns == 1 ? Stage.ACTING : Stage.RESTING);
            }
            case RESTING -> {
                // Nothing prepares a full gun by itself. When that should happen is not decided here.
                require(!prepared() && guns.size() == 0 && initials == 2 && draws == 2, "prepared again without a request");
                if (waited < CALM) return;
                require(guns.prepare(sole.guard, sole.gun) && prepared() && initials == 3 && draws == 3, "cannot be prepared again");
                end();
            }
            case DONE -> { }
        }
    }

    private void act() {
        // What a guard does while it loads: it asks in every tick until its hand is empty.
        for (var each : all) if (each.hand() > 0) each.weapon.reload(each.guard);
        require(initials == draws && draws <= returns + 1, "prepared more than once");
        if (returns == 0) {
            require(waited < GuardDuty.RELOAD, "no reload");
            for (var each : all) require(each.hand() == each.total - 2, "TaCZ filled the gun before the chunk was hidden");
            if (!sole.busy() || !ordinary.busy() || ++deep < DEEP) return;
            require(draws == 1 && prepared() && sole.reloads == 1 && ordinary.reloads == 1, "not prepared or reloaded once");
            stand();
            return;
        }
        for (var each : all) if (each.hand() > 0 || each.busy()) {
            // After that a guard gives up and only tries again later.
            require(waited < GuardDuty.RELOAD, "not loaded within the guard's own limit");
            calm = 0;
            return;
        }
        if (++calm < CALM) return;
        for (var each : all) require(each.rounds() == each.total, "hand empty, but the gun is not full");
        require(draws == 2 && prepared() && guns.size() == 1, "not prepared once after the return");
        System.out.println("AF5 hidden loaded calls=" + draws + " soleReloads=" + sole.reloads + " ordinaryReloads=" + ordinary.reloads
                + " total=" + sole.total + "+" + ordinary.total);
        stand();
    }

    /** Leaves the chunk loaded, but lets its entities stand still, like at the edge of what a player loads. */
    private void stand() {
        level.getChunkSource().addRegionTicket(TICKET, CHUNK, NEAR, CHUNK);
        level.getChunkSource().removeRegionTicket(TICKET, CHUNK, WIDE, CHUNK);
        enter(Stage.STANDING);
    }

    /** All between two ticks of the level, which alone could remove the entities of a hidden chunk. */
    private void hideAndReturn() {
        var chunks = level.getChunkSource();
        int calls = draws, sum = sole.reloads + ordinary.reloads;
        returns++;

        chunks.removeRegionTicket(TICKET, CHUNK, NEAR, CHUNK);
        poll(() -> !sole.present() && !ordinary.present(), "the chunk was not hidden, fault of this test");
        for (var each : all) require(each.leaves == returns && !each.removed && !each.guard.isRemoved(),
                "removed, or another order of events");
        // Gone when others hear of the departure, and not only because the guard cannot be found.
        require(!sole.answered && !prepared() && guns.size() == 0, "still prepared while hidden");

        chunks.addRegionTicket(TICKET, CHUNK, WIDE, CHUNK);
        poll(() -> sole.present() && ordinary.present() && level.isPositionEntityTicking(AT), "the chunk did not return");
        unchanged();
        for (var each : all) require(each.leaves == returns && each.joins == 0 && !each.guard.isRemoved(),
                "not the plain return of the same guard");
        require(!prepared() && guns.size() == 0, "prepared again by the return alone");
        require(draws == calls && initials == calls && sole.reloads + ordinary.reloads == sum, "TaCZ was called meanwhile");
        System.out.println("AF5 hidden return=" + returns + " same=true leaves=" + sole.leaves + " joins=" + sole.joins
                + " removed=" + sole.guard.isRemoved() + " prepared=" + prepared() + " known=" + guns.size());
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
        NeoForge.EVENT_BUS.unregister(join);
        guns.close();
        for (var each : all) each.guard.discard();
        level.getChunkSource().removeRegionTicket(TICKET, CHUNK, WIDE, CHUNK);
        System.out.println("AF5 hidden PASS returns=" + returns + " calls=" + draws);
        helper.succeed();
    }

    private boolean prepared() {
        return guns.preparedFor(sole.guard, sole.gun);
    }

    private void unchanged() {
        for (var each : all) require(each.guard.isAlive() && each.guard.getMainHandItem() == each.gun
                && each.rounds() + each.hand() == each.total, "guard, gun or rounds changed");
    }

    private void require(boolean ok, String reason) {
        if (ok) return;
        var text = new StringBuilder(reason + ", " + stage + " after " + waited + ", returns " + returns + ", calls " + initials + "/"
                + draws + ", known " + guns.size());
        for (var each : all) text.append(", ").append(each.state());
        helper.fail(text.toString());
    }
}
