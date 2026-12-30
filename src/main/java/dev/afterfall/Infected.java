package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.item.*;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import static dev.afterfall.Strain.*;

final class Infected extends Zombie {
    private static final EntityDataAccessor<Integer> TYPE = SynchedEntityData.defineId(Infected.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> SHELL = SynchedEntityData.defineId(Infected.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> PLATE = SynchedEntityData.defineId(Infected.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> INJURIES = SynchedEntityData.defineId(Infected.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> MAW_GRIP = SynchedEntityData.defineId(Infected.class, EntityDataSerializers.INT);
    private static final String ANATOMY_KEY = "afterfall:anatomy_v1";
    private int dormantInjuries;
    int lastClientInjuries = -1;
    // The plant and its victim receive separate tracking updates. Retain the final
    // tucked pose briefly if the jaws close before the death update arrives.
    int lastClientTuck = -10;
    private static final Strain[] TYPES = Strain.values();
    private long born = -1;
    private int cooldown;
    private long heardUntil;
    private boolean evolved;

    Infected(EntityType<? extends Zombie> type, Level level) { super(type, level); }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(TYPE, WALKER.ordinal());
        builder.define(SHELL, 0);
        builder.define(PLATE, 0);
        builder.define(INJURIES, 0);
        builder.define(MAW_GRIP, 0);
    }

    Strain strain() { return TYPES[entityData.get(TYPE)]; }
    int shell() { return entityData.get(SHELL); }
    int plate() { return entityData.get(PLATE); }
    int injuries() { return entityData.get(INJURIES); }
    void mawGrip(int id) { entityData.set(MAW_GRIP,id); }
    Gutmaw liftingMaw() {
        int id=entityData.get(MAW_GRIP);
        return id!=0 && level().getEntity(id) instanceof Gutmaw g && g.mode()==Gutmaw.GULP
                && g.captive()==getId()?g:null;
    }
    boolean crawling() { return strain() == CRAWLER || InfectedAnatomy.collapse(injuries()); }

    void restoreAppearance(net.minecraft.nbt.CompoundTag tag) {
        configure(Strain.parse(tag.getString("strain")));
        entityData.set(SHELL,tag.getInt("shell"));
        entityData.set(PLATE,tag.getInt("plate"));
        injuries(tag.getInt("injuries"));
    }

    void injuries(int state) {
        entityData.set(INJURIES, state);
        if (!level().isClientSide) updateCapabilities();
    }

    private void updateCapabilities() {
        int state = injuries();
        var type = strain();
        int arms = InfectedAnatomy.arms(state);
        double speed = type.speed;
        if (InfectedAnatomy.collapse(state)) speed = Math.min(.115, speed);
        if (InfectedAnatomy.Part.HEART.destroyed(state)) speed *= .75;
        if (crawling()) speed *= arms * .5;
        getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(speed);
        getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(type.attack * (.5 + arms * .25)
                * (InfectedAnatomy.Part.GUT.destroyed(state) ? .7 : 1));
        setCanBreakDoors(arms > 0 && !crawling() && (type == BRUTE || type == BULWARK));
    }

    @Override protected Component getTypeName() {
        return Component.translatable("entity.afterfall." + strain().key());
    }

    @Override protected void addBehaviourGoals() {
        super.addBehaviourGoals();
        targetSelector.addGoal(3, new NearestAttackableTargetGoal<>(this, Survivor.class, true));
    }

    @Override protected boolean convertsInWater() { return false; }
    @Override protected boolean isSunSensitive() { return strain() == NIGHT_HUNTER; }

    @Override public EntityDimensions getDefaultDimensions(Pose pose) {
        var normal = super.getDefaultDimensions(pose);
        if (crawling()) return normal.scale(strain().heavy() ? 1.32F : 1, strain().heavy() ? .48F : .42F);
        return strain().heavy() ? normal.scale(1.32F, 1.14F) : normal;
    }

    @Override public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (TYPE.equals(key) || INJURIES.equals(key)) refreshDimensions();
    }

    @Override public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance difficulty,
            MobSpawnType reason, SpawnGroupData group) {
        var data = super.finalizeSpawn(level, difficulty, reason, group);
        setBaby(false);
        initialize(level.getLevel());
        return data;
    }

    void initialize(ServerLevel level) {
        long day = OutbreakCalendar.day(level.getServer().overworld().getDayTime());
        Strain chosen = Strain.choose(day, level.isNight(), !level.canSeeSky(blockPosition()),
                isInWaterRainOrBubble(), random);
        configure(chosen);
        if (chosen == FALLEN_SOLDIER || chosen == RIOT_INFECTED) {
            boolean riot = chosen == RIOT_INFECTED;
            ArmorRig.set(this,ArmorZone.FRONT,(riot?PlateItem.Rating.CERAMIC:PlateItem.Rating.TACTICAL).stack());
            ArmorRig.set(this,ArmorZone.BACK,PlateItem.Rating.TACTICAL.stack());
            ArmorRig.set(this,ArmorZone.HELMET,PlateItem.Rating.TACTICAL.stack());
            if (riot) ArmorRig.set(this,ArmorZone.FACE,PlateItem.Rating.SOFT.stack());
        }
        if (chosen == FALLEN_SOLDIER || chosen == RIOT_INFECTED || random.nextInt(12) == 0) {
            if (getItemBySlot(EquipmentSlot.HEAD).isEmpty())
                setItemSlot(EquipmentSlot.HEAD, new ItemStack(chosen == RIOT_INFECTED ? Items.DIAMOND_HELMET : Items.IRON_HELMET));
            if ((chosen == FALLEN_SOLDIER || chosen == RIOT_INFECTED) && getItemBySlot(EquipmentSlot.CHEST).isEmpty())
                setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        }
    }

    void configure(Strain type) {
        entityData.set(TYPE, type.ordinal());
        entityData.set(SHELL, type.shell);
        entityData.set(PLATE, type.plated() ? type.shell : 0);
        updateCapabilities();
        getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(type.heavy() ? .65 : 0);
        born = level().getGameTime();
    }

    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putString("Strain", strain().key());
        int saved = dormantInjuries != 0 ? dormantInjuries : injuries();
        if (saved != 0) tag.putInt(ANATOMY_KEY, saved);
        tag.putInt("Shell", shell());
        tag.putInt("Plate", plate());
        tag.putLong("InfectedSince", born);
        tag.putBoolean("Evolved", evolved);
        tag.putInt("AbilityDelay", cooldown);
    }

    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (!tag.contains("Strain")) return;
        configure(Strain.parse(tag.getString("Strain")));
        int saved = InfectedAnatomy.clean(tag.getInt(ANATOMY_KEY));
        dormantInjuries = InfectedAnatomy.enabled() ? 0 : saved;
        injuries(dormantInjuries == 0 ? saved : 0);
        if (tag.contains("Shell")) entityData.set(SHELL, Math.clamp(tag.getInt("Shell"), 0, shell()));
        if (tag.contains("Plate")) entityData.set(PLATE, Math.clamp(tag.getInt("Plate"), 0, plate()));
        if (tag.contains("InfectedSince")) born = tag.getLong("InfectedSince");
        evolved = tag.getBoolean("Evolved");
        cooldown = Math.clamp(tag.getInt("AbilityDelay"), 0, 300);
    }

    // Vanilla arrow hit results sometimes contain the entity origin. Intersect the flight segment instead.
    boolean headHit(Projectile shot) {
        Vec3 start = shot.position();
        Vec3 hit = getBoundingBox().clip(start, start.add(shot.getDeltaMovement())).orElse(start);
        return hit.y >= getY() + getBbHeight() * .73;
    }

    @Override protected float getDamageAfterArmorAbsorb(DamageSource source, float damage) {
        if (damage <= 0 || source.is(DamageTypeTags.BYPASSES_ARMOR)) return damage;
        var direct = source.getDirectEntity();
        boolean piercing = direct instanceof AbstractArrow arrow && arrow.getPierceLevel() > 0;
        boolean heavy = direct instanceof ThrownTrident || direct instanceof LivingEntity attacker
                && (attacker.getMainHandItem().getItem() instanceof AxeItem || attacker.getMainHandItem().is(Items.MACE));
        if (direct instanceof Player && InfectedAnatomy.enabled() && InfectedAnatomy.head(this, source))
            return strikeHead(damage, false, heavy, direct.position().subtract(position()).dot(getLookAngle()) > 0);
        if (direct instanceof Projectile shot && !source.is(DamageTypeTags.IS_EXPLOSION)
                && (crawling() && InfectedAnatomy.enabled() ? InfectedAnatomy.head(this, source) : headHit(shot))) {
            return strikeHead(damage * 2, piercing, heavy, shot.getDeltaMovement().dot(getLookAngle()) < 0);
        }
        if (plate() > 0 && (direct instanceof Projectile || direct instanceof LivingEntity))
            damage = absorb(PLATE, damage, piercing, heavy);
        return super.getDamageAfterArmorAbsorb(source, damage);
    }

    float strikeHead(float damage, boolean piercing, boolean heavy, boolean front) {
        var helmet = getItemBySlot(EquipmentSlot.HEAD);
        if (helmet.getItem() instanceof ArmorItem && helmet.isDamageableItem()) {
            int max = helmet.getMaxDamage();
            int left = max - helmet.getDamageValue();
            int capacity = strain() == RIOT_INFECTED && front ? 40 : 24;
            int points = (int) Math.ceil((double) left * capacity / max);
            var hit = Protection.hit(damage, points, capacity, piercing, heavy);
            if (hit.remaining() == 0) {
                helmet.setDamageValue(max - 1);
                setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
                spawnAtLocation(helmet);
            } else {
                helmet.setDamageValue(Math.max(helmet.getDamageValue(), max - Math.max(1, hit.remaining() * max / capacity)));
            }
            playSound(SoundEvents.SHIELD_BLOCK, .9F, .8F);
            damage = hit.damage();
        }
        return shell() > 0 ? absorb(SHELL, damage, piercing, heavy) : damage;
    }

    private float absorb(EntityDataAccessor<Integer> part, float damage, boolean piercing, boolean heavy) {
        var hit = Protection.organic(damage, entityData.get(part), strain(), piercing, heavy);
        entityData.set(part, hit.remaining());
        playSound(hit.remaining() == 0 ? SoundEvents.BONE_BLOCK_BREAK : SoundEvents.BONE_BLOCK_HIT, 1, .7F);
        return hit.damage();
    }

    void hear() { heardUntil = level().getGameTime() + 100; }

    @Override public boolean canAttack(LivingEntity target) {
        if (FieldRescue.down(target)) return false;
        if (InfectedAnatomy.arms(injuries()) == 0 && InfectedAnatomy.Part.JAW.destroyed(injuries())) return false;
        if (strain() == LISTENER && level().getGameTime() >= heardUntil && distanceToSqr(target) > 4) return false;
        return super.canAttack(target);
    }

    @Override public boolean onClimbable() {
        return strain() == NIGHT_HUNTER && !crawling() && InfectedAnatomy.arms(injuries()) == 2
                && horizontalCollision && getTarget() != null || super.onClimbable();
    }

    @Override protected void playStepSound(BlockPos pos, BlockState block) {
        if (strain() == STALKER) return;
        if (strain().heavy()) playSound(SoundEvents.IRON_GOLEM_STEP, .9F, .6F);
        else if (strain() == LISTENER) playSound(SoundEvents.BONE_BLOCK_STEP, .7F, 1.5F);
        else super.playStepSound(pos, block);
    }

    @Override public void tick() {
        super.tick();
        if (!(level() instanceof ServerLevel level) || !isAlive() || isNoAi()) return;
        if (cooldown > 0) cooldown--;
        if (tickCount % 20 == 0) {
            ageAndRepair(level);
            TrailLoad.mob(this);
        }
        var target = getTarget();
        if (target == null || cooldown > 0) return;
        double distance = distanceToSqr(target);
        switch (strain()) {
            case SCREAMER -> {
                if (InfectedAnatomy.canScream(injuries()) && distance < 24 * 24 && hasLineOfSight(target)) {
                    playSound(SoundEvents.GHAST_SCREAM, 2, 1.45F);
                    ZombieHearing.investigate(level, target.position(), 32);
                    cooldown = 240;
                }
            }
            case STALKER -> {
                if (distance > 49 && target.getLookAngle().dot(position().subtract(target.position()).normalize()) > .6) {
                    getNavigation().stop();
                } else if (distance < 36) {
                    addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 50, 1));
                    cooldown = 140;
                }
            }
            case SPORE_CARRIER -> {
                if (distance <= 36) {
                    level.sendParticles(ParticleTypes.SPORE_BLOSSOM_AIR, getX(), getEyeY(), getZ(), 45, 2, 1, 2, .02);
                    for (var victim : level.getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(4),
                            e -> (e instanceof Player || e instanceof Survivor) && canAttack(e) && hasLineOfSight(e))) {
                        if (!victim.getItemBySlot(EquipmentSlot.HEAD).is(Items.TURTLE_HELMET))
                            victim.addEffect(new MobEffectInstance(MobEffects.POISON, 70, 0));
                    }
                    cooldown = 120;
                }
            }
            case BRUTE, BULWARK -> {
                if (!crawling() && InfectedAnatomy.arms(injuries()) > 0 && horizontalCollision
                        && level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) {
                    var pos = blockPosition().relative(getDirection());
                    var state = level.getBlockState(pos);
                    if (state.is(BlockTags.WOODEN_DOORS) || state.is(BlockTags.WOODEN_FENCES)
                            || state.is(BlockTags.FENCE_GATES)) level.destroyBlock(pos, true, this);
                    cooldown = 80;
                }
            }
            default -> {}
        }
    }

    private void ageAndRepair(ServerLevel level) {
        boolean damp = isInWaterRainOrBubble() && level.getMaxLocalRawBrightness(blockPosition()) < 8;
        if (damp && tickCount % 200 == 0 && hurtTime == 0) {
            if (shell() > 0 && shell() < strain().shell) entityData.set(SHELL, shell() + 1);
            if (plate() > 0 && plate() < strain().shell) entityData.set(PLATE, plate() + 1);
        }
        if (born < 0 || evolved || level.getGameTime() - born < 3 * 24000L) return;
        long day = OutbreakCalendar.day(level.getServer().overworld().getDayTime());
        Strain next = switch (strain()) {
            case FRESH -> day >= 4 && random.nextBoolean() ? STALKER : WALKER;
            case WALKER -> damp && day >= 60 ? OVERGROWN : day >= 12 && getHealth() < 8 ? CRAWLER : WALKER;
            case STALKER -> day >= 35 && level.isNight() ? NIGHT_HUNTER : STALKER;
            default -> strain();
        };
        if (next != strain()) {
            configure(next);
            evolved = next == NIGHT_HUNTER || next == CRAWLER || next == OVERGROWN;
        }
    }
}
