package dev.afterfall.daycheck;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Synthetic subclasses isolate the engine's sunlight predicate from unrelated sources of fire. */
@GameTestHolder("afterfall")
public final class FireControls {
    private enum Cause { LAVA, FLAME, ENCHANTED, PLAIN }

    private static Zombie insensitive(ServerLevel world, boolean villager) {
        if (villager) {
            return new ZombieVillager(EntityType.ZOMBIE_VILLAGER, world) {
                @Override public boolean isSunSensitive() { return false; }
            };
        }
        return new Zombie(EntityType.ZOMBIE, world) {
            @Override public boolean isSunSensitive() { return false; }
        };
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "hearing")
    public static void independentIgnition(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer && world.players().isEmpty(), "isolated server only");
        world.setDayTime(6000);
        var rows = new ArrayList<Row>();
        for (var cause : Cause.values()) {
            for (int kind = 0; kind < 2; kind++) {
                var at = h.absolutePos(new BlockPos(4 + 4 * cause.ordinal(), 18, 3 + 5 * kind));
                world.setBlockAndUpdate(at.below(), Blocks.STONE.defaultBlockState());
                var mob = insensitive(world, kind == 1);
                mob.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0, 0);
                mob.setBaby(false);
                mob.setPersistenceRequired();
                mob.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
                mob.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
                h.assertTrue(world.addFreshEntity(mob), "failed to place subject");
                rows.add(new Row(cause, at, mob));
            }
        }
        h.runAfterDelay(10, () -> {
            for (var row : rows) row.expose(h);
        });
        h.runAfterDelay(11, () -> {
            for (var row : rows) row.removeSource(h);
        });
        h.runAfterDelay(35, () -> {
            for (var row : rows) row.checkBurn(h);
        });
        h.runAfterDelay(37, () -> {
            for (var row : rows) {
                var mob = row.mob;
                h.assertTrue(mob.isAlive() && !mob.isOnFire() && (row.cause == Cause.PLAIN || mob.isInWater()),
                        "water control " + row.cause);
                mob.discard();
            }
            LogUtils.getLogger().info("AF_SUN_FIRE lava=2 fire=2 aspect=2 plain=2 extinguished=6");
            h.succeed();
        });
    }

    private static final class Row {
        final Cause cause;
        final BlockPos at;
        final Zombie mob;
        int fire;
        float health;

        Row(Cause cause, BlockPos at, Zombie mob) {
            this.cause = cause;
            this.at = at;
            this.mob = mob;
        }

        void expose(GameTestHelper h) {
            var world = h.getLevel();
            h.assertTrue(world.isDay() && !world.isRaining() && world.canSeeSky(at)
                    && world.getMaxLocalRawBrightness(at) == 15 && mob.getHealth() == mob.getMaxHealth()
                    && mob.getItemBySlot(EquipmentSlot.HEAD).isEmpty() && !mob.fireImmune()
                    && !mob.isOnFire() && mob.blockPosition().equals(at), "invalid daylight control");
            if (cause == Cause.LAVA || cause == Cause.FLAME) {
                world.setBlockAndUpdate(at, (cause == Cause.LAVA ? Blocks.LAVA : Blocks.FIRE).defaultBlockState());
                return;
            }
            var attacker = EntityType.VINDICATOR.create(world);
            var blade = new ItemStack(Items.WOODEN_SWORD);
            if (cause == Cause.ENCHANTED) {
                var enchants = world.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
                blade.enchant(enchants.getHolderOrThrow(Enchantments.FIRE_ASPECT), 1);
            }
            attacker.moveTo(mob.getX() + 1, mob.getY(), mob.getZ(), 90, 0);
            attacker.setItemSlot(EquipmentSlot.MAINHAND, blade);
            try {
                h.assertTrue(world.addFreshEntity(attacker) && attacker.doHurtTarget(mob)
                        && mob.getLastDamageSource().is(DamageTypes.MOB_ATTACK)
                        && mob.isOnFire() == (cause == Cause.ENCHANTED), "melee control " + cause);
            } finally {
                attacker.discard();
            }
        }

        void removeSource(GameTestHelper h) {
            if (cause == Cause.LAVA || cause == Cause.FLAME) {
                var type = cause == Cause.LAVA ? DamageTypes.LAVA : DamageTypes.IN_FIRE;
                h.assertTrue(mob.getLastDamageSource() != null && mob.getLastDamageSource().is(type),
                        "missing contact damage " + cause);
                h.getLevel().setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
            }
            health = mob.getHealth();
            fire = mob.getRemainingFireTicks();
            h.assertTrue(health < mob.getMaxHealth() && mob.isOnFire() == (cause != Cause.PLAIN),
                    "initial fire " + cause);
        }

        void checkBurn(GameTestHelper h) {
            h.assertTrue(mob.isAlive() && mob.blockPosition().equals(at) && !mob.isInWaterRainOrBubble()
                    && !mob.isInLava() && h.getLevel().isEmptyBlock(at), "invalid dry interval " + cause);
            if (cause == Cause.PLAIN) {
                h.assertTrue(!mob.isOnFire() && mob.getHealth() == health, "plain sword burned target");
            } else {
                h.assertTrue(mob.isOnFire() && mob.getRemainingFireTicks() == fire - 24
                        && mob.getHealth() < health && mob.getLastDamageSource().is(DamageTypes.ON_FIRE),
                        "expected continuing fire damage " + cause);
                h.getLevel().setBlockAndUpdate(at, Blocks.WATER.defaultBlockState());
            }
        }
    }
}
