package dev.afterfall;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.event.entity.RegisterSpawnPlacementsEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.registries.DeferredRegister;

final class Population {
    private static final DeferredRegister<EntityType<?>> TYPES =
            DeferredRegister.create(Registries.ENTITY_TYPE, Afterfall.MOD_ID);
    static final Supplier<EntityType<Remains>> REMAINS = TYPES.register("remains", () ->
            EntityType.Builder.<Remains>of(Remains::new,MobCategory.MISC).sized(1.06F,.55F)
                    .noSave().noSummon().clientTrackingRange(5).updateInterval(1).build("afterfall:remains"));
    static final Supplier<EntityType<Rover>> ROVER = TYPES.register("rover", () ->
            EntityType.Builder.of(Rover::new,MobCategory.MISC).sized(1.8F,1.85F)
                    .clientTrackingRange(8).updateInterval(2).build("afterfall:rover"));
    static final Supplier<EntityType<Infected>> ZOMBIE = TYPES.register("zombie", () ->
            EntityType.Builder.of(Infected::new, MobCategory.MONSTER).sized(0.6F, 1.95F)
                    .clientTrackingRange(8).build("afterfall:zombie"));
    static final Supplier<EntityType<ColonyPlant>> RATTLEPOD = TYPES.register("rattlepod", () ->
            EntityType.Builder.of(ColonyPlant::new,MobCategory.MONSTER).sized(1.76F,2.08F)
                    .clientTrackingRange(8).updateInterval(1).build("afterfall:rattlepod"));
    static final Supplier<EntityType<ColonyPlant>> SUNVEIL = TYPES.register("sunveil", () ->
            EntityType.Builder.of(ColonyPlant::new,MobCategory.MONSTER).sized(1.96F,2.94F)
                    .clientTrackingRange(8).updateInterval(1).build("afterfall:sunveil"));
    static final Supplier<EntityType<SeedPod>> SEED_POD = TYPES.register("seed_pod", () ->
            EntityType.Builder.of(SeedPod::new,MobCategory.MISC).sized(.25F,.25F)
                    .noSave().noSummon().clientTrackingRange(6).updateInterval(1).build("afterfall:seed_pod"));
    static final Supplier<EntityType<Gutmaw>> GUTMAW = TYPES.register("gutmaw", () ->
            EntityType.Builder.of(Gutmaw::new,MobCategory.MONSTER).sized(2.46F,3.88F)
                    .clientTrackingRange(8).updateInterval(1).build("afterfall:gutmaw"));
    static final Supplier<EntityType<Bloom>> BLOOM = TYPES.register("bloom", () ->
            EntityType.Builder.of(Bloom::new,MobCategory.MONSTER).sized(1.94F,2.75F)
                    .clientTrackingRange(8).build("afterfall:bloom"));
    static final Supplier<EntityType<CarrionHound>> HOUND = TYPES.register("carrion_hound", () ->
            EntityType.Builder.of(CarrionHound::new,MobCategory.MONSTER).sized(1.38F,1.48F)
                    .clientTrackingRange(8).updateInterval(2).build("afterfall:carrion_hound"));
    static final Supplier<EntityType<Pallbearer>> PALLBEARER = TYPES.register("pallbearer", () ->
            EntityType.Builder.of(Pallbearer::new,MobCategory.MONSTER).sized(1.32F,2.73F)
                    .clientTrackingRange(8).updateInterval(2).build("afterfall:pallbearer"));
    static final Supplier<EntityType<Knellback>> KNELLBACK = TYPES.register("knellback", () ->
            EntityType.Builder.of(Knellback::new, MobCategory.MONSTER).sized(1.35F, 1.55F)
                    .clientTrackingRange(8).build("afterfall:knellback"));
    static final Supplier<EntityType<Survivor>> HUMAN = TYPES.register("survivor", () ->
            EntityType.Builder.of(Survivor::new, MobCategory.CREATURE).sized(0.6F, 1.8F)
                    .clientTrackingRange(10).build("afterfall:survivor"));

