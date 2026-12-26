package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class SettlementRestartCheck {
    private static final int PASS = Integer.getInteger("afterfall.alpha4Pass", 0);
    private static final Villager[] previous = new Villager[3];
    private static final PersonnelRestartCheck personnel = new PersonnelRestartCheck(pos(0).north(4));
    private static final SquadRestartCheck squad = new SquadRestartCheck(pos(0).north(4));
    private static final DeliveryRestartCheck delivery = new DeliveryRestartCheck();
    private static boolean delivering;
    private static int ticks;
    private static int released;
    private static int reloaded;

    private SettlementRestartCheck() {}

    private static BlockPos pos(int i) {
        if (i == 2) return pos(0).offset(5, 0, 0);
        return new BlockPos(4008 + i * 8000, -60, 4008);
    }

    private static UUID citizen(int i) {
        return new UUID(40, i);
    }

    private static UUID home(int i) {
        return new UUID(41, i);
    }

    private static Settlement site(int i, int work) {
        return new Settlement(home(i), i == 0 ? Owner.PLAYER : Owner.FACTION, new UUID(42, i),
                pos(i).getX(), pos(i).getZ(), Optional.of(new Project(new UUID(43, i), "afterfall:shelter", work, 12)));
    }

    private static Survivor profile(int i) {
        return new Survivor(citizen(i), i == 0 ? Role.POLICE : Role.MILITARY, new Skills(3, 5, 7),
                new Needs(5, 6, i), Personality.CAUTIOUS, Optional.of(home(i)));
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (PASS < 1 || PASS > 4) return;
        var level = event.getServer().overworld();
        require(++ticks < (PASS == 4 ? 2600 : 1600), "timeout after release=" + released + " reload=" + reloaded);
        if (ticks == 1) {
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, event.getServer());
            require(SettlementData.get(event.getServer()).isPresent() == (PASS != 2), "unexpected gate");
            force(level, true);
        }
        if (PASS == 4 || delivering) {
            if (ticks >= 60 && level.getEntity(citizen(2)) instanceof Villager worker
                    && delivery.ready(level, worker, PASS)) {
                force(level, false);
                LogUtils.getLogger().info("AF4 PASS {} delivery at tick {}", PASS, ticks);
                event.getServer().halt(false);
            }
            return;
        }
        if (released == 0) {
            if (ticks < 60) return;
            if (PASS == 1 && ticks == 60) {
                seed(level);
                personnel.deploy(level);
            }
            if (!present(level)) return;
            if (!squad.ready(level, PASS)) return;
            verify(level, false);
            force(level, false);
            released = ticks;
        } else if (reloaded == 0) {
            for (int i = 0; i < 3; i++) {
                if (level.hasChunkAt(pos(i)) || level.getEntity(citizen(i)) != null) return;
                require(previous[i].getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK, "wrong removal");
                require(SettlementData.resolve(previous[i]).isEmpty(), "resolved detached villager");
            }
            if (!personnel.unloaded(level)) return;
            LogUtils.getLogger().info("AF4 both chunks and villagers unloaded at tick {}", ticks);
            force(level, true);
            reloaded = ticks;
        } else if (ticks - reloaded >= 40 && present(level)) {
            squad.check(level, PASS == 3 ? SquadOrder.Mode.DEFEND : SquadOrder.Mode.FOLLOW);
            verify(level, true);
            if (PASS == 3) {
                delivering = true;
                return;
            }
            force(level, false);
            LogUtils.getLogger().info("AF4 PASS {} three distinct villagers restored at tick {}", PASS, ticks);
            event.getServer().halt(false);
        }
    }

    private static void force(ServerLevel level, boolean forced) {
        for (int i = 0; i < 2; i++) {
            require(level.setChunkForced(pos(i).getX() >> 4, pos(i).getZ() >> 4, forced), "unexpected ticket");
        }
    }

    private static boolean present(ServerLevel level) {
        return level.getEntity(citizen(0)) != null && level.getEntity(citizen(1)) != null
                && level.getEntity(citizen(2)) != null;
    }

    private static void seed(ServerLevel level) {
        var data = SettlementData.get(level.getServer()).orElseThrow();
        for (int i = 0; i < 3; i++) {
            var v = new Villager(EntityType.VILLAGER, level);
            v.setUUID(citizen(i));
            v.setNoAi(true);
            v.setPersistenceRequired();
            v.moveTo(pos(i), 0, 0);
            var p = profile(i);
            require(!SettlementData.register(v, p.role(), p.skills(), p.needs(), p.personality()), "detached");
            require(level.addFreshEntity(v), "spawn");
            require(SettlementData.resolve(v).isEmpty(), "automatic registration");
            if (i == 2) {
                offer(level, v, i, true);
                continue;
            }
            var site = site(i, 0);
            require(data.found(site.id(), site.kind(), site.owner(), site.x(), site.z(), site.project()), "found");
            require(SettlementData.register(v, p.role(), p.skills(), p.needs(), p.personality()), "register");
            if (i == 0) offer(level, v, i, true);
            else require(SettlementData.recruit(v, home(i)), "faction recruit");
            require(data.advance(home(i), new UUID(43, i), 4 + i), "initial work");
        }
    }

    // Exercise Player.interactOn and the actual NeoForge listener, without claiming a client connected.
    private static void offer(ServerLevel level, Villager v, int i, boolean first) {
        var player = new FakePlayer(level, new GameProfile(new UUID(42, i), "Recruit" + i));
        player.setShiftKeyDown(true);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.EMERALD, 3));
        player.moveTo(pos(i).offset(0, 0, 2), 0, 0);
        if (first && i == 2) {
            v.setAge(-200);
            player.interactOn(v, InteractionHand.MAIN_HAND);
            v.setAge(0);
            v.setVillagerData(v.getVillagerData().setProfession(VillagerProfession.FARMER));
            player.interactOn(v, InteractionHand.MAIN_HAND);
            v.setVillagerData(v.getVillagerData().setProfession(VillagerProfession.NONE));
            player.moveTo(pos(i).offset(0, 0, 9), 0, 0);
            player.interactOn(v, InteractionHand.MAIN_HAND);
            player.moveTo(pos(i).offset(0, 0, 2), 0, 0);
            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.STICK));
            require(player.interactOn(v, InteractionHand.MAIN_HAND) == InteractionResult.PASS, "offhand conflict");
            player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            require(player.getMainHandItem().getCount() == 3 && SettlementData.resolve(v).isEmpty(), "invalid offer");
        }
        var result = player.interactOn(v, InteractionHand.MAIN_HAND);
        require(result == (PASS == 2 ? InteractionResult.PASS : InteractionResult.CONSUME), "offer result " + result);
        player.interactOn(v, InteractionHand.MAIN_HAND);
        require(player.getMainHandItem().getCount() == (first ? 2 : 3), "wrong emerald cost");
        if (first) LogUtils.getLogger().info("AF4 scripted offer owner={} cost=1 retry=0", player.getUUID());
    }

    private static void verify(ServerLevel level, boolean afterUnload) {
        personnel.verify(level, PASS != 2, afterUnload);
        ConstructionRestartCheck.verify(level, (Villager) level.getEntity(citizen(2)), PASS, afterUnload);
        for (int i = 0; i < 3; i++) {
            var v = (Villager) level.getEntity(citizen(i));
            var nearby = level.getEntitiesOfClass(Villager.class, new AABB(pos(i)).inflate(2));
            require(nearby.size() == 1 && nearby.getFirst() == v, "missing or duplicate villager");
            if (afterUnload) {
                require(previous[i] != v && SettlementData.resolve(previous[i]).isEmpty(), "stale reference");
            } else {
                previous[i] = v;
            }
            offer(level, v, i, false);
            var p = profile(i);
            require(!SettlementData.register(v, p.role(), p.skills(), p.needs(), p.personality()), "duplicate");
            require(!SettlementData.recruit(v, home(1 - i)), "changed membership");
            if (PASS == 2) {
                require(SettlementData.resolve(v).isEmpty(), "disabled lookup");
                continue;
            }
            var data = SettlementData.get(level.getServer()).orElseThrow();
            require(data.survivors().size() == 5 && data.settlements().size() == 3, "ledger counts");
            if (i == 2) {
                var fresh = SettlementData.resolve(v).orElseThrow();
                require(fresh.role() == Role.CIVILIAN && fresh.skills().equals(Role.CIVILIAN.initial), "new role");
                require(data.settlements().stream().anyMatch(s -> s.id().equals(fresh.settlement().orElseThrow())
                        && s.kind() == Owner.PLAYER && s.owner().equals(new UUID(42, 2))
                        && s.x() == pos(2).getX() && s.z() == pos(2).getZ()), "founding lost");
                continue;
            }
            require(SettlementData.resolve(v).orElseThrow().equals(p), "profile or membership");
            int work = 4 + i + (PASS == 3 ? 1 : 0);
            require(data.settlements().contains(site(i, work)), "project or ownership");
            require(!data.advance(home(i), new UUID(43, i), work), "replayed checkpoint");
            if (afterUnload) {
                require(data.advance(home(i), new UUID(43, i), work + 1), "resume work");
                require(data.settlements().contains(site(i, work + 1)), "checkpoint not recorded");
            }
            LogUtils.getLogger().info("AF4 citizen={} home={} work={}/12", v.getUUID(), home(i),
                    afterUnload ? work + 1 : work);
        }
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF4 " + reason);
    }
}
