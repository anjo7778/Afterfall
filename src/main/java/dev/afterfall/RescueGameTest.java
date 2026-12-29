package dev.afterfall;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RescueGameTest {
    private static final InteractionHand MAIN=InteractionHand.MAIN_HAND;
    private static void preview(GameTestHelper h, Runnable test) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer,"disposable fixture only");
        var outbreak=AfterfallConfig.ALPHA1_OUTBREAK;
        var rescue=AfterfallConfig.FIELD_RESCUE;
        var infection=AfterfallConfig.INFECTION;
        boolean wasOutbreak=outbreak.get(), wasRescue=rescue.get(), wasInfection=infection.get();
        try {
            outbreak.set(true);
            rescue.set(true);
            infection.set(true);
            test.run();
        } finally {
            infection.set(wasInfection);
            rescue.set(wasRescue);
            outbreak.set(wasOutbreak);
        }
        h.succeed();
    }

    private static Survivor victim(GameTestHelper h) {
        var npc=h.spawnWithNoFreeWill(Population.HUMAN.get(),3,1,3);
        npc.hurt(npc.damageSources().generic(),40);
        h.assertTrue(FieldRescue.down(npc) && npc.isAlive() && npc.getBbHeight()<.7F,"not downed");
        return npc;
    }

    private static Player helper(GameTestHelper h, Survivor npc) {
        Player p=h.makeMockPlayer(GameType.SURVIVAL);
        p.moveTo(npc.position().add(0,0,2.2));
        p.setItemInHand(MAIN,new ItemStack(Afterfall.BANDAGE.get(),2));
        return p;
    }

    @GameTest(template="empty")
    public static void bandageAndLockout(GameTestHelper h) {
        preview(h,()->{
            var npc=victim(h);
            var p=helper(h,npc);
            npc.heal(10);
            h.assertTrue(npc.getHealth()==1,"passive healing bypassed rescue");
            Infection.expose(npc,Exposure.BITE,net.minecraft.world.entity.EquipmentSlot.HEAD,0);
            p.interactOn(npc,MAIN);
            h.assertTrue(FieldRescue.treating(p) && p.isUsingItem(),"bandage did not target patient");
            p.getMainHandItem().finishUsingItem(h.getLevel(),p);
            p.stopUsingItem();
            h.assertTrue(!FieldRescue.down(npc) && npc.getHealth()==6 && npc.getPose()==Pose.STANDING
                    && npc.getBbHeight()>1.5F && p.getMainHandItem().getCount()==1,"revive result");
            h.assertTrue(Infection.remaining(npc)>0,"revival cured infection");
            npc.invulnerableTime=0;
            npc.hurt(npc.damageSources().generic(),40);
            h.assertTrue(!npc.isAlive() && !FieldRescue.down(npc),"rapid second knockdown");
            npc.discard();
        });
    }

    @GameTest(template="empty")
    public static void interruptAndClaim(GameTestHelper h) {
        preview(h,()->{
            var npc=victim(h);
            var one=helper(h,npc);
            var two=helper(h,npc);
            one.interactOn(npc,MAIN);
            two.interactOn(npc,MAIN);
            h.assertTrue(FieldRescue.treating(one) && !FieldRescue.treating(two),"two rescuers");
            one.releaseUsingItem();
            h.assertTrue(!FieldRescue.busy(npc),"early release held patient");
            two.interactOn(npc,MAIN);
            two.hurt(two.damageSources().generic(),3);
            h.assertTrue(!FieldRescue.busy(npc) && !two.isUsingItem(),"damage did not interrupt");
            one.interactOn(npc,MAIN);
            one.moveTo(npc.position().add(0,0,6));
            FieldRescue.tick(new EntityTickEvent.Post(one));
            h.assertTrue(FieldRescue.down(npc) && !FieldRescue.busy(npc)
                    && one.getMainHandItem().getCount()==2 && two.getMainHandItem().getCount()==2,"interrupted cost");
            npc.discard();
        });
    }

    @GameTest(template="empty")
    public static void dragAndOcclusion(GameTestHelper h) {
        preview(h,()->{
            var npc=victim(h);
            var p=helper(h,npc);
            p.setItemInHand(MAIN,ItemStack.EMPTY);
            p.setShiftKeyDown(true);
            p.interactOn(npc,MAIN);
            double before=npc.distanceToSqr(p);
            FieldRescue.tick(new EntityTickEvent.Post(p));
            h.assertTrue(FieldRescue.assisting(p,npc) && npc.distanceToSqr(p)<before
                    && !npc.isPassenger() && FieldRescue.down(npc),"drag did not pull");
            var wall=npc.blockPosition().south();
            var level=h.getLevel();
            var old=level.getBlockState(wall);
            var above=level.getBlockState(wall.above());
            try {
                level.setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(wall.above(),Blocks.STONE.defaultBlockState());
                var pos=npc.position();
                FieldRescue.tick(new EntityTickEvent.Post(p));
                h.assertTrue(!FieldRescue.busy(npc) && pos.equals(npc.position()),"pulled through wall");
            } finally {
                level.setBlockAndUpdate(wall,old);
                level.setBlockAndUpdate(wall.above(),above);
            }
            npc.discard();
        });
    }

    @GameTest(template="empty")
    public static void expiryAndBypass(GameTestHelper h) {
        preview(h,()->{
            var npc=victim(h);
            npc.getPersistentData().putLong(FieldRescue.DEADLINE,npc.level().getGameTime());
            FieldRescue.tick(new EntityTickEvent.Post(npc));
            h.assertTrue(!npc.isAlive() && !FieldRescue.down(npc),"bleed out loop");
            npc.discard();
            var bypass=h.spawnWithNoFreeWill(Population.HUMAN.get(),3,1,3);
            bypass.hurt(bypass.damageSources().genericKill(),40);
            h.assertTrue(!bypass.isAlive() && !FieldRescue.down(bypass),"kill bypass");
            bypass.discard();
            AfterfallConfig.FIELD_RESCUE.set(false);
            var normal=h.spawnWithNoFreeWill(Population.HUMAN.get(),3,1,3);
            normal.hurt(normal.damageSources().generic(),40);
            h.assertTrue(!normal.isAlive() && !FieldRescue.down(normal),"off switch");
            normal.discard();
        });
    }

    @GameTest(template="empty")
    public static void playerRescue(GameTestHelper h) {
        preview(h,()->{
            var anchor=h.spawnWithNoFreeWill(Population.HUMAN.get(),3,1,3);
            var p=helper(h,anchor);
            Player target=h.makeMockPlayer(GameType.SURVIVAL);
            target.moveTo(anchor.position());
            anchor.discard();
            target.getPersistentData().putInt("afterfall:bleeding_seconds_v"+SaveVersion.CURRENT,30);
            target.hurt(target.damageSources().generic(),40);
            h.assertTrue(FieldRescue.down(target) && target.getForcedPose()==Pose.SWIMMING,"player not prone");
            p.setItemInHand(MAIN,ItemStack.EMPTY);
            p.setShiftKeyDown(true);
            p.interactOn(target,MAIN);
            FieldRescue.tick(new EntityTickEvent.Post(p));
            h.assertTrue(target.getDeltaMovement().z>0 && FieldRescue.busy(target),"player drag impulse");
            p.setShiftKeyDown(false);
            FieldRescue.tick(new EntityTickEvent.Post(p));
            p.setItemInHand(MAIN,new ItemStack(Afterfall.BANDAGE.get(),2));
            p.interactOn(target,MAIN);
            p.getMainHandItem().finishUsingItem(h.getLevel(),p);
            p.stopUsingItem();
            h.assertTrue(!FieldRescue.down(target) && target.getForcedPose()==null && target.getHealth()==6
                    && Wounds.remaining(target)==0 && p.getMainHandItem().getCount()==1,"player treatment");
        });
    }

    @GameTest(template="empty", batch="remains")
    public static void knellbackIgnoresPatientsAndCamp(GameTestHelper h) {
        preview(h,()->{
            var npc=victim(h);
            var beast=h.spawn(Population.KNELLBACK.get(),3,1,5);
            var shot=net.minecraft.world.level.gameevent.GameEvent.PROJECTILE_SHOOT;
            npc.gameEvent(shot);
            h.assertTrue(beast.state()==Knellback.REST,"survivor alerted the hunter");
            var patient=h.makeMockPlayer(GameType.SURVIVAL);
            patient.moveTo(npc.position());
            patient.hurt(patient.damageSources().generic(),40);
            h.assertTrue(FieldRescue.down(patient),"player not downed");
            h.getLevel().gameEvent(patient,shot,npc.blockPosition());
            h.assertTrue(beast.state()==Knellback.REST,"downed player targeted");
            var active=h.makeMockPlayer(GameType.SURVIVAL);
            active.moveTo(npc.position());
            h.getLevel().gameEvent(active,shot,npc.blockPosition());
            h.assertTrue(beast.state()==Knellback.WARN && beast.getTarget()==null,"missed active shooter");
            beast.discard();
            npc.discard();
        });
    }

    // Keep temporary body counts and their 32-block population budget away from mass casualty fixtures.
    @GameTest(template="empty", batch="remains")
    public static void claimRemains(GameTestHelper h) {
        preview(h,()->{
            var npc=victim(h);
            var level=h.getLevel();
            var area=npc.getBoundingBox().inflate(2);
            java.util.function.Predicate<Remains> match=r->r.look().getUUID("source").equals(npc.getUUID());
            h.assertTrue(level.getEntitiesOfClass(Remains.class,area,match).isEmpty(),"body before death");
            var one=helper(h,npc);
            var two=helper(h,npc);
            npc.invulnerableTime=0;
            npc.hurt(npc.damageSources().genericKill(),50);
            var found=level.getEntitiesOfClass(Remains.class,area,match);
            h.assertTrue(!npc.isAlive() && !FieldRescue.down(npc),"survivor did not die");
            h.assertTrue(found.size()==1,"one body per death, found "+found.size()
                    +" near "+npc.position()+" with lifetime "+AfterfallConfig.CORPSE_SECONDS.get());
            var body=found.getFirst();
            for (var p:java.util.List.of(one,two)) {
                p.setItemInHand(MAIN,ItemStack.EMPTY);
                p.setShiftKeyDown(true);
                p.interactOn(body,MAIN);
            }
            var before=body.position();
            body.tick();
            h.assertTrue(Remains.holding(one) && !Remains.holding(two) && body.getZ()>before.z,"exclusive corpse pull");
            one.setShiftKeyDown(false);
            body.tick();
            h.assertTrue(!Remains.holding(one) && body.grip()==0,"drop on release");
            two.interactOn(body,MAIN);
            two.hurt(two.damageSources().generic(),3);
            h.assertTrue(!Remains.holding(two) && body.grip()==0,"drop on damage");
            var wall=body.blockPosition().south();
            var old=level.getBlockState(wall);
            var above=level.getBlockState(wall.above());
            try {
                level.setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(wall.above(),Blocks.STONE.defaultBlockState());
                two.interactOn(body,MAIN);
                h.assertTrue(!Remains.holding(two),"grab through a wall");
            } finally {
                level.setBlockAndUpdate(wall,old);
                level.setBlockAndUpdate(wall.above(),above);
            }
            body.discard();
            npc.discard();
        });
    }

    @GameTest(template="empty", batch="remains")
    public static void remainsExpire(GameTestHelper h) {
        preview(h,()->{
            var seconds=AfterfallConfig.CORPSE_SECONDS;
            int before=seconds.get();
            try {
                seconds.set(1);
                var npc=victim(h);
                var p=helper(h,npc);
                npc.invulnerableTime=0;
                npc.hurt(npc.damageSources().genericKill(),50);
                var body=h.getLevel().getEntitiesOfClass(Remains.class,npc.getBoundingBox().inflate(2),
                        r->r.look().getUUID("source").equals(npc.getUUID())).getFirst();
                p.setItemInHand(MAIN,ItemStack.EMPTY);
                p.setShiftKeyDown(true);
                p.interactOn(body,MAIN);
                for(int i=0;i<24;i++) body.tick();
                h.assertTrue(!body.isRemoved() && Remains.holding(p),"expired while held");
                p.setShiftKeyDown(false);
                for(int i=0;i<42 && !body.isRemoved();i++) body.tick();
                h.assertTrue(body.isRemoved() && !Remains.holding(p),"expired body leaked");
                npc.discard();
            } finally { seconds.set(before); }
        });
    }

    @GameTest(template="empty", batch="remains")
    public static void severeOrganDamage(GameTestHelper h) {
        preview(h,()->{
            var z=h.spawnWithNoFreeWill(Population.ZOMBIE.get(),3,1,3);
            z.configure(Strain.WALKER);
            var move=net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED;
            var attack=net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE;
            double speed=z.getAttribute(move).getBaseValue(),power=z.getAttribute(attack).getBaseValue();
            z.injuries(InfectedAnatomy.Part.HEART.set(0,1));
            h.assertTrue(z.getAttribute(move).getBaseValue()==speed,"minor injury slowed infected");
            int mask=InfectedAnatomy.Part.HEART.set(InfectedAnatomy.Part.GUT.set(0,2),2);
            z.injuries(mask);
            z.injuries(mask);
            h.assertTrue(Math.abs(z.getAttribute(move).getBaseValue()-speed*.75)<.0001
                    && Math.abs(z.getAttribute(attack).getBaseValue()-power*.7)<.0001,"organ effects stacked or missing");
            z.hurt(z.damageSources().genericKill(),50);
            var body=h.getLevel().getEntitiesOfClass(Remains.class,z.getBoundingBox().inflate(2),
                    r->r.look().getUUID("source").equals(z.getUUID())).getFirst();
            h.assertTrue(body.look().getInt("injuries")==mask && !body.canBeHitByProjectile()
                    && !body.isAttackable() && !body.look().contains("Inventory"),"bad snapshot");
            body.discard();
            z.discard();
        });
    }

    @GameTest(template="empty", batch="remains")
    public static void playerRemains(GameTestHelper h) {
        preview(h,()->{
            var anchor=h.spawnWithNoFreeWill(Population.HUMAN.get(),3,1,3);
            var p=helper(h,anchor);
            var target=h.makeMockPlayer(GameType.SURVIVAL);
            target.moveTo(anchor.position());
            anchor.discard();
            target.setItemInHand(MAIN,new ItemStack(Items.DIAMOND,3));
            target.hurt(target.damageSources().generic(),40);
            h.assertTrue(FieldRescue.down(target),"player skipped rescue");
            target.invulnerableTime=0;
            target.hurt(target.damageSources().genericKill(),50);
            var bodies=h.getLevel().getEntitiesOfClass(Remains.class,target.getBoundingBox().inflate(2),
                    r->r.look().getUUID("source").equals(target.getUUID()));
            h.assertTrue(bodies.size()==1,"player remains count="+bodies.size());
            var r=bodies.getFirst();
            h.assertTrue(r.look().contains("player") && !r.look().toString().contains("diamond"),"copied inventory");
            p.setItemInHand(MAIN,ItemStack.EMPTY);
            p.setShiftKeyDown(true);
            p.interactOn(r,MAIN);
            var before=r.position();
            r.tick();
            h.assertTrue(Remains.holding(p) && r.getZ()>before.z,"cannot move dead player");
            r.discard();
            h.assertTrue(!Remains.holding(p),"lingering corpse claim");
        });
    }

    @GameTest(template="empty")
    public static void stockedMedic(GameTestHelper h) {
        preview(h,()->{
            var patient=h.spawnWithNoFreeWill(Population.HUMAN.get(),3,1,3);
            var npc=h.spawnWithNoFreeWill(Population.HUMAN.get(),4,1,3);
            var p=helper(h,patient);
            npc.setRole(Survivor.MEDIC);
            patient.squad.command(p,false,null);
            npc.squad.command(p,false,null);
            npc.tactics.supply(p,MAIN);
            patient.hurt(patient.damageSources().generic(),40);
            h.assertTrue(npc.tactics.canUse(),"medic failed to acquire downed ally");
            npc.tactics.start();
            for(int i=0;i<40;i++)npc.tactics.tick();
            npc.tactics.stop();
            h.assertTrue(!FieldRescue.down(patient) && patient.getHealth()==6 && npc.tactics.stock()==1,"medic supplies");
            npc.discard();
            patient.discard();
        });
    }
}