    static void register(IEventBus bus) {
        TYPES.register(bus);
        bus.addListener(Population::attributes);
        bus.addListener(Population::placements);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, Population::spawns);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, Population::join);
        NeoForge.EVENT_BUS.addListener(Population::flush);
    }

    // NaturalSpawner checks that the selected entry is still in the pool by identity.
    private static MobSpawnSettings.SpawnerData pack;
    private static MobSpawnSettings.SpawnerData solitary, bearer, hounds, bloom, thicket, flower, maw;

    private static void placements(RegisterSpawnPlacementsEvent event) {
        event.register(ZOMBIE.get(), SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                Monster::checkMonsterSpawnRules, RegisterSpawnPlacementsEvent.Operation.REPLACE);
        pack = new MobSpawnSettings.SpawnerData(ZOMBIE.get(), 100, 1, 4);
        event.register(KNELLBACK.get(), SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                (type, world, reason, pos, random) -> Knellback.habitat(world.getLevel(), pos)
                        && Monster.checkMonsterSpawnRules(type, world, reason, pos, random),
                RegisterSpawnPlacementsEvent.Operation.REPLACE);
        event.register(PALLBEARER.get(), SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                (type, world, reason, pos, random) -> Pallbearer.habitat(world.getLevel(),pos)
                        && Monster.checkMonsterSpawnRules(type,world,reason,pos,random),
                RegisterSpawnPlacementsEvent.Operation.REPLACE);
        for (var plant:java.util.List.of(RATTLEPOD.get(),SUNVEIL.get())) {
            event.register(plant, SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    (type, world, reason, pos, random) -> ColonyPlant.habitat(world.getLevel(),pos)
                            && Monster.checkAnyLightMonsterSpawnRules(type,world,reason,pos,random),
                    RegisterSpawnPlacementsEvent.Operation.REPLACE);
        }
        event.register(GUTMAW.get(), SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                (type, world, reason, pos, random) -> ColonyPlant.habitat(world.getLevel(),pos)
                        && Monster.checkAnyLightMonsterSpawnRules(type,world,reason,pos,random),
                RegisterSpawnPlacementsEvent.Operation.REPLACE);
        maw = new MobSpawnSettings.SpawnerData(GUTMAW.get(),1,1,1);
        thicket = new MobSpawnSettings.SpawnerData(RATTLEPOD.get(),3,1,2);
        flower = new MobSpawnSettings.SpawnerData(SUNVEIL.get(),1,1,1);
        event.register(BLOOM.get(), SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                (type, world, reason, pos, random) -> Bloom.habitat(world.getLevel(),pos)
                        && Monster.checkMonsterSpawnRules(type,world,reason,pos,random),
                RegisterSpawnPlacementsEvent.Operation.REPLACE);
        bloom = new MobSpawnSettings.SpawnerData(BLOOM.get(),1,1,1);
        event.register(HOUND.get(), SpawnPlacementTypes.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                (type, world, reason, pos, random) -> CarrionHound.habitat(world.getLevel(),pos)
                        && Monster.checkMonsterSpawnRules(type,world,reason,pos,random),
                RegisterSpawnPlacementsEvent.Operation.REPLACE);
        hounds = new MobSpawnSettings.SpawnerData(HOUND.get(), 6, 2, 3);
        bearer = new MobSpawnSettings.SpawnerData(PALLBEARER.get(), 1, 1, 1);
        solitary = new MobSpawnSettings.SpawnerData(KNELLBACK.get(), 1, 1, 1);
    }

    static void spawns(LevelEvent.PotentialSpawns event) {
        if (!AfterfallConfig.ALPHA1_OUTBREAK.get()) return;
        if (event.getMobCategory() != MobCategory.MONSTER) {
            event.setCanceled(true);
            return;
        }
        var entries = event.getSpawnerDataList();
        if (entries.isEmpty()) return;
        boolean zombieHabitat = entries.stream().anyMatch(entry -> entry.type == EntityType.ZOMBIE
                || entry.type == EntityType.HUSK || entry.type == EntityType.ZOMBIE_VILLAGER
                || entry.type == ZOMBIE.get());
        for (int i = entries.size() - 1; i >= 0; i--) event.removeSpawnerData(entries.get(i));
        if (zombieHabitat) event.addSpawnerData(pack);
        if (zombieHabitat && AfterfallConfig.COLONY_PLANTS.get()) {
            event.addSpawnerData(thicket);
            event.addSpawnerData(flower);
            event.addSpawnerData(maw);
        }
        if (zombieHabitat && AfterfallConfig.BLOOM_ENCOUNTERS.get()) event.addSpawnerData(bloom);
        if (zombieHabitat && AfterfallConfig.HOUND_ENCOUNTERS.get()) event.addSpawnerData(hounds);
        if (zombieHabitat && Pallbearer.encounters()) event.addSpawnerData(bearer);
        if (zombieHabitat && AfterfallConfig.KNELLBACK_ENCOUNTERS.get()) event.addSpawnerData(solitary);
    }

    private static void attributes(EntityAttributeCreationEvent event) {
        event.put(ZOMBIE.get(), Zombie.createAttributes().build());
        for (var plant:java.util.List.of(RATTLEPOD.get(),SUNVEIL.get())) {
            event.put(plant, Monster.createMonsterAttributes()
                    .add(Attributes.MAX_HEALTH,plant==SUNVEIL.get()?16:12).add(Attributes.MOVEMENT_SPEED,0)
                    .add(Attributes.KNOCKBACK_RESISTANCE,1).build());
        }
        event.put(GUTMAW.get(), Monster.createMonsterAttributes()
                .add(Attributes.MAX_HEALTH,32).add(Attributes.MOVEMENT_SPEED,0)
                .add(Attributes.KNOCKBACK_RESISTANCE,1).build());
        event.put(BLOOM.get(), Monster.createMonsterAttributes()
                .add(Attributes.MAX_HEALTH,22).add(Attributes.MOVEMENT_SPEED,0)
                .add(Attributes.KNOCKBACK_RESISTANCE,1).build());
        event.put(HOUND.get(), Monster.createMonsterAttributes()
                .add(Attributes.MAX_HEALTH,20).add(Attributes.MOVEMENT_SPEED,.31)
                .add(Attributes.FOLLOW_RANGE,20).add(Attributes.ATTACK_DAMAGE,4).build());
        event.put(PALLBEARER.get(), Monster.createMonsterAttributes()
                .add(Attributes.MAX_HEALTH,32).add(Attributes.MOVEMENT_SPEED,.212)
                .add(Attributes.FOLLOW_RANGE,24).add(Attributes.ATTACK_DAMAGE,3)
                .add(Attributes.KNOCKBACK_RESISTANCE,.38).build());
        event.put(KNELLBACK.get(), Monster.createMonsterAttributes()
                .add(Attributes.MAX_HEALTH, 22).add(Attributes.ATTACK_DAMAGE, 5)
                .add(Attributes.MOVEMENT_SPEED, .33).build());
        event.put(HUMAN.get(), Mob.createMobAttributes().add(Attributes.MOVEMENT_SPEED, 0.28)
                .add(Attributes.ATTACK_DAMAGE, 5).add(Attributes.FOLLOW_RANGE, 24).build());
    }

    // Joining can happen inside chunk deserialization. Defer world access until the level ticks.
    private static final Map<ServerLevel, ArrayDeque<Mob>> pending = new WeakHashMap<>();

    static void join(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof Mob mob)
                || !AfterfallConfig.ALPHA1_OUTBREAK.get()) return;
        var type = mob.getType();
        if (mob instanceof ColonyPlant || mob instanceof Gutmaw) return;
        if (type == HUMAN.get() || type == ZOMBIE.get() || type == BLOOM.get() || type == HOUND.get() || type == PALLBEARER.get() || type == KNELLBACK.get()) return;
        event.setCanceled(true);
        if (type == EntityType.ZOMBIE || type == EntityType.HUSK || type == EntityType.DROWNED
                || type == EntityType.ZOMBIE_VILLAGER || type == EntityType.VILLAGER
                || type == EntityType.IRON_GOLEM) {
            pending.computeIfAbsent(level, key -> new ArrayDeque<>()).add(mob);
        }
    }

    static void flush(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var queue = pending.remove(level);
        if (queue == null) return;
        for (Mob source : queue) {
            if (!level.hasChunkAt(source.blockPosition()) || level.getEntity(source.getUUID()) != null) continue;
            Mob replacement;
            if (source instanceof Zombie) {
                replacement = ZOMBIE.get().create(level);
            } else {
                Survivor npc = HUMAN.get().create(level);
                if (source instanceof Villager person) {
                    if (person.getVillagerData().getProfession() == VillagerProfession.CLERIC
                            || Math.floorMod(source.getUUID().hashCode(), 4) == 0) npc.setRole(Survivor.MEDIC);
                } else {
                    npc.setRole(Survivor.GUARD);
                }
                replacement = npc;
            }
            replacement.copyPosition(source);
            replacement.setUUID(source.getUUID());
            replacement.setCustomName(source.getCustomName());
            replacement.setNoAi(source.isNoAi());
            if (source.isPersistenceRequired()) replacement.setPersistenceRequired();
            for (var slot : EquipmentSlot.values()) {
                if (slot != EquipmentSlot.BODY) replacement.setItemSlot(slot, source.getItemBySlot(slot).copy());
            }
            if (replacement instanceof Infected infected) infected.initialize(level);
            level.addFreshEntity(replacement);
        }
    }
}
