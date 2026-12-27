package dev.afterfall;

import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.AvoidEntityGoal;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.MoveTowardsRestrictionGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Vanilla zombies already hunt AbstractVillager. These adults do not breed, trade or take civilian jobs. */
public final class Responder extends AbstractVillager {
    private static final DeferredRegister<EntityType<?>> TYPES =
            DeferredRegister.create(Registries.ENTITY_TYPE, Afterfall.MOD_ID);
    private static final String PATROL = "AfterfallPatrolTargetV1";
    private static final String POST = "AfterfallPostV1";
    private static final String ALERT = "AfterfallAlertUntilV1";
    private static final String ALARM = "AfterfallNextAlarmV1";

    public enum Role {
        POLICE("police_officer", 4), MEDIC("field_medic", 0), SOLDIER("relief_soldier", 9), RESCUE("rescue_worker", 0);

        public final String id;
        public final Supplier<EntityType<Responder>> type;
        final int defenseRange;

        Role(String id, int defenseRange) {
            this.id = id;
            this.defenseRange = defenseRange;
            type = TYPES.register(id, () -> EntityType.Builder.<Responder>of(
                    (kind, level) -> new Responder(kind, level, this), MobCategory.CREATURE)
                    .sized(0.6F, 1.8F).eyeHeight(1.62F).clientTrackingRange(10)
                    .build(Afterfall.MOD_ID + ":" + id));
        }
    }

    static void register(IEventBus bus) {
        Role.values(); // Register all four factories before attaching the registry.
        TYPES.register(bus);
        bus.addListener(Responder::attributes);
    }

    private static void attributes(EntityAttributeCreationEvent event) {
        for (Role role : Role.values()) {
            event.put(role.type.get(), Mob.createMobAttributes().add(Attributes.MAX_HEALTH, 20)
                    .add(Attributes.MOVEMENT_SPEED, 0.29).add(Attributes.FOLLOW_RANGE, 20)
                    .add(Attributes.ATTACK_DAMAGE, 2).build());
        }
    }

    static boolean enabled() {
        return AfterfallConfig.ALPHA1_OUTBREAK.get() && AfterfallConfig.PERSONNEL.get();
    }

    final Role role;
    private BlockPos post;
    private UUID patrolTarget;
    private boolean pendingPatrol;
    private long nextAlarm;
    private long alertUntil;

    void alert(long until) {
        alertUntil = Math.max(alertUntil, until);
    }

    boolean alerted() {
        return level().getGameTime() < alertUntil;
    }

    private Responder(EntityType<? extends Responder> type, Level level, Role role) {
        super(type, level);
        this.role = role;
        setPersistenceRequired();
        setCanPickUpLoot(false);
        // Mob calls registerGoals before the role is known.
        goalSelector.addGoal(0, new FloatGoal(this));
        if (role.defenseRange > 0) {
            goalSelector.addGoal(1, new MeleeAttackGoal(this, 1.1, false));
        } else {
            goalSelector.addGoal(1, new AvoidEntityGoal<>(this, Zombie.class, 8, 1.0, 1.2));
        }
        goalSelector.addGoal(3, new MoveTowardsRestrictionGoal(this, 0.9));
        goalSelector.addGoal(4, new LookAtPlayerGoal(this, Player.class, 8, 0.08F));
        goalSelector.addGoal(5, new RandomLookAroundGoal(this));
    }

