package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class DistrictOutageGameTest {
    private DistrictOutageGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void localTreatmentDuringClosure(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "disposable server only");
        // Keep this pair of districts away from other tests that also spend a real world reserve.
        var origin = h.absolutePos(new BlockPos(1, 2, 1));
        int column = Math.floorDiv(origin.getX(), District.SIZE) + (origin.getX() > 0 ? -5 : 5);
        var base = new BlockPos(column * District.SIZE + 4, origin.getY(), (origin.getZ() & ~15) + 8);
        var chunk = new ChunkPos(base);
        var rig = new WaterRig(level, base);
        h.runAtTickTime(20, () -> {
            h.assertTrue(level.setChunkForced(chunk.x, chunk.z, true), "expected an independent treatment chunk");
            var preview = AfterfallConfig.ALPHA1_OUTBREAK;
            boolean previous = preview.get();
            try {
                preview.set(true);
                closeDistrict(h, rig);
            } catch (RuntimeException | AssertionError failure) {
                level.setChunkForced(chunk.x, chunk.z, false);
                throw failure;
            } finally {
                preview.set(previous);
            }
        });
        h.runAtTickTime(480, () -> {
            try {
                var home = District.at(base.getX(), base.getZ());
                var ledger = MunicipalWater.get(level.getDataStorage());
                var outlet = level.getCapability(Capabilities.FluidHandler.BLOCK, base, Direction.DOWN);
                var inlet = (ShelterInlet) level.getBlockEntity(base);
                h.assertTrue(RegionalOutbreak.get(level).report(level.getSeed(), home).stage() == District.Stage.OFFLINE
                        && ledger.remaining(home) == MunicipalWater.RESERVE - 500, "district reopened or charged twice");
                h.assertTrue(FluidStack.matches(outlet.getFluidInTank(0), ShelterInlet.pure(750))
                        && inlet.getEnergyStored() == 0, "local filter failed to replenish the reserve");
                var preview = AfterfallConfig.ALPHA1_OUTBREAK;
                boolean previous = preview.get();
                try {
                    preview.set(true);
                    inlet.receiveEnergy(250, false);
                    var retry = MunicipalWater.request(level, inlet);
                    h.assertTrue(retry.equals(Component.translatable("message.afterfall.water.offline",
                            0, MunicipalWater.RESERVE - 500)) && inlet.getEnergyStored() == 250
                            && ledger.remaining(home) == MunicipalWater.RESERVE - 500,
                            "service resumed after local treatment");
                } finally {
                    preview.set(previous);
                }
                for (int n = 0; n < 3; n++) draw(h, base, true);
                draw(h, base, false);
                h.assertTrue(outlet.getFluidInTank(0).isEmpty() && inlet.getEnergyStored() == 250, "extra water or charge");
                LogUtils.getLogger().info("AF_OUTAGE PASS 500 municipal + 500 local = four Pure bottles, neighbor 400");
                h.succeed();
            } finally {
                level.setChunkForced(chunk.x, chunk.z, false);
            }
        });
    }

    private static void closeDistrict(GameTestHelper h, WaterRig rig) {
        var level = rig.level();
        var base = rig.base();
        var other = base.west(5);
        var home = District.at(base.getX(), base.getZ());
        var neighbor = District.at(other.getX(), other.getZ());
        var outbreak = RegionalOutbreak.get(level);
        var ledger = MunicipalWater.get(level.getDataStorage());
        var open = District.Stage.OPEN;
        h.assertTrue(!home.equals(neighbor) && outbreak.report(level.getSeed(), home).stage() == open
                && ledger.remaining(home) == MunicipalWater.RESERVE
                && ledger.remaining(neighbor) == MunicipalWater.RESERVE, "expected two fresh districts");
        rig.install(false);
        level.setBlockAndUpdate(base.west(), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(other, ShelterInlet.BLOCK.get().defaultBlockState());
        var inlet = (ShelterInlet) level.getBlockEntity(base);
        var control = (ShelterInlet) level.getBlockEntity(other);
        var outlet = level.getCapability(Capabilities.FluidHandler.BLOCK, base, Direction.DOWN);
        var controlOut = level.getCapability(Capabilities.FluidHandler.BLOCK, other, Direction.DOWN);
        var source = EntityType.ZOMBIE.create(level);
        var damage = level.damageSources().mobAttack(source);
        int losses = 0;
        int neighborSpent = 0;
        for (var stage : District.Stage.values()) {
            while (outbreak.report(level.getSeed(), home).stage() != stage && losses < District.MAX_LOSSES) {
                // Exercise the registered civilian-loss listener without spawning mobs in the batch.
                var resident = EntityType.VILLAGER.create(level);
                resident.setPos(base.getX() + 0.5, base.getY(), base.getZ() + 0.5);
                NeoForge.EVENT_BUS.post(new LivingDeathEvent(resident, damage));
                losses++;
            }
            h.assertTrue(outbreak.report(level.getSeed(), home).stage() == stage
                    && outbreak.report(level.getSeed(), neighbor).stage() == open, "wrong district stage " + stage);
            if (stage == open) inlet.receiveEnergy(500, false);
            var message = MunicipalWater.request(level, inlet);
            String key = switch (stage) {
                case OPEN -> "imported";
                case STRAINED -> "unsafe";
                case ISOLATED, OFFLINE -> "offline";
            };
            int remaining = MunicipalWater.RESERVE - 500;
            h.assertTrue(message.equals(Component.translatable("message.afterfall.water." + key,
                    stage == open ? 500 : 0, remaining)), "wrong service message " + stage);
            h.assertTrue(ledger.remaining(home) == remaining && inlet.getEnergyStored() == (stage == open ? 0 : 500)
                    && FluidStack.matches(outlet.getFluidInTank(0), ShelterInlet.pure(500)), "bad debit " + stage);
            if (stage == open) inlet.receiveEnergy(500, false);
            control.receiveEnergy(100, false);
            MunicipalWater.request(level, control);
            neighborSpent += 100;
            h.assertTrue(ledger.remaining(neighbor) == MunicipalWater.RESERVE - neighborSpent
                    && control.getEnergyStored() == 0
                    && FluidStack.matches(controlOut.getFluidInTank(0), ShelterInlet.pure(neighborSpent)),
                    "neighbor lost service");
            LogUtils.getLogger().info("AF_OUTAGE stage={} losses={} remaining={} neighborSpent={}",
                    stage, losses, remaining, neighborSpent);
        }
        draw(h, base, true);
        rig.motor(1, true);
    }

    private static void draw(GameTestHelper h, BlockPos pos, boolean expected) {
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.GLASS_BOTTLE));
        TapGameTest.use(h, player, pos);
        var result = player.getMainHandItem();
        h.assertTrue(expected ? WaterRigGameTest.pureBottle(result) : result.is(Items.GLASS_BOTTLE), "outage draw");
    }
}
