package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Test only, for a BD9 run that ends in "left". Says which kept part is not the same any more, and whether that happened during the exit or
 * after the reopening. Only looks: it decides nothing, stops nothing and replaces no check of ResidentPermitReopen.
 *
 * <p>Logs part names and fixed words only. Never a data key, value, ID, place, path or exception.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class ResidentPermitFacts {
    /** The probe's own key for the item that the resident held before. */
    private static final String OWN = "AfterfallPermitProbeHand";
    /** Changed keys for each part, lines after the reopening, and ticks to wait for resident and barrel. */
    private static final int NAMES = 6, LINES = 5, WAIT = 600;

    /** What was there after the last tick of the first opening. The barrel is null if there was none. */
    private record Kept(MinecraftServer server, Responder resident, BlockPos depot, BarrelBlockEntity barrel, Map<String, Tag> parts, int rounds) {}

    private static Kept kept;
    private static String last = "";
    private static int lines, waited;
    private static boolean over;

    private ResidentPermitFacts() {}

    /** After ResidentPermitReopen's comparison, and before Phase 4's handler with LOWEST can close the probe. */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void stopping(ServerStoppingEvent event) {
        guarded(() -> {
            if (kept != null) {
                if (kept.server != event.getServer() && !over && lines == 0) log("reopened", "never complete, " + there(event.getServer()));
                over = true;
                return;
            }
            var found = new ArrayList<Responder>();
            for (var entity : event.getServer().overworld().getAllEntities())
                if (entity instanceof Responder each && each.getPersistentData().contains(OWN)
                        && each.getPersistentData().contains(GuardGoal.GUARD, Tag.TAG_COMPOUND)) found.add(each);
            log("stopping", "residents=" + (found.isEmpty() ? "none" : found.size() == 1 ? "one" : "several"));
            if (found.size() != 1) {
                over = true;
                return;
            }
            var resident = found.getFirst();
            var depot = BlockPos.of(resident.getPersistentData().getCompound(GuardGoal.GUARD).getLong("depot"));
            var barrel = barrel(event.getServer(), depot);
            kept = new Kept(event.getServer(), resident, depot, barrel, parts(resident, barrel), rounds(resident));
        });
    }

    /** After the last save, with the same objects. A difference here was made by something during the exit and not by the disk. */
    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        guarded(() -> {
            if (over || kept == null || kept.server != event.getServer()) return;
            log("stopped", differences(parts(kept.resident, kept.barrel), rounds(kept.resident)));
        });
    }

    /** Before everybody else at the end of a tick, so that the first line comes before a check can end the run. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void ticked(ServerTickEvent.Post event) {
        if (over || kept == null || kept.server == event.getServer()) return;
        guarded(() -> {
            var server = event.getServer();
            var level = server.overworld();
            var chunk = level.getChunkSource().getChunkNow(kept.depot.getX() >> 4, kept.depot.getZ() >> 4);
            if (!(level.getEntity(kept.resident.getUUID()) instanceof Responder resident) || chunk == null) {
                if (++waited == WAIT) log("reopened", "still waiting, " + there(server));
                return;
            }
            var goals = resident.goalSelector.getAvailableGoals();
            long guards = goals.stream().filter(each -> each.getGoal() instanceof GuardGoal).count();
            var text = differences(parts(resident, barrel(server, kept.depot)), rounds(resident))
                    + " object=" + (resident == kept.resident ? "old" : "new")
                    + " logistics=" + (AfterfallConfig.ALPHA5_LOGISTICS.get() ? "on" : "off")
                    + " grant=" + ask(() -> ResidentGuardDuty.liveBell(level, resident.getUUID()).isEmpty() ? "none" : "live")
                    + " duty=" + ask(() -> BellDuty.look(resident).answer().name())
                    + " permit=" + ask(() -> SupplyPermit.look(resident).answer().name())
                    + " guards=" + (guards > 1 ? "several" : guards == 1 ? "one" : "none")
                    + " running=" + goals.stream().anyMatch(each -> each.getGoal() instanceof GuardGoal && each.isRunning())
                    + " bellguard=" + goals.stream().anyMatch(each -> each.getGoal() instanceof BellGuardGoal)
                    + " post=" + resident.onDuty()
                    + " reload=" + ask(() -> String.valueOf(IGunOperator.fromLivingEntity(resident).getSynReloadState().getStateType().isReloading()));
            if (text.equals(last)) return;
            last = text;
            log("reopened", text);
            if (++lines == LINES) over = true;
        });
    }

    private static String there(MinecraftServer server) {
        var level = server.overworld();
        return "resident=" + (level.getEntity(kept.resident.getUUID()) instanceof Responder ? "there" : "missing") + " depot="
                + (level.getChunkSource().getChunkNow(kept.depot.getX() >> 4, kept.depot.getZ() >> 4) == null ? "unloaded" : "loaded");
    }

    /** Null if there is none or it is not loaded. Never loads it. */
    private static BarrelBlockEntity barrel(MinecraftServer server, BlockPos pos) {
        var chunk = server.overworld().getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(pos) instanceof BarrelBlockEntity found ? found : null;
    }

    /** Copies of the saved form. A part that is not there has no entry. */
    private static Map<String, Tag> parts(Responder resident, BarrelBlockEntity barrel) {
        var parts = new LinkedHashMap<String, Tag>();
        var registries = resident.registryAccess();
        for (var slot : EquipmentSlot.values()) {
            var stack = resident.getItemBySlot(slot);
            if (!stack.isEmpty()) put(parts, slot.getName(), stack.saveOptional(registries));
        }
        put(parts, "assignment", resident.getPersistentData().get(GuardGoal.GUARD));
        put(parts, "own item", resident.getPersistentData().get(OWN));
        if (barrel == null) return parts;
        put(parts, "barrel id", barrel.getPersistentData().get(SupplyPermit.STORE_ID));
        put(parts, "barrel ledger", barrel.getPersistentData().get(SupplyPermit.LEDGER));
        var saved = barrel.saveWithFullMetadata(registries);
        put(parts, "barrel stock", saved.get("Items"));
        // What is left is neither stock nor one of the two above.
        saved.remove("Items");
        if (saved.get("NeoForgeData") instanceof CompoundTag data) {
            data = data.copy();
            data.remove(SupplyPermit.STORE_ID);
            data.remove(SupplyPermit.LEDGER);
            saved.put("NeoForgeData", data);
        }
        put(parts, "barrel rest", saved);
        return parts;
    }

    private static void put(Map<String, Tag> parts, String name, Tag tag) {
        if (tag != null) parts.put(name, tag.copy());
    }

    private static String differences(Map<String, Tag> now, int rounds) {
        var names = new TreeSet<>(kept.parts.keySet());
        names.addAll(now.keySet());
        var found = new ArrayList<String>();
        for (var name : names) {
            var was = kept.parts.get(name);
            var is = now.get(name);
            if (Objects.equals(was, is)) continue;
            found.add(name + ":" + (is == null ? "missing" : was == null ? "appeared" : "changed" + keys(was, is)));
        }
        // The probe's cleaning would look like this.
        boolean back = now.get("mainhand") != null && now.get("mainhand").equals(kept.parts.get("own item"));
        return "differs=" + (found.isEmpty() ? "nothing" : found) + " rounds=" + (rounds == kept.rounds ? "same" : rounds < 0 ? "no gun" : "changed")
                + " own-in-hand=" + back;
    }

    /** Names of the changed keys, down to the single entries of an item's custom data. */
    private static List<String> keys(Tag was, Tag is) {
        var found = new ArrayList<String>();
        if (was instanceof CompoundTag before && is instanceof CompoundTag after) collect(before, after, 0, found);
        return found.size() > NAMES ? found.subList(0, NAMES) : found;
    }

    private static void collect(CompoundTag was, CompoundTag is, int depth, List<String> found) {
        var names = new TreeSet<>(was.getAllKeys());
        names.addAll(is.getAllKeys());
        for (var name : names) {
            var before = was.get(name);
            var after = is.get(name);
            if (Objects.equals(before, after)) continue;
            // An item has its components at the first level and its custom data at the second.
            if (depth < 2 && before instanceof CompoundTag one && after instanceof CompoundTag other) collect(one, other, depth + 1, found);
            else {
                var word = word(name, depth) + (after == null ? "-" : before == null ? "+" : "");
                if (!found.contains(word)) found.add(word);
            }
        }
    }

    /** Fixed words for what an item or an assignment has at its first level. Below that only how deep the change is. */
    private static String word(String name, int depth) {
        if (depth > 0) return depth == 1 ? "outer" : "inner";
        return switch (name) {
            case "id" -> "kind";
            case "count" -> "count";
            case "components" -> "components";
            case "depot" -> "depot";
            case "request" -> "request";
            case "last" -> "last";
            case "held" -> "held";
            default -> "other";
        };
    }

    /** Magazine and chamber, or -1 without a TaCZ gun. */
    private static int rounds(Responder resident) {
        ItemStack stack = resident.getMainHandItem();
        return stack.getItem() instanceof AbstractGunItem type ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : -1;
    }

    private static String ask(Supplier<String> question) {
        try {
            return question.get();
        } catch (RuntimeException | LinkageError unclear) {
            return "threw";
        }
    }

    /** A fault in here must not change the course of the run. */
    private static void guarded(Runnable work) {
        try {
            work.run();
        } catch (RuntimeException | LinkageError found) {
            over = true;
            log("ended", "by exception");
        }
    }

    /** Not with the words that the two published scripts count. */
    private static void log(String at, String text) {
        LogUtils.getLogger().info("AF5 retained facts at={} {}", at, text);
    }
}
