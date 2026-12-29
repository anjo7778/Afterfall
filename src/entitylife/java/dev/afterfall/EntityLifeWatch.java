package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/**
 * Compiled only by tools/alpha3-entity-life.init.gradle, next to the unchanged visits of the same-save check. For every
 * entity that came from the save, and for every item on the ground, it logs how it ended: the code that removed it, the
 * block or item it left, and the stack it merged into. entity_life.py matches these lines with the saves by UUID.
 *
 * <p>It only reads. Nothing is spawned, moved, kept, loaded or changed. Entities that merely unload are not logged.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class EntityLifeWatch {
    private static final int PART = Integer.getInteger("afterfall.growthPart", 0);
    private static final int MAX_LINES = 5000;
    private static final int FRAMES = 5;
    private static final String[] SKIPPED = {"java.", "jdk.", "dev.afterfall.", "net.neoforged.", "net.minecraft.server.",
            "net.minecraft.world.level.entity.", "net.minecraft.world.entity.Entity"};
    // Server thread only. One process opens one world.
    private static final Set<UUID> LOADED = new HashSet<>();
    /** The content of each item entity as last seen. A merged stack is already empty when its entity ends. */
    private static final Map<UUID, ItemStack> KNOWN = new HashMap<>();
    private static int lines;
    private static boolean full;

    private EntityLifeWatch() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void joined(EntityJoinLevelEvent event) {
        if (!watched(event.getLevel())) return;
        var entity = event.getEntity();
        if (event.loadedFromDisk()) LOADED.add(entity.getUUID());
        var kind = event.loadedFromDisk() ? "load" : "join";
        if (entity instanceof ItemEntity item) {
            var stack = item.getItem().copy();
            KNOWN.put(item.getUUID(), stack);
            write(kind, item, " item=" + id(stack) + " count=" + stack.getCount() + " age=" + item.getAge()
                    + " lifespan=" + item.lifespan);
        } else if (entity instanceof FallingBlockEntity && event.loadedFromDisk()) {
            write(kind, entity, "");
        }
    }

    @SubscribeEvent
    public static void left(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !watched(level)) return;
        var entity = event.getEntity();
        var reason = entity.getRemovalReason();
        if (reason == null || !reason.shouldDestroy()) return; // Unloaded or saved, not ended.
        boolean loaded = LOADED.remove(entity.getUUID());
        if (entity instanceof ItemEntity item) {
            var had = KNOWN.remove(item.getUUID());
            if (had == null) had = ItemStack.EMPTY;
            var into = item.getItem().isEmpty() ? target(level, item, had) : null;
            write("end", item, " reason=" + reason + " item=" + id(had) + " count=" + had.getCount()
                    + " left=" + item.getItem().getCount() + " age=" + item.getAge() + " lifespan=" + item.lifespan
                    + " into=" + (into == null ? "-" : into.getUUID()) + " total=" + (into == null ? 0 : into.getItem().getCount()));
        } else if (entity instanceof FallingBlockEntity falling && loaded) {
            var pos = falling.blockPosition(); // Its chunk ticks at this moment, so reading a block loads nothing.
            write("end", falling, " reason=" + reason + " state=" + falling.getBlockState() + " here=" + level.getBlockState(pos)
                    + " block=" + pos.getX() + "," + pos.getY() + "," + pos.getZ()
                    + " drop=" + BuiltInRegistries.ITEM.getKey(falling.getBlockState().getBlock().asItem()));
        } else if (loaded) {
            write("end", entity, " reason=" + reason);
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        LogUtils.getLogger().info("AF_ZCT_LIFE closed part={} lines={} full={}", PART, lines, full);
    }

    /** The only stack nearby that grew by exactly the vanished amount, or null. */
    private static ItemEntity target(ServerLevel level, ItemEntity gone, ItemStack had) {
        var found = level.getEntitiesOfClass(ItemEntity.class, gone.getBoundingBox().inflate(1), other -> {
            var before = KNOWN.get(other.getUUID());
            return other != gone && before != null && ItemStack.isSameItemSameComponents(before, had)
                    && ItemStack.isSameItemSameComponents(other.getItem(), had)
                    && other.getItem().getCount() == before.getCount() + had.getCount();
        });
        if (had.isEmpty() || found.size() != 1) return null;
        KNOWN.put(found.getFirst().getUUID(), found.getFirst().getItem().copy());
        return found.getFirst();
    }

    private static boolean watched(LevelAccessor level) {
        return level instanceof ServerLevel server && server.dimension() == Level.OVERWORLD;
    }

    private static String id(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    private static void write(String kind, Entity entity, String more) {
        if (lines == MAX_LINES) {
            full = true;
            return;
        }
        lines++;
        LogUtils.getLogger().info("AF_ZCT_LIFE {} part={} time={} uuid={} type={} x={} y={} z={} from={}{}", kind, PART,
                entity.level().getGameTime(), entity.getUUID(), BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()),
                entity.getX(), entity.getY(), entity.getZ(), from(), more);
    }

    /** The game or mod code that led here, nearest first. */
    private static String from() {
        var names = StackWalker.getInstance().walk(frames -> frames
                .filter(frame -> Stream.of(SKIPPED).noneMatch(prefix -> prefix.endsWith(".")
                        ? frame.getClassName().startsWith(prefix) : frame.getClassName().equals(prefix)))
                .limit(FRAMES)
                .map(frame -> frame.getClassName().substring(frame.getClassName().lastIndexOf('.') + 1) + "." + frame.getMethodName())
                .collect(Collectors.joining(">")));
        return names.isEmpty() ? "-" : names;
    }
}
