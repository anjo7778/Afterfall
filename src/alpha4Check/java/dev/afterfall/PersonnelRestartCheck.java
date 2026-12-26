package dev.afterfall;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.EnumMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.util.FakePlayer;

/** Exercise the same four-person deployment and live interaction path as a staffed village. */
final class PersonnelRestartCheck {
    private final BlockPos bell;
    private final EnumMap<Responder.Role, Responder> previous = new EnumMap<>(Responder.Role.class);

    PersonnelRestartCheck(BlockPos bell) {
        this.bell = bell;
    }

    void deploy(ServerLevel level) {
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        require(ResponseTeam.deploy(level, bell, RegionalOutbreak.get(level)), "initial staffing failed");
        var owner = player(level, 0);
        for (var staff : level.getEntitiesOfClass(Responder.class, new AABB(bell).inflate(6))) {
            require(staff.onDuty(), "invalid fixture");
            if (staff.role == Responder.Role.MEDIC || staff.role == Responder.Role.RESCUE) {
                interact(owner, staff, 0, true);
                continue;
            }
            require(staff.canTransfer(), "initial safety");
            staff.setNoAi(true);
            interact(owner, staff, 0, true);
            staff.setNoAi(false);
            staff.setTarget(owner);
            interact(owner, staff, 0, true);
            staff.setTarget(null);
            require(Infection.expose(staff, Exposure.BITE, EquipmentSlot.HEAD, 0), "exposure");
            interact(owner, staff, 0, true);
            require(Infection.suppress(staff), "suppression");
            require(staff.assignedTo(bell) && SettlementData.resolve(staff).isEmpty(), "premature transfer");
            interact(owner, staff, 1, true);
            interact(owner, staff, 0, true);
            interact(player(level, 99), staff, 0, true);
        }
        require(owner.getMainHandItem().getCount() == 6, "combined hire cost");
    }

    private static FakePlayer player(ServerLevel level, int index) {
        var player = new FakePlayer(level, new GameProfile(new UUID(42, index), "Staff" + index));
        player.setShiftKeyDown(true);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.EMERALD, 8));
        return player;
    }

    private static void interact(FakePlayer player, Responder staff, int cost, boolean enabled) {
        player.moveTo(staff.blockPosition().south(), 0, 0);
        require(player.hasLineOfSight(staff) && player.canInteractWithEntity(staff, 0), "invalid reach");
        int before = player.getMainHandItem().getCount();
        var result = player.interactOn(staff, InteractionHand.MAIN_HAND);
        require(result == (enabled ? InteractionResult.CONSUME : InteractionResult.PASS), "gesture");
        if (enabled) {
            require(player.interactOn(staff, InteractionHand.OFF_HAND) == InteractionResult.PASS, "extra offhand reply");
        }
        require(player.getMainHandItem().getCount() == before - cost, "cost for " + staff.role);
    }

    boolean unloaded(ServerLevel level) {
        for (var staff : previous.values()) {
            if (level.getEntity(staff.getUUID()) != null) return false;
            require(staff.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK, "wrong staff removal");
            require(SettlementData.resolve(staff).isEmpty(), "resolved stale responder");
        }
        return true;
    }

    void verify(ServerLevel level, boolean enabled, boolean reloaded) {
        var history = RegionalOutbreak.get(level);
        require(history.posted(District.at(bell.getX(), bell.getZ()))
                && !ResponseTeam.deploy(level, bell, history), "replacement team");
        var team = level.getEntitiesOfClass(Responder.class, new AABB(bell).inflate(8));
        require(team.size() == 4, "team size " + team.size());
        var visitor = player(level, 99);
        for (var staff : team) {
            if (reloaded) {
                var old = previous.get(staff.role);
                require(old != staff && old.getUUID().equals(staff.getUUID()), "changed identity");
            } else {
                require(previous.put(staff.role, staff) == null, "duplicate role");
            }
            interact(visitor, staff, 0, enabled);
            boolean officer = staff.role == Responder.Role.POLICE;
            if (!officer && staff.role != Responder.Role.SOLDIER) {
                require(staff.assignedTo(bell) && staff.onDuty() && SettlementData.resolve(staff).isEmpty(),
                        "lost essential staff");
                continue;
            }
            require(!staff.assignedTo(bell) && !staff.hasRestriction() && !staff.onDuty(), "double duty");
            require(staff.getMainHandItem().is(officer ? Items.WOODEN_SWORD : Items.IRON_SWORD), "lost gear");
            var profile = SettlementData.resolve(staff);
            if (enabled) {
                var saved = profile.orElseThrow();
                var expected = officer ? SettlementRoster.Role.POLICE : SettlementRoster.Role.MILITARY;
                require(saved.role() == expected && saved.skills().equals(expected.initial)
                        && saved.settlement().orElseThrow().equals(new UUID(41, 0)), "changed training or home");
            } else require(profile.isEmpty(), "disabled lookup");
            LogUtils.getLogger().info("AF4 transferred {} {} enabled={} reload={}", staff.role,
                    staff.getUUID(), enabled, reloaded);
        }
        require(LocalResponders.staff(level, bell, false) == null, "soldier still distributing supplies");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("AF4 personnel " + message);
    }
}
