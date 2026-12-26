package dev.afterfall;

import static dev.afterfall.LogisticsTrial.require;

import com.vicmatskiv.pointblank.item.GunItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;

/** Test a single observed fire sound. Do not treat all Point Blank audio as gunfire. */
final class ProviderTrial {
    private static final ResourceLocation GLOCK = ResourceLocation.parse("pointblank:glock17");
    private static final ResourceLocation AMMO = ResourceLocation.parse("pointblank:ammo9mm");
    private static Zombie listener;
    private static int sounds, routes;

    private static void hear(PlayLevelSoundEvent event) {
        if (event.isCanceled() || !(event.getLevel() instanceof ServerLevel level)
                || level.dimension() != Level.OVERWORLD || !AfterfallConfig.ALPHA1_OUTBREAK.get()
                || !AfterfallConfig.ALPHA5_LOGISTICS.get() || ModList.get().isLoaded("zombieawareness")
                || event.getSound() == null || event.getNewVolume() <= 0
                || !GLOCK.equals(event.getSound().value().getLocation())) return;
        Vec3 point;
        if (event instanceof PlayLevelSoundEvent.AtPosition pos) point = pos.getPosition();
        else if (event instanceof PlayLevelSoundEvent.AtEntity at) point = at.getEntity().position();
        else return;
        sounds++;
        routes += ZombieHearing.investigate(level, point, 24);
    }

    static void run(ServerLevel level, int pass, int tick) {
        var pos = new BlockPos(1026, -60, 1026);
        if (tick == 60) NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, ProviderTrial::hear);
        if (pass == 1 && tick == 60) {
            require(level.isEmptyBlock(pos), "occupied");
            level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
            listener = EntityType.HUSK.create(level);
            listener.moveTo(1027.5, -60, 1032.5);
            listener.setPersistenceRequired();
            listener.goalSelector.removeAllGoals(goal -> true);
            level.addFreshEntity(listener);
            return;
        }
        var barrel = (BarrelBlockEntity) level.getBlockEntity(pos);
        var ammo = BuiltInRegistries.ITEM.get(AMMO);
        var armory = new Armory(barrel, TrialMagazine.item, ammo, 12);
        if (pass == 1 && tick == 80) {
            var player = FakePlayerFactory.getMinecraft(level);
            player.moveTo(1036.5, -60, 1032.5, 0, -30);
            var stack = new ItemStack(BuiltInRegistries.ITEM.get(GLOCK));
            var gun = (GunItem) stack.getItem();
            GunItem.initStackForCrafting(stack);
            GunItem.assignFreshItemStackId(stack);
            player.getInventory().setItem(0, stack);
            var mode = GunItem.getFireModeInstance(stack);
            GunItem.setAmmo(stack, mode, 0);

            // The provider consumes loose ammo. Unpack eight from a partial magazine first.
            barrel.setItem(Armory.MAGAZINE, new ItemStack(TrialMagazine.item));
            barrel.setItem(Armory.SUPPLY, new ItemStack(ammo, 15));
            require(armory.fill(11) == 11, "initial magazine");
            player.getInventory().setItem(1, armory.unpack(8));
            var id = GunItem.getItemStackId(stack);
            gun.handleClientReloadRequest(player, stack, id, 0, mode);
            int loaded = GunItem.getAmmo(stack, mode);
            require(loaded == 8 && player.getInventory().countItem(ammo) == 0, "reload");
            require(sounds == 0 && listener.onGround() && listener.getNavigation().isDone(), "baseline");
            gun.handleClientHitScanFireRequest(player, mode, id, 0, 1, false, false, 42L);
            int left = GunItem.getAmmo(stack, mode);
            require(left == 7, "shot");
            System.out.println("AF5 loaded=" + loaded + " left=" + left + " sounds=" + sounds + " routes=" + routes);
            require(sounds == 1 && routes == 1 && !listener.getNavigation().isDone()
                    && listener.getTarget() == null, "hearing");
            require(armory.depositEquipment(player.getInventory().removeItemNoUpdate(0)), "return gun");
            listener.discard();
        }
        var saved = barrel.getItem(Armory.EQUIPMENT);
        var mag = barrel.getItem(Armory.MAGAZINE);
        var reserve = barrel.getItem(Armory.SUPPLY);
        require(saved.is(BuiltInRegistries.ITEM.get(GLOCK)) && saved.getCount() == 1, "gun");
        require(sounds == (pass == 1 ? 1 : 0) && routes == sounds, "duplicate sound");
        require(GunItem.getAmmo(saved, GunItem.getFireModeInstance(saved)) == 7, "saved ammo");
        require(mag.is(TrialMagazine.item) && mag.getCount() == 1 && reserve.is(ammo)
                && reserve.getCount() == 4, "armory");
        var rounds = mag.get(DataComponents.CONTAINER).stream().toList();
        require(rounds.size() == 1 && rounds.getFirst().is(ammo) && rounds.getFirst().getCount() == 3, "magazine");
        System.out.println("AF5 gun=7 magazine=3 reserve=4");
    }
}
