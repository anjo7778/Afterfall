package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;

/** Two consecutive fights in the disposable integrated world. AI and combat run normally. */
final class ClientCombat {
    private final int start;
    private final int killsBefore;
    private final float health;
    private int blocked;
    private int lastBlock;
    private int wins;
    private Husk opponent;
    private volatile int target = -1;
    private volatile int counter;
    private int spent; // client thread only

    ClientCombat(ServerPlayer player) {
        start = player.tickCount;
        health = player.getHealth();
        killsBefore = kills(player);
        require(player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty(), "hands occupied");
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
    }

    void input(Minecraft client) {
        var player = client.player;
        var mode = client.gameMode;
        if (player == null || mode == null || client.screen != null || !player.getOffhandItem().is(Items.SHIELD)) return;
        var use = client.options.keyUse;
        var mob = player.level().getEntity(target);
        if (mob instanceof Husk husk && husk.isAlive()) {
            player.lookAt(EntityAnchorArgument.Anchor.EYES, husk.getBoundingBox().getCenter());
            // Only swing at a normal crosshair hit with a fully recharged weapon.
            int available = counter;
            if (available > spent && player.getAttackStrengthScale(0) >= 1
                    && client.hitResult instanceof EntityHitResult hit && hit.getEntity() == husk) {
                spent = available;
                use.setDown(false);
                if (player.isUsingItem()) mode.releaseUsingItem(player);
                mode.attack(player, husk);
                player.swing(InteractionHand.MAIN_HAND);
                return;
            }
        }
        use.setDown(true);
    }

    boolean check(ServerPlayer player) {
        if ((player.tickCount - start) % 100 == 0) {
            LogUtils.getLogger().info("AF_COMBAT guard={} shield={} enemy={} counter={} swordWear={} hp={}",
                    player.isBlocking(), player.getOffhandItem(), opponent == null ? "none" : opponent.getHealth(),
                    counter, player.getMainHandItem().getDamageValue(), player.getHealth());
        }
        require(player.isAlive() && player.tickCount - start < 700, "death or timeout, wins=" + wins);
        if (opponent == null) {
            if (!player.isBlocking()) return false;
            blocked = lastBlock = shieldHits(player);
            var level = player.serverLevel();
            opponent = EntityType.HUSK.create(level);
            // The respawn location varies. Avoid placing either fight across the old supply chest.
            boolean clear = false;
            for (var side : new Direction[] {Direction.EAST, Direction.NORTH, Direction.SOUTH, Direction.WEST}) {
                int dx = 7 * side.getStepX();
                int dz = 7 * side.getStepZ();
                opponent.moveTo(player.getX() + dx, player.getY(), player.getZ() + dz);
                var lane = opponent.getBoundingBox().expandTowards(-dx, 0, -dz);
                clear = !level.getBlockCollisions(opponent, lane).iterator().hasNext() && level.noCollision(opponent);
                if (clear) break;
            }
            require(clear && level.addFreshEntity(opponent), "no clear approach");
            target = opponent.getId();
            return false;
        }
        require(player.getHealth() == health && Wounds.remaining(player) == 0
                && Infection.remaining(player) == 0, "injury or infection during shield defense");
        int hits = shieldHits(player);
        if (hits > lastBlock) {
            require(opponent.getTarget() == player, "no active attacker");
            lastBlock = hits;
            counter++;
        }
        if (opponent.isAlive()) return false;
        require(hits - blocked >= 4 && kills(player) == killsBefore + wins + 1, "missing block or player kill");
        wins++;
        target = -1;
        opponent = null;
        var sword = player.getMainHandItem();
        require(sword.is(Items.IRON_SWORD) && sword.getDamageValue() >= 4 * wins, "missing sword strikes");
        LogUtils.getLogger().info("AF_COMBAT wins={} blocks={} swordWear={} health={} ticks={}",
                wins, shieldHits(player) - blocked, sword.getDamageValue(), player.getHealth(), player.tickCount - start);
        return wins == 2;
    }

    private static int kills(ServerPlayer player) {
        return player.getStats().getValue(Stats.ENTITY_KILLED.get(EntityType.HUSK));
    }

    // Player.hurtCurrentlyUsedShield awards ITEM_USED on impact. The damage-blocked
    // statistic stayed at zero during full blocks on the pinned NeoForge build.
    private static int shieldHits(ServerPlayer player) {
        return player.getStats().getValue(Stats.ITEM_USED.get(Items.SHIELD));
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_COMBAT " + reason);
    }
}