    void station(BlockPos bell) {
        post = bell.immutable();
        restrictTo(post, 5);
        var gear = switch (role) {
            case POLICE -> Items.WOODEN_SWORD;
            case MEDIC -> Afterfall.BANDAGE.get();
            case SOLDIER -> Items.IRON_SWORD;
            case RESCUE -> Items.LANTERN;
        };
        setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(gear));
        setDropChance(EquipmentSlot.MAINHAND, 0.0F);
    }

    boolean assignedTo(BlockPos bell) {
        return bell.equals(post);
    }

    boolean onDuty() {
        if (!enabled() || !isAlive() || isBaby() || isSleeping() || isNoAi() || post == null
                || !(level() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
                || !post.closerToCenterThan(position(), 16) || !level.hasChunkAt(post)
                || !level.getBlockState(post).is(Blocks.BELL)
                || Infection.offDuty(this)) return false;
        var data = RegionalOutbreak.get(level);
        return data.readable() && data.report(level.getSeed(), district()).stage() != District.Stage.OFFLINE;
    }

    private Entity pendingTarget() {
        // Consult only loaded entities. The target's chunk may join after the officer's.
        return pendingPatrol && level() instanceof ServerLevel server ? server.getEntity(patrolTarget) : null;
    }

    boolean patrolIdle() {
        return getTarget() == null && (!(pendingTarget() instanceof Zombie threat) || !threat.isAlive());
    }

    boolean acceptPatrol(Zombie threat) {
        if (role != Role.POLICE || !patrolIdle() || !onDuty() || !LocalResponders.patrolThreat(threat)
                || threat.level() != level() || !post.closerToCenterThan(threat.position(), 16)
                || distanceToSqr(threat) > 256 || !canAttack(threat) || !hasLineOfSight(threat)) return false;
        setTarget(threat);
        if (getTarget() != threat) return false;
        pendingPatrol = false;
        patrolTarget = threat.getUUID();
        return true;
    }

    District district() {
        return post != null ? District.at(post.getX(), post.getZ()) : District.at(getBlockX(), getBlockZ());
    }

    @Override
    public boolean isEffectiveAi() {
        return super.isEffectiveAi() && enabled();
    }

    @Override
    protected void customServerAiStep() {
        super.customServerAiStep();
        // Limit the search to one small local query a second, staggered by entity id.
        if ((tickCount + getId()) % 20 != 0 || !(level() instanceof ServerLevel level)) return;
        if (!onDuty()) {
            standDown();
            return;
        }
        // A neighboring chunk can load later. Keep only the ID until it appears or another order wins.
        if (pendingPatrol) {
            var previous = pendingTarget();
            if (previous != null || getTarget() != null) {
                pendingPatrol = false;
                patrolTarget = null;
                if (previous instanceof Zombie threat) acceptPatrol(threat);
            }
        }
        if (getTarget() != null && (!getTarget().isAlive() || !post.closerToCenterThan(getTarget().position(), 16)
                || !hasLineOfSight(getTarget()))) standDown();
        if (getTarget() != null || role == Role.MEDIC) return;
        boolean rescue = role == Role.RESCUE;
        if (rescue && level.getGameTime() < nextAlarm) return;
        var target = LocalResponders.threat(level, this, rescue ? 12 : role.defenseRange);
        if (target == null || !post.closerToCenterThan(target.position(), 16)) return;
        if (rescue) {
            nextAlarm = level.getGameTime() + CivilianAlerts.WARNING_INTERVAL;
            CivilianAlerts.warn(level, this);
        } else {
            setTarget(target);
        }
    }

    private void standDown() {
        pendingPatrol = false;
        patrolTarget = null;
        if (getTarget() == null) return;
        setTarget(null);
        getNavigation().stop();
    }

    @Override
    public InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (!level().isClientSide && !enabled()) return InteractionResult.PASS;
        if (!player.getItemInHand(hand).isEmpty()) return InteractionResult.PASS;
        if (!level().isClientSide && enabled()) {
            player.sendSystemMessage(Component.translatable("message.afterfall.staff." + (onDuty() ? role.id : "unavailable")));
        }
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    private boolean keepPatrol() {
        if (patrolTarget == null) return false;
        var target = pendingPatrol ? pendingTarget() : getTarget();
        // Preserve an unresolved ID, but a loaded target can die before the first duty check.
        if (target == null) return pendingPatrol;
        if (!(target instanceof Zombie threat) || !patrolTarget.equals(threat.getUUID())) return false;
        // Adjacent entity chunks can be saved in either order. Unloaded mobs report isAlive() false.
        return threat.isAlive() || (threat.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK
                && !threat.isDeadOrDying());
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (post != null) tag.putLong(POST, post.asLong());
        if (keepPatrol()) tag.putUUID(PATROL, patrolTarget);
        // Persist absolute server ticks. Reopening the save must not clear or extend an alarm.
        long now = level().getGameTime();
        if (alertUntil > now) tag.putLong(ALERT, alertUntil);
        if (nextAlarm > now) tag.putLong(ALARM, nextAlarm);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        long now = level().getGameTime();
        alertUntil = Math.min(tag.getLong(ALERT), now + CivilianAlerts.SHELTER_TICKS);
        nextAlarm = Math.min(tag.getLong(ALARM), now + CivilianAlerts.WARNING_INTERVAL);
        pendingPatrol = role == Role.POLICE && tag.contains(POST, Tag.TAG_LONG) && tag.hasUUID(PATROL);
        patrolTarget = pendingPatrol ? tag.getUUID(PATROL) : null;
        if (tag.contains(POST, Tag.TAG_LONG)) {
            post = BlockPos.of(tag.getLong(POST));
            restrictTo(post, 5);
        }
    }

    @Override protected void updateTrades() {}
    @Override protected void rewardTradeXp(MerchantOffer offer) {}
    @Override public Responder getBreedOffspring(ServerLevel level, AgeableMob partner) { return null; }
}
