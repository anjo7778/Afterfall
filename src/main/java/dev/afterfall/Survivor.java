package dev.afterfall;

import com.mojang.serialization.Dynamic;
import java.util.EnumSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.goal.*;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

final class Survivor extends PathfinderMob {
    static final int RELIEF = 0, MEDIC = 1, GUARD = 2;
    private static final EntityDataAccessor<Integer> ROLE =
            SynchedEntityData.defineId(Survivor.class, EntityDataSerializers.INT);

    final Squad squad;
    final Tactics tactics;

    @Override protected boolean isImmobile() {
        return super.isImmobile() || FieldRescue.down(this);
    }

    @Override protected EntityDimensions getDefaultDimensions(Pose pose) {
        var normal=super.getDefaultDimensions(pose);
        // Widening while shrinking makes Entity.refreshDimensions lift the patient off the ground.
        return pose==Pose.SWIMMING ? EntityDimensions.scalable(normal.width(),.6F).withEyeHeight(.36F) : normal;
    }

    @Override protected net.minecraft.world.InteractionResult mobInteract(Player player, net.minecraft.world.InteractionHand hand) {
        var result=tactics.supply(player,hand);
        return result.consumesAction()?result:super.mobInteract(player,hand);
    }

    Survivor(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        squad = new Squad(this);
        tactics = new Tactics(this);
        if (!level.isClientSide) goalSelector.addGoal(2,tactics);
        if (!level.isClientSide) goalSelector.addGoal(4, squad);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(ROLE, RELIEF);
    }

    @Override protected RoadNavigation createNavigation(Level level) { return new RoadNavigation(this,level); }

    int role() { return entityData.get(ROLE); }
    void setRole(int role) { entityData.set(ROLE, role == GUARD || role == MEDIC ? role : RELIEF); }

    @Override
    protected Component getTypeName() {
        return Component.translatable(switch (role()) {
            case MEDIC -> "entity.afterfall.medic";
            case GUARD -> "entity.afterfall.guard";
            default -> "entity.afterfall.survivor";
        });
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("Role", role());
        squad.save(tag);
        tactics.save(tag);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        setRole(tag.getInt("Role"));
        squad.load(tag);
        tactics.load(tag);
    }

    @Override
    protected Brain<?> makeBrain(Dynamic<?> data) {
        return Brain.<Survivor>provider(List.of(MemoryModuleType.HEARD_BELL_TIME, MemoryModuleType.HOME),
                List.of()).makeBrain(data);
    }

    @Override
    protected void customServerAiStep() {
        if (tickCount % 20 == 0) TrailLoad.mob(this);
        ((Brain<Survivor>) getBrain()).tick((ServerLevel) level(), this);
        super.customServerAiStep();
    }

    boolean hiding;

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new Shelter());
        goalSelector.addGoal(2, new AvoidEntityGoal<>(this, Infected.class, 10, 1.1, 1.35) {
            @Override public boolean canUse() { return role() != GUARD && super.canUse(); }
        });
        goalSelector.addGoal(2, new AvoidEntityGoal<>(this, CarrionHound.class, 9, 1.12, 1.36,
                h -> h instanceof CarrionHound dog && dog.getTarget()==Survivor.this) {
            @Override public boolean canUse() { return role()!=GUARD && super.canUse(); }
        });
        goalSelector.addGoal(3, new MeleeAttackGoal(this, 1.1, true));
        targetSelector.addGoal(1, new HurtByTargetGoal(this) {
            @Override public boolean canUse() {
                return role() == GUARD && (getLastHurtByMob() instanceof Infected || getLastHurtByMob() instanceof CarrionHound) && super.canUse();
            }
        });
        goalSelector.addGoal(5, new WaterAvoidingRandomStrollGoal(this, 0.7));
        goalSelector.addGoal(6, new LookAtPlayerGoal(this, Player.class, 8));
        goalSelector.addGoal(7, new RandomLookAroundGoal(this));
    }

    private final class Shelter extends Goal {
        Shelter() { setFlags(EnumSet.of(Flag.MOVE)); }

        @Override public boolean canUse() {
            return role() != GUARD && getBrain().hasMemoryValue(MemoryModuleType.HEARD_BELL_TIME);
        }

        @Override public void start() {
            hiding = true;
            var level = (ServerLevel) level();
            BlockPos bed = getBrain().getMemory(MemoryModuleType.HOME)
                    .filter(home -> home.dimension() == level.dimension()).map(home -> home.pos())
                    .orElseGet(() -> level.getPoiManager().findClosest(p -> p.is(PoiTypes.HOME),
                            blockPosition(), 32, PoiManager.Occupancy.ANY).orElse(null));
            if (bed != null) getNavigation().moveTo(bed.getX() + 0.5, bed.getY(), bed.getZ() + 0.5, 1.1);
        }

        @Override public void stop() {
            hiding = false;
            getNavigation().stop();
        }
    }
}
