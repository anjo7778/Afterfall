package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Unbreakable;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class InfectionGameTest {
    private InfectionGameTest() {}

    // Simulate just the optional tag on an otherwise ordinary direct hit. No registry changes.
    private static DamageSource taggedBullet(DamageSource hit) {
        return new DamageSource(hit.typeHolder(), hit.getDirectEntity()) {
            @Override
            public boolean is(TagKey<DamageType> tag) {
                return "tacz:bullets".equals(tag.location().toString()) || super.is(tag);
            }
        };
    }

    private static void preview(GameTestHelper helper, Runnable check) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        var outbreak = AfterfallConfig.ALPHA1_OUTBREAK;
        var infection = AfterfallConfig.INFECTION;
        boolean previous = outbreak.get();
        boolean previousInfection = infection.get();
        try {
            outbreak.set(true);
            infection.set(true);
            if (ModList.get().isLoaded("contagion")) {
                helper.assertTrue(!Infection.enabled(), "two infection systems active");
            } else {
                check.run();
            }
        } finally {
            infection.set(previousInfection);
            outbreak.set(previous);
        }
        helper.succeed();
    }

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void suppressAndResumeOnReload(GameTestHelper helper) {
        preview(helper, () -> {
            var level = helper.getLevel();
            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            var input = CraftingInput.of(2, 2, List.of(new ItemStack(Items.SUGAR), new ItemStack(Items.CHARCOAL),
                    ItemStack.EMPTY, new ItemStack(Items.PAPER)));
            var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level).orElseThrow().value();
            var dose = recipe.assemble(input, level.registryAccess());
            helper.assertTrue(dose.is(Afterfall.SUPPRESSANT.get()) && dose.getCount() == 1, "wrong field recipe");
            dose.setCount(2);
            player.setItemInHand(InteractionHand.MAIN_HAND, dose);
            dose.use(level, player, InteractionHand.MAIN_HAND);
            helper.assertTrue(dose.getCount() == 2, "wasted on a healthy player");
            helper.assertTrue(Infection.expose(player, Exposure.BITE, EquipmentSlot.HEAD, 99), "exposed bite missed");
            for (int i = 0; i < 35; i++) Infection.second(player);
            int left = Infection.ONSET - 35;
            Wounds.treat(player, 4);
            helper.assertTrue(Infection.remaining(player) == left, "wound care changed infection");
            dose.use(level, player, InteractionHand.MAIN_HAND);
            Infection.second(player);
            dose.use(level, player, InteractionHand.MAIN_HAND);
            helper.assertTrue(dose.getCount() == 1 && Infection.reserve(player) == Infection.DOSE - 1,
                    "premature repeat spent or extended a dose");

            var restored = helper.makeMockPlayer(GameType.SURVIVAL);
            restored.load(player.saveWithoutId(new CompoundTag()));
            helper.assertTrue(Infection.remaining(restored) == left && Infection.reserve(restored) == Infection.DOSE - 1
                    && restored.getMainHandItem().getCount() == 1, "reload changed dose or disease");
            AfterfallConfig.INFECTION.set(false);
            Infection.second(restored);
            helper.assertTrue(!recipe.matches(input, level) && Infection.reserve(restored) == Infection.DOSE - 1,
                    "disabled system crafted or ticked");
            AfterfallConfig.INFECTION.set(true);
            for (int i = 1; i < Infection.DOSE; i++) Infection.second(restored);
            helper.assertTrue(Infection.remaining(restored) == left && Infection.reserve(restored) == 0,
                    "suppression advanced or reset the disease");
            Infection.second(restored);
            helper.assertTrue(Infection.remaining(restored) == left - 1 && Infection.suppress(restored),
                    "failed to resume or renew");
        });
    }

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void fieldTreatmentThroughCollapse(GameTestHelper helper) {
        preview(helper, () -> {
            var level = helper.getLevel();
            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            var ledger = new RegionalOutbreak();
            var district = new District(0, 0);
            helper.assertTrue(Infection.expose(player, Exposure.BITE, EquipmentSlot.HEAD, 99), "initial bite");
            player.getInventory().setItem(9, new ItemStack(Items.PAPER, 4));
            player.getInventory().setItem(10, new ItemStack(Items.SUGAR, 4));
            player.getInventory().setItem(11, new ItemStack(Items.CHARCOAL, 4));

            // Advance every medical second for eight vanilla days. No illness time is skipped.
            // Start treatment with ten minutes left and use a new dose only when the old one expires.
            int doses = 0;
            int afterClosure = 0;
            for (int second = 0; second < 8 * 1200; second++) {
                ledger.advance(OutbreakCalendar.day(second * 20L));
                if (second == 6000) {
                    helper.assertTrue(ledger.report(0, district).stage() == District.Stage.OFFLINE, "clinic still open");
                    var saved = player.saveWithoutId(new CompoundTag());
                    player = helper.makeMockPlayer(GameType.SURVIVAL);
                    player.load(saved);
                    ledger = RegionalOutbreak.load(ledger.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
                    helper.assertTrue(ledger.readable() && ledger.report(0, district).aid() == 0
                            && Infection.remaining(player) == 600 && Infection.reserve(player) == 600,
                            "reload changed care or timers");
                }
                if (Infection.remaining(player) <= 600 && Infection.reserve(player) == 0) {
                    var inventory = player.getInventory();
                    var input = CraftingInput.of(2, 2, List.of(inventory.getItem(9), inventory.getItem(10),
                            inventory.getItem(11), ItemStack.EMPTY));
                    var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level)
                            .orElseThrow().value();
                    var dose = recipe.assemble(input, level.registryAccess());
                    helper.assertTrue(dose.is(Afterfall.SUPPRESSANT.get()) && dose.getCount() == 1,
                            "field recipe unavailable");
                    // The recipe manager returns the result. Model the three input debits explicitly.
                    for (int slot = 9; slot <= 11; slot++) inventory.removeItem(slot, 1);
                    player.setItemInHand(InteractionHand.MAIN_HAND, dose);
                    dose.use(level, player, InteractionHand.MAIN_HAND);
                    helper.assertTrue(dose.isEmpty() && Infection.reserve(player) == Infection.DOSE, "renewal failed");
                    doses++;
                    if (ledger.report(0, district).stage() == District.Stage.OFFLINE) afterClosure++;
                }
                Infection.second(player);
            }
            ledger.advance(OutbreakCalendar.day(8L * 24000));
            helper.assertTrue(player.isAlive() && ledger.day() == 9 && doses == 4 && afterClosure == 2
                    && Infection.remaining(player) == 600 && Infection.reserve(player) == 600,
                    "wrong Day 9 outcome");
            for (int slot = 9; slot <= 11; slot++) {
                helper.assertTrue(player.getInventory().getItem(slot).isEmpty(), "unspent ingredient");
            }
            LogUtils.getLogger().info("AF_COURSE seconds=9600 doses={} afterClosure={} remaining={} reserve={}",
                    doses, afterClosure, Infection.remaining(player), Infection.reserve(player));
        });
    }

    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void secondAttackerCannotStealOrExtendGrab(GameTestHelper helper) {
        preview(helper, () -> {
            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            var first = helper.spawnWithNoFreeWill(EntityType.ZOMBIE, 3, 1, 4);
            var other = helper.spawnWithNoFreeWill(EntityType.HUSK, 5, 1, 4);
            player.moveTo(first.getX() + 1, first.getY(), first.getZ());
            long now = helper.getLevel().getGameTime();
            try {
                Infection.grab(player, first, now);
                helper.assertTrue(!Infection.consumeGrab(player, other), "other attacker took bite");
                Infection.grab(player, other, now);
                helper.assertTrue(!Infection.consumeGrab(player, other), "other attacker replaced live grip");
                helper.assertTrue(Infection.consumeGrab(player, first), "original grab was lost");
                helper.assertTrue(!Infection.consumeGrab(player, first), "bite repeated");
                Infection.grab(player, first, now - 61);
                Infection.grab(player, other, now);
                helper.assertTrue(!Infection.consumeGrab(player, other), "stale contact extended");
                Infection.grab(player, first, now);
                first.discard();
                Infection.checkContact();
                Infection.grab(player, other, now);
                helper.assertTrue(Infection.consumeGrab(player, other), "removed attacker blocked new grab");
            } finally {
                first.discard();
                other.discard();
            }
        });
    }

    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void reflectionDoesNotConsumeGrab(GameTestHelper helper) {
        preview(helper, () -> {
            var level = helper.getLevel();
            var sources = level.damageSources();
            var zombie = helper.spawnWithNoFreeWill(EntityType.ZOMBIE, 3, 1, 4);
            var victim = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 4, 1, 4);
            try {
                var reflected = sources.thorns(zombie);
                helper.assertTrue(reflected.getDirectEntity() == zombie && zombie.hasLineOfSight(victim),
                        "invalid reflected hit fixture");
                Infection.grab(victim, zombie, level.getGameTime());
                float before = victim.getHealth();
                helper.assertTrue(victim.hurt(reflected, 3) && victim.getHealth() < before
                        && Infection.remaining(victim) == 0, "Thorns completed a bite or caused no damage");
                helper.assertTrue(Infection.consumeGrab(victim, zombie), "Thorns consumed the active grab");

                var bullet = taggedBullet(sources.mobAttack(zombie));
                helper.assertTrue(bullet.getDirectEntity() == zombie && bullet.getEntity() == zombie
                        && !bullet.is(DamageTypeTags.IS_PROJECTILE), "wrong synthetic damage attribution");
                Infection.grab(victim, zombie, level.getGameTime());
                victim.invulnerableTime = 0;
                before = victim.getHealth();
                helper.assertTrue(victim.hurt(bullet, 3) && victim.getHealth() < before
                        && Infection.remaining(victim) == 0 && Infection.consumeGrab(victim, zombie),
                        "tagged bullet lost its damage or completed a bite");
                LogUtils.getLogger().info("AF_BULLET PASS synthetic direct=1 damage=1 bite=0 grabPreserved=1");

                Infection.grab(victim, zombie, level.getGameTime());
                victim.invulnerableTime = 0;
                helper.assertTrue(victim.hurt(sources.mobAttack(zombie), 4)
                        && Infection.remaining(victim) == Infection.ONSET && !Infection.consumeGrab(victim, zombie),
                        "the melee control did not complete a fresh grab exactly once");
                LogUtils.getLogger().info("AF_CONTACT PASS reflected=damage-only strike=bite");
            } finally {
                zombie.discard();
                victim.discard();
                Infection.checkContact();
            }
        });
    }

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void durableCoverageSurvivesReload(GameTestHelper helper) {
        preview(helper, () -> {
            var level = helper.getLevel();
            var intact = EntityType.VILLAGER.create(level);
            var helmet = new ItemStack(Items.IRON_HELMET);
            helmet.set(DataComponents.UNBREAKABLE, new Unbreakable(false));
            intact.setItemSlot(EquipmentSlot.HEAD, helmet);
            helper.assertTrue(!helmet.isDamageableItem() && helmet.getMaxDamage() > 0
                    && !Infection.expose(intact, Exposure.BITE, EquipmentSlot.HEAD, 25)
                    && Infection.expose(intact, Exposure.BITE, EquipmentSlot.HEAD, 24),
                    "intact unbreakable helmet lost the 25 percent bite boundary");

            var patient = EntityType.VILLAGER.create(level);
            var worn = new ItemStack(Items.IRON_HELMET);
            int max = worn.getMaxDamage();
            helper.assertTrue(max > 0 && max % 5 == 0, "iron helmet must allow exact fifths");
            worn.setDamageValue(2 * (max / 5));
            worn.set(DataComponents.UNBREAKABLE, new Unbreakable(true));
            patient.setItemSlot(EquipmentSlot.HEAD, worn);
            var restored = EntityType.VILLAGER.create(level);
            restored.load(patient.saveWithoutId(new CompoundTag()));
            var saved = restored.getItemBySlot(EquipmentSlot.HEAD);
            helper.assertTrue(saved.is(Items.IRON_HELMET) && saved.has(DataComponents.UNBREAKABLE)
                    && saved.getDamageValue() == 2 * (max / 5), "lost helmet condition on reload");
            helper.assertTrue(!Infection.expose(restored, Exposure.BITE, EquipmentSlot.HEAD, 55)
                    && Infection.expose(restored, Exposure.BITE, EquipmentSlot.HEAD, 54),
                    "unbreakable reset prior wear or removed coverage");

            var cosmetic = new ItemStack(Items.CARVED_PUMPKIN);
            cosmetic.set(DataComponents.UNBREAKABLE, new Unbreakable(false));
            patient.setItemSlot(EquipmentSlot.HEAD, cosmetic);
            helper.assertTrue(Infection.expose(patient, Exposure.BITE, EquipmentSlot.HEAD, 99),
                    "unbreakable decoration gained protection");
            LogUtils.getLogger().info("AF_COVERAGE PASS intact=25 worn=55 cosmetic=100");
        });
    }

    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void grabbedVictimAndArmor(GameTestHelper helper) {
        preview(helper, () -> {
            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            helper.assertTrue(!Infection.expose(player, Exposure.BITE, EquipmentSlot.HEAD, 50), "helmet ignored");
            player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
            var zombie = helper.spawnWithNoFreeWill(EntityType.ZOMBIE, 3, 1, 4);
            var sources = helper.getLevel().damageSources();
            var arrow = sources.arrow(EntityType.ARROW.create(helper.getLevel()), player);
            var taggedShot = new DamageSource(arrow.typeHolder(), player);
            helper.assertTrue(Wounds.isContactHit(sources.playerAttack(player))
                    && !Wounds.isContactHit(taggedBullet(sources.playerAttack(player)))
                    && !Wounds.isContactHit(sources.thorns(player))
                    && !Wounds.isContactHit(sources.explosion(player, player))
                    && !Wounds.isContactHit(arrow) && !Wounds.isContactHit(taggedShot),
                    "wrong blood splash contact classification");
            Wounds.injure(player, sources.thorns(zombie), 3);
            helper.assertTrue(Wounds.remaining(player) == 0, "Thorns started bleeding");
            Wounds.injure(player, taggedBullet(sources.mobAttack(zombie)), 3);
            helper.assertTrue(Wounds.remaining(player) == 0, "tagged bullet started melee bleeding");
            player.moveTo(zombie.getX() + 1.25, zombie.getY(), zombie.getZ());
            helper.assertTrue(zombie.hasLineOfSight(player), "bite fixture is obstructed");
            long now = helper.getLevel().getGameTime();
            Infection.grab(player, zombie, now);
            player.moveTo(zombie.getX() + 4, zombie.getY(), zombie.getZ());
            Infection.checkContact();
            player.moveTo(zombie.getX() + 1.25, zombie.getY(), zombie.getZ());
            helper.assertTrue(!Infection.consumeGrab(player, zombie), "returning restored an escaped grab");
            Infection.grab(player, zombie, now - 61);
            helper.assertTrue(!Infection.consumeGrab(player, zombie), "expired grab still bites");
            Infection.grab(player, zombie, now);
            helper.assertTrue(player.hurt(helper.getLevel().damageSources().mobAttack(zombie), 4),
                    "grabbed player received no damage");
            helper.assertTrue(Wounds.remaining(player) > 0, "missing direct hit event");
            helper.assertTrue(Infection.remaining(player) == Infection.ONSET, "second damaging hit failed to bite");
            zombie.discard();
            AfterfallConfig.ALPHA1_OUTBREAK.set(false);
            var fresh = helper.makeMockPlayer(GameType.SURVIVAL);
            helper.assertTrue(!Infection.expose(fresh, Exposure.BITE, EquipmentSlot.HEAD, 0), "disabled preview infected");
        });
    }

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void hospitalRationsBothTreatments(GameTestHelper helper) {
        preview(helper, () -> {
            var level = helper.getLevel();
            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            var post = helper.absolutePos(BlockPos.ZERO);
            var data = new RegionalOutbreak();
            var hospital = DistrictService.HOSPITAL;
            var staff = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 0, 1, 0);
            staff.setVillagerData(staff.getVillagerData().setProfession(VillagerProfession.CLERIC));
            try {
                helper.assertTrue(EmergencyDispatch.request(player, level, post, data, hospital, true).equals("suppressant")
                        && player.getInventory().countItem(Afterfall.SUPPRESSANT.get()) == 1, "missing hospital dose");
                helper.assertTrue(EmergencyDispatch.request(player, level, post, data, hospital).equals("hospital")
                        && player.getInventory().countItem(Afterfall.BANDAGE.get()) == 1, "missing dressing");
                helper.assertTrue(EmergencyDispatch.request(player, level, post, data, hospital, true).equals("empty")
                        && player.getInventory().countItem(Afterfall.SUPPRESSANT.get()) == 1, "duplicate medical reserve");
                AfterfallConfig.INFECTION.set(false);
                helper.assertTrue(EmergencyDispatch.request(player, level, post, new RegionalOutbreak(), hospital, true)
                        .equals("unavailable"), "disabled hospital dose");
            } finally {
                staff.discard();
            }
        });
    }

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void villagerCareAndConversion(GameTestHelper helper) {
        preview(helper, () -> {
            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            var villager = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 0, 1, 0);
            villager.setVillagerData(villager.getVillagerData().setProfession(VillagerProfession.CLERIC));
            villager.setVillagerXp(7);
            var bounds = villager.getBoundingBox().inflate(0.5);
            Infection.expose(villager, Exposure.DEEP_SCRATCH, EquipmentSlot.CHEST, 14);
            player.setShiftKeyDown(true);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.PAPER));
            var check = new PlayerInteractEvent.EntityInteract(player, InteractionHand.MAIN_HAND, villager);
            SuppressantItem.interact(check);
            helper.assertTrue(check.isCanceled() && player.getMainHandItem().is(Items.PAPER)
                    && Infection.offDuty(villager), "screening spent paper or provided treatment");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Afterfall.SUPPRESSANT.get()));
            var visit = new PlayerInteractEvent.EntityInteract(player, InteractionHand.MAIN_HAND, villager);
            SuppressantItem.interact(visit);
            helper.assertTrue(visit.isCanceled() && player.getMainHandItem().isEmpty()
                    && Infection.reserve(villager) == Infection.DOSE && !Infection.offDuty(villager), "treatment failed");
            for (int i = 1; i < Infection.DOSE + Infection.ONSET; i++) Infection.second(villager);
            helper.assertTrue(villager.isAlive() && Infection.remaining(villager) == 1, "villager turned early");
            Infection.second(villager);
            var turned = helper.getLevel().getEntitiesOfClass(ZombieVillager.class, bounds);
            helper.assertTrue(villager.isRemoved() && turned.size() == 1 && turned.getFirst().getVillagerXp() == 7
                    && turned.getFirst().getVillagerData().getProfession() == VillagerProfession.CLERIC, "conversion failed");
            turned.getFirst().discard();
        });
    }
}
