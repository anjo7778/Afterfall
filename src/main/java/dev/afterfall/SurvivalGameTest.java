package dev.afterfall;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class SurvivalGameTest {
    private SurvivalGameTest() {}

    // Only switch the flag in the isolated GameTest process. Never edit a player's config.
    private static void preview(GameTestHelper helper, Runnable assertions) {
        var flag = AfterfallConfig.ALPHA1_OUTBREAK;
        boolean previous = flag.get();
        boolean isolated = helper.getLevel().getServer() instanceof GameTestServer;
        helper.assertTrue(isolated || previous, "enable alpha1Outbreak to run survival tests in a world");
        try {
            if (isolated) flag.set(true);
            assertions.run();
        } finally {
            if (isolated) flag.set(previous);
        }
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 80)
    public static void civilianEntersVanillaShelterActivity(GameTestHelper helper) {
        // Keep one placement batch. Give the synchronous damage fixtures time to
        // discard their actors before testing the downstream brain response.
        helper.runAfterDelay(5, () -> checkShelter(helper));
    }

    private static void checkShelter(GameTestHelper helper) {
        // Isolate the downstream brain behavior from the damage source. No zombie is
        // present for the listener to see, so ordinary monster detection cannot pass it.
        var caller = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 0, 1, 0);
        caller.setSilent(false);
        var witness = helper.spawn(EntityType.VILLAGER, 0, 1, 0);
        helper.assertTrue(helper.getLevel().getEntitiesOfClass(Zombie.class,
                witness.getBoundingBox().inflate(16)).isEmpty(), "zombie nearby invalidates shelter control");
        helper.assertTrue(!witness.getBrain().isActive(Activity.HIDE), "already hiding before warning");
        CivilianAlerts.warn(helper.getLevel(), caller);
        caller.discard();
        helper.succeedWhen(() -> {
            helper.assertTrue(witness.getBrain().isActive(Activity.HIDE), "vanilla hiding did not start");
            witness.discard();
        });
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void localDistressInterruptsFirstAid(GameTestHelper helper) {
        preview(helper, () -> {
            var level = helper.getLevel();
            var victim = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 0, 1, 0);
            victim.setSilent(false);
            var cleric = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 0, 1, 0);
            cleric.setVillagerData(cleric.getVillagerData().setProfession(VillagerProfession.CLERIC));
            var zombie = helper.spawnWithNoFreeWill(EntityType.ZOMBIE, 0, 1, 0);
            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            player.setHealth(10);
            player.setShiftKeyDown(true);
            var bell = MemoryModuleType.HEARD_BELL_TIME;
            helper.assertTrue(!CivilianAlerts.inDanger(cleric), "safe cleric starts in danger");
            victim.hurt(level.damageSources().mobAttack(zombie), 3);
            helper.assertTrue(cleric.getBrain().hasMemoryValue(bell), "missing nearby distress signal");
            helper.assertTrue(CivilianAlerts.inDanger(cleric), "alerted cleric ignored danger");
            var request = new PlayerInteractEvent.EntityInteract(player, InteractionHand.MAIN_HAND, cleric);
            EmergencyCare.interact(request);
            helper.assertTrue(request.isCanceled() && player.getHealth() == 10, "treatment during alarm");
            cleric.getBrain().eraseMemory(bell);
            CivilianAlerts.warn(level, victim);
            helper.assertTrue(!CivilianAlerts.inDanger(cleric), "repeat alarm or lingering danger");
            long now = level.getGameTime();
            helper.assertTrue(!CivilianAlerts.ready(victim, now + 199), "cooldown ended early");
            helper.assertTrue(CivilianAlerts.ready(victim, now + 200), "cooldown failed to expire");
            victim.discard();
            cleric.discard();
            zombie.discard();
        });
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void quietAndDistantVillagersStayUnaffected(GameTestHelper helper) {
        preview(helper, () -> {
            var level = helper.getLevel();
            var victim = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 0, 1, 0);
            victim.setSilent(false);
            var listener = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 0, 1, 0);
            var bell = MemoryModuleType.HEARD_BELL_TIME;
            victim.hurt(level.damageSources().fall(), 2);
            helper.assertTrue(!listener.getBrain().hasMemoryValue(bell), "fall triggered distress");
            victim.setSilent(true);
            CivilianAlerts.warn(level, victim);
            helper.assertTrue(!listener.getBrain().hasMemoryValue(bell), "silent victim called out");
            victim.setSilent(false);
            victim.moveTo(listener.getX() + 13, listener.getY(), listener.getZ() + 13);
            CivilianAlerts.warn(level, victim);
            helper.assertTrue(!listener.getBrain().hasMemoryValue(bell), "warning reached outside radius");
            victim.discard();
            listener.discard();
        });
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void woundsAndBandages(GameTestHelper helper) {
        preview(helper, () -> {
            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            var zombie = helper.spawnWithNoFreeWill(EntityType.ZOMBIE, 0, 1, 0);
            var attack = player.damageSources().mobAttack(zombie);
            var bandage = Afterfall.BANDAGE.get();
            var stack = new ItemStack(bandage, 2);
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            player.setHealth(player.getMaxHealth());
            Wounds.injure(player, attack, 1);
            Wounds.injure(player, player.damageSources().fall(), 5);
            helper.assertTrue(!Wounds.needsCare(player), "wrong source or damage threshold");
            bandage.finishUsingItem(stack, player.level(), player);
            helper.assertTrue(stack.getCount() == 2, "wasted bandage at full health");
            player.hurt(attack, 4);
            helper.assertTrue(Wounds.remaining(player) == 60, "damage event did not start bleeding");
            Wounds.second(player);
            Wounds.injure(player, attack, 4);
            helper.assertTrue(Wounds.remaining(player) == 59, "wound did not start or stacked");
            player.setHealth(10);
            bandage.use(player.level(), player, InteractionHand.MAIN_HAND);
            helper.assertTrue(player.isUsingItem() && stack.getCount() == 2, "charged before use finished");
            player.releaseUsingItem();
            helper.assertTrue(!player.isUsingItem() && !player.getCooldowns().isOnCooldown(bandage)
                    && player.getHealth() == 10 && Wounds.remaining(player) == 59 && stack.getCount() == 2,
                    "interruption changed health, wound, stack or cooldown");

            player.getFoodData().setFoodLevel(13);
            var restored = helper.makeMockPlayer(GameType.SURVIVAL);
            restored.load(player.saveWithoutId(new CompoundTag()));
            var savedStack = restored.getMainHandItem();
            helper.assertTrue(Wounds.remaining(restored) == 59 && restored.getFoodData().getFoodLevel() == 13,
                    "player reload changed bleeding or hunger");
            helper.assertTrue(savedStack.is(bandage) && savedStack.getCount() == 2,
                    "interrupted treatment changed saved supplies");
            Wounds.second(restored);
            helper.assertTrue(Wounds.remaining(restored) == 58, "wound did not resume");
            bandage.finishUsingItem(savedStack, restored.level(), restored);
            helper.assertTrue(restored.getHealth() == 12 && Wounds.remaining(restored) == 0, "treatment failed");
            helper.assertTrue(savedStack.getCount() == 1 && restored.getCooldowns().isOnCooldown(bandage),
                    "wrong charge or cooldown");
            var recovered = helper.makeMockPlayer(GameType.SURVIVAL);
            recovered.load(restored.saveWithoutId(new CompoundTag()));
            helper.assertTrue(Wounds.remaining(recovered) == 0 && recovered.getHealth() == 12
                    && recovered.getMainHandItem().is(bandage) && recovered.getMainHandItem().getCount() == 1,
                    "reload after treatment reopened the wound or changed supplies");
            zombie.discard();
        });
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void clericTreatsBleedingAndWoundsExpire(GameTestHelper helper) {
        preview(helper, () -> {
            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            var zombie = helper.spawnWithNoFreeWill(EntityType.ZOMBIE, 0, 1, 0);
            var attack = player.damageSources().mobAttack(zombie);
            var data = new RegionalOutbreak();
            var district = new District(0, 0);
            player.setHealth(player.getMaxHealth());
            Wounds.injure(player, attack, 3);
            EmergencyCare.treat(player, data, 0, district);
            helper.assertTrue(Wounds.remaining(player) == 0 && data.report(0, district).aid() == 3,
                    "cleric did not stop bleeding at full health");
            Wounds.injure(player, attack, 3);
            player.setHealth(10);
            for (int i = 0; i < 10; i++) Wounds.second(player);
            helper.assertTrue(player.getHealth() == 9, "missing bleeding damage");
            player.setHealth(1);
            for (int i = 0; i < 50; i++) Wounds.second(player);
            helper.assertTrue(player.getHealth() == 1 && Wounds.remaining(player) == 0,
                    "bleeding killed player or failed to expire");
            zombie.discard();
        });
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void salvageConsumesClothAndWearsShears(GameTestHelper helper) {
        preview(helper, () -> {
            var level = helper.getLevel();
            var shears = new ItemStack(Items.SHEARS);
            var cloth = new ItemStack(Items.RED_CARPET);
            var grid = CraftingInput.of(2, 1, List.of(cloth, shears));
            var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level)
                    .orElseThrow().value();
            for (var entry : BuiltInRegistries.ITEM
                    .getTag(ItemTags.WOOL_CARPETS).orElseThrow()) {
                var otherColor = CraftingInput.of(2, 1, List.of(new ItemStack(entry.value()), shears));
                helper.assertTrue(recipe.matches(otherColor, level), "carpet color failed to craft");
            }
            helper.assertTrue(!recipe.matches(CraftingInput.of(2, 1, List.of(
                    new ItemStack(Items.MOSS_CARPET), shears)), level), "accepted moss as cloth");
            var output = recipe.assemble(grid, level.registryAccess());
            helper.assertTrue(output.is(Afterfall.BANDAGE.get()) && output.getCount() == 1, "incorrect output");
            var left = recipe.getRemainingItems(grid);
            helper.assertTrue(left.get(0).isEmpty() && left.get(1).getDamageValue() == 1
                    && shears.getDamageValue() == 0, "cloth or tool cost incorrect");
            shears.setDamageValue(shears.getMaxDamage() - 1);
            helper.assertTrue(recipe.getRemainingItems(grid).get(1).isEmpty(), "broken tool returned");
            helper.assertTrue(!recipe.matches(CraftingInput.of(2, 1, List.of(cloth, cloth)), level),
                    "crafting without shears");
        });
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void scavengeTreatAndReloadAfterCollapse(GameTestHelper helper) {
        preview(helper, () -> {
            var level = helper.getLevel();
            var registries = level.registryAccess();
            var world = new RegionalOutbreak();
            var bandage = Afterfall.BANDAGE.get();
            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            var district = District.at(player.getBlockX(), player.getBlockZ());
            long seed = level.getSeed();
            world.advance(OutbreakCalendar.day(0));
            helper.assertTrue(OutbreakBroadcasts.deliver(player, world, seed)
                    && world.report(seed, district).stage() == District.Stage.OPEN, "missing Day 1 service or bulletin");

            // Empty a real loot table container before the district goes offline.
            ChestBlockEntity cache = null;
            ItemStack found = ItemStack.EMPTY;
            for (long roll = 1; roll <= 32 && found.isEmpty(); roll++) {
                cache = chest(helper);
                cache.setLootTable(BuiltInLootTables.VILLAGE_PLAINS_HOUSE, roll);
                cache.unpackLootTable(null);
                for (int slot = 0; slot < cache.getContainerSize(); slot++) {
                    if (cache.getItem(slot).is(bandage)) {
                        found = cache.removeItem(slot, 1);
                        break;
                    }
                }
            }
            helper.assertTrue(!found.isEmpty(), "no bandage in sampled village caches");
            cache.clearContent();
            player.setItemInHand(InteractionHand.MAIN_HAND, found);

            world.advance(OutbreakCalendar.day(8L * 24_000));
            helper.assertTrue(OutbreakBroadcasts.deliver(player, world, seed)
                    && world.report(seed, district).stage() == District.Stage.OFFLINE, "missing collapse or bulletin");
            var zombie = helper.spawnWithNoFreeWill(EntityType.ZOMBIE, 0, 1, 0);
            player.hurt(level.damageSources().mobAttack(zombie), 4);
            zombie.discard();
            helper.assertTrue(Wounds.remaining(player) > 0, "survivor was not bleeding");
            helper.assertTrue(EmergencyCare.treat(player, world, seed, district).equals("closed"),
                    "closed district still provided first aid");

            var reloadedWorld = RegionalOutbreak.load(world.save(new CompoundTag(), registries), registries);
            var reloadedPlayer = helper.makeMockPlayer(GameType.SURVIVAL);
            reloadedPlayer.load(player.saveWithoutId(new CompoundTag()));
            var reloadedCache = chest(helper);
            reloadedCache.loadWithComponents(cache.saveWithoutMetadata(registries), registries);
            reloadedCache.unpackLootTable(null);
            helper.assertTrue(reloadedWorld.day() == 9
                    && EmergencyCare.treat(reloadedPlayer, reloadedWorld, seed, district).equals("closed"),
                    "reload reopened the district");
            helper.assertTrue(!OutbreakBroadcasts.deliver(reloadedPlayer, reloadedWorld, seed),
                    "reload replayed the collapse bulletin");
            helper.assertTrue(reloadedCache.isEmpty() && reloadedCache.getLootTable() == null,
                    "reload refilled the cache");
            var supplies = reloadedPlayer.getMainHandItem();
            helper.assertTrue(Wounds.remaining(reloadedPlayer) > 0 && supplies.is(bandage) && supplies.getCount() == 1,
                    "reload lost wound or scavenged bandage");
            bandage.finishUsingItem(supplies, level, reloadedPlayer);
            helper.assertTrue(reloadedPlayer.isAlive() && Wounds.remaining(reloadedPlayer) == 0 && supplies.isEmpty(),
                    "scavenged bandage did not stop the wound after collapse");
        });
    }

    private static ChestBlockEntity chest(GameTestHelper helper) {
        var chest = new ChestBlockEntity(helper.absolutePos(BlockPos.ZERO), Blocks.CHEST.defaultBlockState());
        chest.setLevel(helper.getLevel());
        return chest;
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void depletedLootStaysEmpty(GameTestHelper helper) {
        preview(helper, () -> {
            var registries = helper.getLevel().registryAccess();
            var bandage = Afterfall.BANDAGE.get();
            int hits = 0;
            long successfulSeed = 0;
            for (long seed = 1; seed <= 32; seed++) {
                var house = chest(helper);
                house.setLootTable(BuiltInLootTables.VILLAGE_PLAINS_HOUSE, seed);
                house.unpackLootTable(null);
                int found = house.countItem(bandage);
                helper.assertTrue(found <= 1, "duplicate supply roll");
                if (found > 0) {
                    hits++;
                    successfulSeed = seed;
                    house.clearContent();
                    var reopened = chest(helper);
                    reopened.loadWithComponents(house.saveWithoutMetadata(registries), registries);
                    reopened.unpackLootTable(null);
                    helper.assertTrue(reopened.isEmpty() && reopened.getLootTable() == null, "loot respawned");
                }
                var dungeon = chest(helper);
                dungeon.setLootTable(BuiltInLootTables.SIMPLE_DUNGEON, seed);
                dungeon.unpackLootTable(null);
                helper.assertTrue(dungeon.countItem(bandage) == 0, "unrelated table changed");
            }
            helper.assertTrue(hits > 0 && hits < 32, "missing or guaranteed medical loot");
            if (helper.getLevel().getServer() instanceof GameTestServer) {
                checkDisabled(helper, successfulSeed);
            }
        });
    }

    // preview() restores the previous flag in its finally block.
    private static void checkDisabled(GameTestHelper helper, long seed) {
        AfterfallConfig.ALPHA1_OUTBREAK.set(false);
        var level = helper.getLevel();
        var bandage = Afterfall.BANDAGE.get();
        var house = chest(helper);
        house.setLootTable(BuiltInLootTables.VILLAGE_PLAINS_HOUSE, seed);
        house.unpackLootTable(null);
        helper.assertTrue(house.countItem(bandage) == 0, "disabled loot still generated");
        var grid = CraftingInput.of(2, 1, List.of(new ItemStack(Items.SHEARS), new ItemStack(Items.WHITE_CARPET)));
        helper.assertTrue(level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level).isEmpty(),
                "disabled salvage still matched");
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var zombie = helper.spawnWithNoFreeWill(EntityType.ZOMBIE, 0, 1, 0);
        player.hurt(player.damageSources().mobAttack(zombie), 4);
        helper.assertTrue(Wounds.remaining(player) == 0, "disabled injury still applied");
        zombie.discard();
        var stack = new ItemStack(bandage);
        player.setHealth(10);
        bandage.finishUsingItem(stack, level, player);
        helper.assertTrue(player.getHealth() == 10 && stack.getCount() == 1, "disabled item healed player");
    }
}
