package dev.afterfall;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Two distant sites in a disposable world. Only the test acquires tickets. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class CampRestartCheck {
    private static final int PASS = Integer.getInteger("afterfall.alpha4Pass", 0);
    private static int ticks;
    private static int reloading;

    private CampRestartCheck() {}

    private static BlockPos pos(int i) {
        return new BlockPos(4008 + i * 8000, -60, 4008);
    }

    private static UUID citizen(int i) {
        return new UUID(71, i);
    }

    private static void force(ServerLevel level, boolean on) {
        for (int i = 0; i < 2; i++) {
            require(level.setChunkForced(pos(i).getX() >> 4, pos(i).getZ() >> 4, on), "ticket");
        }
    }

    private static int command(FakePlayer player, String action) {
        try {
            return player.serverLevel().getServer().getCommands().getDispatcher()
                    .execute("afterfall camp " + action, player.createCommandSourceStack());
        } catch (CommandSyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void seed(ServerLevel level, SettlementData data, int i) {
        var v = new Villager(EntityType.VILLAGER, level);
        v.setUUID(citizen(i));
        v.setPersistenceRequired();
        v.moveTo(pos(i), 0, 0);
        require(level.addFreshEntity(v), "spawn");
        var player = new FakePlayer(level, new GameProfile(new UUID(72, i), "Visitor"));
        player.moveTo(pos(i).south(2), 180, 0);
        player.lookAt(EntityAnchorArgument.Anchor.EYES, v.getEyePosition());
        if (i == 0) {
            player.setShiftKeyDown(true);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.EMERALD));
            player.interactOn(v, InteractionHand.MAIN_HAND);
            require(player.getMainHandItem().isEmpty(), "player recruitment");
            player.setShiftKeyDown(false);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BREAD, 2));
        require(command(player, "status") == 0, "no stock");
        require(command(player, i == 0 ? "supply" : "sponsor") == 1, "food");
        require(command(player, "sponsor") == 0 && command(player, "status") == 1
                && player.getMainHandItem().getCount() == 1, "duplicate charge");
        var home = SettlementData.resolve(v).orElseThrow().settlement().orElseThrow();
        var site = data.settlement(home);
        require(site.owner().equals(i == 0 ? player.getUUID() : v.getUUID()), "leadership");
        require(data.enqueue(site, new Construction.Order(new UUID(73, i), Construction.Plan.BARRICADE_V1,
                pos(i).getX(), pos(i).getY(), pos(i).getZ() + 3)), "fixture queue");
        // Fixture checkpoint only. The food simulator must never place or advance a cell.
        require(data.work(data.settlement(home), Construction.Material.COBBLESTONE, () -> true), "fixture checkpoint");
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (PASS < 6 || PASS > 8) return;
        require(++ticks < 1500, "timeout");
        var server = event.getServer();
        var level = server.overworld();
        if (PASS == 7) {
            require(SettlementData.get(server).isEmpty(), "disabled");
            if (ticks == 240) finish(level, "disabled");
            return;
        }
        var data = SettlementData.get(server).orElseThrow();
        if (PASS == 6) {
            if (ticks == 1) force(level, true);
            if (ticks == 60) {
                for (int i = 0; i < 2; i++) seed(level, data, i);
                force(level, false);
            }
            if (ticks < 490) return;
        }
        require(data.settlements().size() == 2 && data.survivors().size() == 2, "distinct sites");
        if (reloading == 0) {
            for (int i = 0; i < 2; i++) {
                require(!level.hasChunkAt(pos(i)) && level.getEntity(citizen(i)) == null, "loaded by simulator");
                require(data.ration(citizen(i)).unloaded(), "lost departure");
                if (PASS == 6) require(data.ration(citizen(i)).bread() == 1
                        && data.survivors().get(i).needs().hunger() == 8, "two distant intervals");
            }
            if (PASS == 6) {
                finish(level, "two unloaded camps hunger=8 bread=1");
                return;
            }
            if (data.ration(citizen(0)).bread() > 0) return;
            require(data.ration(citizen(1)).bread() == 0, "divergent meals");
            force(level, true);
            reloading = ticks;
        } else if (ticks >= reloading + 40) {
            for (int i = 0; i < 2; i++) {
                var v = (Villager) level.getEntity(citizen(i));
                require(v != null && level.getEntitiesOfClass(Villager.class, new AABB(pos(i)).inflate(14)).size() == 1,
                        "missing or duplicate citizen");
                var person = SettlementData.resolve(v).orElseThrow();
                var site = data.settlement(person.settlement().orElseThrow());
                require(site.kind() == (i == 0 ? SettlementRoster.Owner.PLAYER : SettlementRoster.Owner.FACTION)
                        && site.owner().equals(i == 0 ? new UUID(72, i) : citizen(i))
                        && Construction.completed(site) == 1 && site.queue().getFirst().id().equals(new UUID(73, i)),
                        "ownership or checkpoint");
                require(person.needs().hunger() == 0 && data.ration(citizen(i)).bread() == 0, "meal accounting");
            }
            force(level, false);
            finish(level, "two restored citizens hunger=0 bread=0 both checkpoints=1");
        }
    }

    private static void finish(ServerLevel level, String result) {
        LogUtils.getLogger().info("AF4 PASS {} {} tick={}", PASS, result, ticks);
        level.getServer().halt(false);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF4 camp " + reason);
    }
}
