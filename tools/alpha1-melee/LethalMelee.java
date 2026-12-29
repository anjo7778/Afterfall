package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingConversionEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Observe lethal melee on an ordinary carrier. No equipment edits, transfers or manual event posts. */
@GameTestHolder(Afterfall.MOD_ID)
public final class LethalMelee {
    private enum Case { EASY, DEATH_VETO, PRE_VETO, JOIN_VETO, HARD, LAST_SECOND }
    private LethalMelee() {}

    private static final class Trial {
        final GameTestHelper h;
        final ServerLevel level;
        final Case mode;
        final Villager source;
        final Zombie attacker;
        final District district;
        final String marker;
        final AABB area;
        final List<ItemStack> slots = new ArrayList<>();
        final StringBuilder order = new StringBuilder();
        final Set<UUID> seen;
        final List<Runnable> unregister = new ArrayList<>();
        int deaths, pre, joins, posts, leaves, drops, matches, repeats;
        int nearby;
        boolean striking, tagged;
        LivingEntity candidate;

        Trial(GameTestHelper h, Case mode, Set<UUID> seen) {
            this.h = h;
            this.level = h.getLevel();
            this.mode = mode;
            this.seen = seen;
            marker = "MeleeTrial_" + mode + "_";
            int x = 1 + 3 * (mode.ordinal() % 2);
            int z = 1 + 3 * (mode.ordinal() / 2);
            source = h.spawnWithNoFreeWill(EntityType.VILLAGER, x, 2, z);
            attacker = h.spawnWithNoFreeWill(EntityType.ZOMBIE, x + 1, 2, z);
            area = new AABB(source.blockPosition()).inflate(10);
            district = District.at(source.getBlockX(), source.getBlockZ());
            var bag = source.getInventory();
            check(bag.isEmpty() && bag.getContainerSize() == 8, "expected eight vacant slots");
            for (int i = 0; i < bag.getContainerSize(); i++) {
                var stack = new ItemStack(Items.PAPER, i + 1);
                stack.set(DataComponents.CUSTOM_NAME, Component.literal(marker + i));
                slots.add(stack.copy());
                bag.setItem(i, stack);
            }
            if (mode == Case.LAST_SECOND) {
                check(Infection.expose(source, Exposure.BITE, EquipmentSlot.HEAD, 0), "missing exposure");
                for (int i = 1; i < Infection.ONSET; i++) Infection.second(source);
            }
            check(source.isAlive() && present(source) && intact() == 8
                    && Infection.remaining(source) == (mode == Case.LAST_SECOND ? 1 : 0), "invalid start");
            source.setHealth(1);
        }

        void check(boolean value, String detail) {
            h.assertTrue(value, mode + " " + detail + " events=" + order);
        }

        boolean present(LivingEntity actor) {
            return actor != null && actor.level() == level && actor.isAddedToLevel()
                    && level.getEntity(actor.getUUID()) == actor;
        }

        int intact() {
            int n = 0;
            for (int i = 0; i < slots.size(); i++) {
                if (ItemStack.matches(slots.get(i), source.getInventory().getItem(i))) n++;
            }
            return n;
        }

        int units(ItemEntity drop) {
            var stack = drop.getItem();
            return slots.stream().anyMatch(s -> ItemStack.isSameItemSameComponents(stack, s)) ? stack.getCount() : 0;
        }

        int losses() {
            var rows = RegionalOutbreak.get(level).save(new CompoundTag(), level.registryAccess())
                    .getList("Districts", Tag.TAG_COMPOUND);
            for (int i = 0; i < rows.size(); i++) {
                var row = rows.getCompound(i);
                if (row.getInt("X") == district.x() && row.getInt("Z") == district.z()) return row.getInt("Losses");
            }
            return 0;
        }

        // Count a possible handoff once in memory. Do not change an inventory or choose a recipient.
        boolean observe(LivingEntity result) {
            return result instanceof ZombieVillager && result == candidate && present(result) && result.isAlive()
                    && source.getRemovalReason() == Entity.RemovalReason.DISCARDED
                    && level.getEntity(source.getUUID()) == null && intact() == 8
                    && seen.add(source.getUUID());
        }

        void watch() {
            Consumer<LivingDeathEvent> death = event -> {
                if (event.getEntity() != source) return;
                deaths++;
                order.append('D');
                check(event.getSource().is(DamageTypes.MOB_ATTACK) && event.getSource().getDirectEntity() == attacker
                        && event.getSource().getEntity() == attacker && intact() == 8, "unrelated death");
                if (mode == Case.DEATH_VETO) {
                    event.setCanceled(true);
                    source.setHealth(source.getMaxHealth()); // Explicit rescue for the cancelled-death control.
                }
            };
            Consumer<LivingConversionEvent.Pre> before = event -> {
                if (event.getEntity() != source) return;
                pre++;
                order.append('P');
                check(event.getOutcome() == EntityType.ZOMBIE_VILLAGER && intact() == 8, "wrong Pre");
                if (mode == Case.PRE_VETO) event.setCanceled(true);
            };
            Consumer<EntityJoinLevelEvent> join = event -> {
                if (!striking || event.getLevel() != level || !(event.getEntity() instanceof ZombieVillager zv)) return;
                candidate = zv;
                joins++;
                order.append('J');
                if (mode == Case.JOIN_VETO) event.setCanceled(true);
            };
            Consumer<EntityLeaveLevelEvent> leave = event -> {
                if (event.getEntity() != source) return;
                leaves++;
                order.append('L');
                LogUtils.getLogger().info("AF_MELEE LEAVE mode={} reason={} intact={}", mode, source.getRemovalReason(), intact());
            };
            Consumer<LivingConversionEvent.Post> after = event -> {
                if (event.getEntity() != source) return;
                posts++;
                order.append('C');
                var result = event.getOutcome();
                if (observe(result)) matches++;
                if (observe(result)) repeats++; // Inspect this same pair again without posting any event.
                LogUtils.getLogger().info("AF_MELEE POST mode={} sameCandidate={} added={} alive={} original={} health={} sourceAdded={} intact={} seconds={} accepted={}",
                        mode, candidate == result, present(result), result != null && result.isAlive(),
                        source.getRemovalReason(), source.getHealth(), present(source), intact(), Infection.remaining(source), matches);
            };
            Consumer<LivingDropsEvent> loot = event -> {
                if (event.getEntity() != source) return;
                order.append('T');
                drops += event.getDrops().stream().mapToInt(this::units).sum();
            };
            var bus = NeoForge.EVENT_BUS;
            bus.addListener(LivingDeathEvent.class, death);
            bus.addListener(LivingConversionEvent.Pre.class, before);
            bus.addListener(EntityJoinLevelEvent.class, join);
            bus.addListener(EntityLeaveLevelEvent.class, leave);
            bus.addListener(LivingConversionEvent.Post.class, after);
            bus.addListener(LivingDropsEvent.class, loot);
            unregister.add(() -> bus.unregister(loot));
            unregister.add(() -> bus.unregister(after));
            unregister.add(() -> bus.unregister(leave));
            unregister.add(() -> bus.unregister(join));
            unregister.add(() -> bus.unregister(before));
            unregister.add(() -> bus.unregister(death));
        }

