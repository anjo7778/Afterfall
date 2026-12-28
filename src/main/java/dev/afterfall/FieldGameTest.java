package dev.afterfall;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class FieldGameTest {
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void ordersAndPulse(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "isolated fixture only");
        var flag = AfterfallConfig.ALPHA1_OUTBREAK;
        boolean old = flag.get();
        var npc = h.spawnWithNoFreeWill(Population.HUMAN.get(), 0, 1, 0);
        var infected = h.spawnWithNoFreeWill(Population.ZOMBIE.get(), 0, 1, 0);
        var leader = h.makeMockPlayer(GameType.SURVIVAL);
        leader.moveTo(npc.position());
        var hand = InteractionHand.MAIN_HAND;
        var device = Afterfall.TERMINAL.get();
        var stack = new ItemStack(device);
        leader.setItemInHand(hand, stack);
        try {
            flag.set(false);
            device.interactLivingEntity(stack, leader, npc, hand);
            h.assertTrue(!npc.squad.belongs(leader), "disabled squad active");
            flag.set(true);
            device.interactLivingEntity(stack, leader, npc, hand);
            h.assertTrue(npc.squad.belongs(leader) && npc.squad.order() == Squad.Order.FOLLOW, "recruit");
            var other = h.makeMockPlayer(GameType.SURVIVAL);
            other.moveTo(npc.position());
            npc.squad.command(other,true,null);
            h.assertTrue(npc.squad.belongs(leader), "foreign dismissal");
            npc.squad.command(leader,false,null);
            h.assertTrue(npc.squad.order() == Squad.Order.HOLD, "hold");
            npc.squad.command(leader,false,npc.blockPosition().east(10));
            var tag = new CompoundTag();
            npc.addAdditionalSaveData(tag);
            var copy = Population.HUMAN.get().create(level);
            copy.readAdditionalSaveData(tag);
            h.assertTrue(copy.squad.belongs(leader) && copy.squad.order() == Squad.Order.PATROL, "order lost");
            npc.squad.command(leader,true,null);
            h.assertTrue(!npc.squad.assigned(), "dismiss");
            infected.setDeltaMovement(.2,0,0);
            device.use(level, leader, hand);
            var scan = FieldTerminal.data(stack);
            h.assertTrue(FieldTerminal.power(scan) == 23 && java.util.Arrays.stream(scan.getLongArray("AFBlips"))
                    .anyMatch(p -> p == infected.blockPosition().asLong()), "scan or charge failed");
            leader.getCooldowns().removeCooldown(device);
            leader.setShiftKeyDown(true);
            leader.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.REDSTONE));
            device.use(level, leader, hand);
            h.assertTrue(FieldTerminal.power(FieldTerminal.data(stack)) == 24 && leader.getOffhandItem().isEmpty(), "charge");
        } finally {
            flag.set(old);
            npc.discard();
            infected.discard();
        }
        h.succeed();
    }
}
