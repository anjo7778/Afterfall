package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/**
 * Blocks a whole depot while one of its guards has a receipt that the depot does not know. The barrel then probably comes
 * from an older save and holds rounds that this guard already has, so no other guard may draw them either.
 *
 * <p>The block is a reservation in the depot's own ledger that belongs to nobody and promises more than any barrel holds.
 * GuardDepot needs no new rule for it, and it is saved with the stock. It never moves, creates or deletes a round. Only a
 * person can lift it.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class GuardHold {
    private static final UUID NOBODY = new UUID(0, 0);
    /** More than a barrel can hold, but small enough to be added to other reservations. */
    private static final int ALL = 1 << 30;
    private static final long FOREVER = Long.MAX_VALUE;
    /** A guard's post is at most 12 blocks from its depot, and a guard on duty at most 16 from its post. */
    private static final int REACH = 32;
    private static final int WAIT = 40;

    private GuardHold() {}

    /** Before the guard acts in this tick. A guard always reserves again right before it collects. */
    @SubscribeEvent
    public static void before(EntityTickEvent.Pre event) {
        if (!(event.getEntity() instanceof Responder guard) || !guard.isAlive() || !(guard.level() instanceof ServerLevel level)
                || !AfterfallConfig.ALPHA5_LOGISTICS.get()) return;
        var pos = depot(guard);
        if (pos == null || !level.hasChunkAt(pos) || !(level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel)) return;

        var ledger = GuardGoal.ledger(barrel);
        boolean known = blocked(ledger);
        boolean held = known || mismatched(guard, ledger)
                || guards(level, pos).stream().anyMatch(other -> mismatched(other, ledger));
        // A guard whose data has not been loaded yet could still have such a receipt. This block ends by itself.
        if (!held && loaded(level, pos)) return;

        var ammo = GuardWeapon.of(guard).flatMap(weapon -> weapon.gun(guard)).map(GuardWeapon.Gun::ammo).orElse("");
        var request = UUID.nameUUIDFromBytes(("hold " + ammo).getBytes(StandardCharsets.UTF_8));
        long now = level.getGameTime();
        var entries = new ArrayList<>(ledger.save());
        if (entries.stream().anyMatch(entry -> entry.request().equals(request)
                && (held ? entry.until() == FOREVER : entry.until() > now + 1))) return;
        entries.removeIf(entry -> entry.request().equals(request));
        entries.add(new GuardDepot.Entry(request, NOBODY, ammo, ALL, false, held ? FOREVER : now + WAIT));
        GuardGoal.write(barrel, new GuardDepot(pos.toShortString(), entries));
        if (held && !known) LogUtils.getLogger().warn("Depot {} does not know a receipt of one of its guards and is blocked. It may "
                + "still hold rounds a guard already has. Remove those, then use /afterfall_depot_settle", pos.toShortString());
    }

    @SubscribeEvent
    public static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("afterfall_depot_settle")
                .requires(source -> source.hasPermission(3) && AfterfallConfig.ALPHA5_LOGISTICS.get())
                .then(Commands.argument("depot", BlockPosArgument.blockPos()).executes(context -> {
                    var source = context.getSource();
                    var pos = BlockPosArgument.getLoadedBlockPos(context, "depot");
                    if (!settle(source.getLevel(), pos)) {
                        source.sendFailure(Component.literal("Needs a blocked barrel with its surroundings loaded"));
                        return 0;
                    }
                    source.sendSuccess(() -> Component.literal("Depot " + pos.toShortString()
                            + " serves its guards again, with the stock it has now"), true);
                    return 1;
                })));
    }

    /** A person has counted. The stock stays as it is, and guards with an unknown receipt accept the depot's record. */
    static boolean settle(ServerLevel level, BlockPos pos) {
        if (!(level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel) || !loaded(level, pos)) return false;
        var ledger = GuardGoal.ledger(barrel);
        if (!blocked(ledger)) return false;
        for (var guard : guards(level, pos)) if (mismatched(guard, ledger)) GuardGoal.assign(guard, barrel);
        GuardGoal.write(barrel, new GuardDepot(pos.toShortString(),
                ledger.save().stream().filter(entry -> !entry.guard().equals(NOBODY)).toList()));
        return true;
    }

    private static boolean blocked(GuardDepot ledger) {
        return ledger.save().stream().anyMatch(entry -> entry.guard().equals(NOBODY) && entry.until() == FOREVER);
    }

    /** A guard without a receipt is only older than its depot. Its rounds are lost, but the depot holds none twice. */
    private static boolean mismatched(Responder guard, GuardDepot ledger) {
        var tag = guard.getPersistentData().getCompound(GuardGoal.GUARD);
        return tag.hasUUID("last") && !tag.getUUID("last").equals(ledger.receipt(guard.getUUID()));
    }

    private static BlockPos depot(Responder guard) {
        var data = guard.getPersistentData();
        return data.contains(GuardGoal.GUARD, Tag.TAG_COMPOUND) ? BlockPos.of(data.getCompound(GuardGoal.GUARD).getLong("depot")) : null;
    }

    /** Without the dead, whose receipts are deleted before their bodies disappear. */
    private static List<Responder> guards(ServerLevel level, BlockPos pos) {
        return level.getEntitiesOfClass(Responder.class, new AABB(pos).inflate(REACH),
                guard -> guard.isAlive() && pos.equals(depot(guard)));
    }

    private static boolean loaded(ServerLevel level, BlockPos pos) {
        for (int x = pos.getX() - REACH >> 4; x <= pos.getX() + REACH >> 4; x++)
            for (int z = pos.getZ() - REACH >> 4; z <= pos.getZ() + REACH >> 4; z++)
                if (!level.areEntitiesLoaded(ChunkPos.asLong(x, z))) return false;
        return true;
    }
}
