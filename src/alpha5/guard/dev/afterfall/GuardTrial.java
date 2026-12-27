package dev.afterfall;

import java.util.Comparator;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

/** The opt-in guard trial. Soldiers without an assignment are untouched. Only compiled with its own script. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class GuardTrial {
    private static final int RANGE = 12;

    private GuardTrial() {}

    @SubscribeEvent
    public static void joined(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel && event.getEntity() instanceof Responder guard) GuardGoal.attach(guard);
    }

    /** Before the rounds in the hand drop. They belong to the world then. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void died(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof Responder guard) || !(guard.level() instanceof ServerLevel)) return;
        var goal = GuardGoal.attach(guard);
        if (goal != null) goal.died();
    }

    /** Assigns the nearest soldier of a bell nearby to this barrel. The soldier brings its own gun. */
    @SubscribeEvent
    public static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("afterfall_guard")
                .requires(source -> source.hasPermission(3) && AfterfallConfig.ALPHA5_LOGISTICS.get())
                .then(Commands.argument("depot", BlockPosArgument.blockPos()).executes(context -> {
                    var source = context.getSource();
                    var pos = BlockPosArgument.getLoadedBlockPos(context, "depot");
                    if (!assign(source.getLevel(), pos)) {
                        source.sendFailure(Component.literal("Needs a barrel and a soldier on duty within " + RANGE + " blocks"));
                        return 0;
                    }
                    source.sendSuccess(() -> Component.literal("Guard assigned to depot " + pos.toShortString()), true);
                    return 1;
                })));
    }

    static boolean assign(ServerLevel level, BlockPos pos) {
        if (!(level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel)) return false;
        var soldier = level.getEntitiesOfClass(Responder.class, new AABB(pos).inflate(RANGE),
                        guard -> guard.role == Responder.Role.SOLDIER && guard.onDuty()
                                && guard.getRestrictCenter().closerThan(pos, RANGE)).stream()
                .min(Comparator.comparingDouble(guard -> guard.distanceToSqr(pos.getCenter())));
        soldier.ifPresent(guard -> GuardGoal.assign(guard, barrel));
        return soldier.isPresent();
    }
}