        void attack() {
            watch();
            int before = losses();
            check(before < District.MAX_LOSSES, "saturated district");
            striking = true;
            try {
                attacker.doHurtTarget(source);
            } finally {
                striking = false;
            }
            int delta = losses() - before;
            LogUtils.getLogger().info("AF_MELEE HIT mode={} trace={} losses={} live={} added={} intact={} death={} pre={} join={} post={}",
                    mode, order, delta, source.isAlive(), present(source), intact(), deaths, pre, joins, posts);
            check(deaths == 1 && delta == (mode == Case.DEATH_VETO ? 0 : 1), "wrong loss count");
        }

        void snapshot() {
            nearby = level.getEntitiesOfClass(ItemEntity.class, area).stream().mapToInt(this::units).sum();
            tagged = candidate != null && candidate.saveWithoutId(new CompoundTag()).toString().contains(marker);
            LogUtils.getLogger().info("AF_MELEE FINAL mode={} trace={} reason={} sourcePresent={} sourceAlive={} intact={} added={} tagged={} dropEventUnits={} nearbyUnits={} matched={} repeat={}",
                    mode, order, source.getRemovalReason(), present(source), source.isAlive(), intact(),
                    present(candidate), tagged, drops, nearby, matches, repeats);
        }

        void verify() {
            boolean saved = mode == Case.DEATH_VETO;
            boolean requested = !saved && mode != Case.EASY;
            boolean attempted = requested && mode != Case.PRE_VETO;
            boolean admitted = mode == Case.HARD || mode == Case.LAST_SECOND;
            check(deaths == 1 && pre == (requested ? 1 : 0) && joins == (attempted ? 1 : 0),
                    "unexpected conversion request");
            check(posts <= 1 && (attempted || posts == 0) && (!admitted || posts == 1), "unexpected post count");
            check(present(candidate) == admitted && (!admitted || candidate.isAlive()), "wrong outcome registration");
            check(source.isAlive() == saved && present(source) == saved && leaves == (saved ? 0 : 1),
                    "unexpected original presence");
            check(matches == (admitted ? 1 : 0) && repeats == 0 && intact() == 8, "wrong pair or bag contents");
            check(!tagged && drops == 0 && nearby == 0, "check for another owner");
        }

        void close() {
            unregister.forEach(Runnable::run);
        }
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "dispatch", timeoutTicks = 90)
    public static void observeLethalAttacks(GameTestHelper h) {
        var level = h.getLevel();
        var server = level.getServer();
        var prior = level.getDifficulty();
        var outbreak = AfterfallConfig.ALPHA1_OUTBREAK;
        var infection = AfterfallConfig.INFECTION;
        h.assertTrue(server instanceof GameTestServer && level.players().isEmpty()
                && !outbreak.get() && !infection.get(), "fresh GameTest world required");
        var trials = new ArrayList<Trial>();
        var seen = new HashSet<UUID>();
        Runnable close = () -> {
            trials.forEach(Trial::close);
            infection.set(false);
            outbreak.set(false);
            server.setDifficulty(prior, true);
        };
        boolean scheduled = false;
        try {
            for (int x = 1; x <= 7; x++) for (int z = 1; z <= 7; z++) {
                h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
            outbreak.set(true);
            infection.set(true);
            for (var mode : Case.values()) {
                var difficulty = mode == Case.EASY ? Difficulty.EASY : Difficulty.HARD;
                server.setDifficulty(difficulty, true);
                h.assertTrue(level.getDifficulty() == difficulty, "wrong difficulty for " + mode);
                var trial = new Trial(h, mode, seen);
                trials.add(trial);
                trial.attack();
            }
            h.runAfterDelay(26, () -> {
                try {
                    trials.forEach(Trial::snapshot);
                    trials.forEach(Trial::verify);
                    h.assertTrue(seen.size() == 2, "expected exactly two original carriers");
                    LogUtils.getLogger().info("AF_MELEE PASS cases={} distinctPairs={} duplicateMatches=0", trials.size(), seen.size());
                } finally {
                    close.run();
                }
                h.succeed();
            });
            scheduled = true;
        } finally {
            if (!scheduled) close.run();
        }
    }
}
