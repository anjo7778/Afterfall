package dev.afterfall;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import dev.afterfall.HandoverMatch.Side;
import dev.afterfall.HandoverMatch.Verdict;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Several open handover records at once, with two ways to remember what a side has finished: its highest number, as in GS1 and
 * GM1, and the ID of every handover. The first is the control and has to go wrong exactly as stated.
 *
 * <p>Owner and guards are real entities that are never added to the world. Each reload writes them to files, reads the files
 * into new entities and reads the log again. Named crossbows stand for guns. GuardMatchCheck has compared real TaCZ guns.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class GuardMarksCheck {
    private static final String NUMBER = "AfterfallMatchTest";
    private static final int ELSEWHERE = 20;

    private enum Rule {
        HIGHEST {
            @Override long number(HandoverMarks record, CompoundTag side) { return side.getLong(NUMBER); }
            @Override void finish(HandoverMarks record, CompoundTag side) {
                side.putLong(NUMBER, Math.max(side.getLong(NUMBER), record.match().sequence()));
            }
        },
        IDENTITY {
            @Override long number(HandoverMarks record, CompoundTag side) { return record.number(side); }
            @Override void finish(HandoverMarks record, CompoundTag side) { record.finish(side); }
        };

        abstract long number(HandoverMarks record, CompoundTag side);
        abstract void finish(HandoverMarks record, CompoundTag side);
    }

    private GuardMarksCheck() {}

    /** The owner's save is older than handover 1, and the gun lies in another slot. Handover 2 is finished after it. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aLaterHandoverKeepsARefusedOwnerOpen(GameTestHelper helper) {
        for (var rule : Rule.values()) {
            var save = refused(helper, rule, "owner");
            save.settle();
            save.reload();
            save.expect(rule == Rule.IDENTITY ? "1=REFUSED/DONE 2=DONE/DONE clear=[2]" : "1=DONE/DONE 2=DONE/DONE clear=[1, 2]");
            // Still doubled. Only the record tells, so it must not be cleared.
            save.count(2, 1, 1);
            save.repeat();
        }
        helper.succeed();
    }

    /** The same on the guard's side. The owner has given gun 1 away, and the guard's save cannot take it. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aLaterHandoverKeepsARefusedGuardOpen(GameTestHelper helper) {
        for (var rule : Rule.values()) {
            var save = new Save(helper, rule, "guard");
            var used = sword();
            used.setDamageValue(1);
            var guard = save.guard(used.copy());
            save.owner.getInventory().setItem(0, sword());
            save.owner.getInventory().setItem(1, gun(2));
            rule.finish(save.record(1, 0, guard, gun(1), sword()), save.kept());
            save.record(2, 1, guard, gun(2), used);
            save.reload();
            save.expect("1=DONE/REFUSED 2=EXACT/EXACT clear=[]");
            save.settle();
            save.reload();
            save.expect(rule == Rule.IDENTITY ? "1=DONE/REFUSED 2=DONE/DONE clear=[2]" : "1=DONE/DONE 2=DONE/DONE clear=[1, 2]");
            // Gun 1 exists in the record only.
            save.count(0, 1, 2);
            save.repeat();
        }
        helper.succeed();
    }

    /** The guard of handover 1 is not there. Its owner side stays as it is while handover 2 is finished. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aLaterHandoverKeepsAnAbsentGuardOpen(GameTestHelper helper) {
        for (var rule : Rule.values()) {
            boolean exact = rule == Rule.IDENTITY;
            var save = new Save(helper, rule, "absent");
            var absent = save.guard(sword());
            var guard = save.guard(sword());
            save.owner.getInventory().setItem(0, gun(1));
            save.owner.getInventory().setItem(1, gun(2));
            save.record(1, 0, absent, gun(1), sword());
            save.record(2, 1, guard, gun(2), sword());
            save.guards.remove(absent.getUUID());
            save.reload();
            save.expect("1=EXACT/absent 2=EXACT/EXACT clear=[]");
            save.settle();
            save.reload();
            save.expect(exact ? "1=EXACT/absent 2=DONE/DONE clear=[2]" : "1=DONE/absent 2=DONE/DONE clear=[2]");
            helper.assertTrue(ItemStack.matches(save.owner.getInventory().getItem(0), gun(1)), "gun 1 moved without its guard");
            save.repeat();

            // Only to show what the wrong answer above leads to. What to do about a missing guard is not decided here.
            save.guards.put(absent.getUUID(), absent);
            save.reload();
            save.expect(exact ? "1=EXACT/EXACT 2=DONE/DONE clear=[2]" : "1=DONE/EXACT 2=DONE/DONE clear=[2]");
            save.settle();
            save.reload();
            save.expect("1=DONE/DONE 2=DONE/DONE clear=[1, 2]");
            if (exact) save.count(1, 1, 2);
            else save.count(2, 1, 1);
            save.repeat();
        }
        helper.succeed();
    }

    /** Two records of the same slot and of guns that nobody can tell apart, but one gun. IDs alone do not answer whose it is. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void twoRecordsNeverShareOneGun(GameTestHelper helper) {
        var save = new Save(helper, Rule.IDENTITY, "shared");
        var absent = save.guard(sword());
        var guard = save.guard(sword());
        save.owner.getInventory().setItem(0, gun(1));
        save.record(1, 0, absent, gun(1), sword());
        save.record(2, 0, guard, gun(1), sword());
        save.guards.remove(absent.getUUID());
        save.reload();
        save.expect("1=EXACT/absent 2=EXACT/EXACT clear=[]");
        save.repeat();
        save.expect("1=EXACT/absent 2=EXACT/EXACT clear=[]");
        save.count(1, 0, 1);

        save.guards.put(absent.getUUID(), absent);
        save.reload();
        save.settle();
        save.reload();
        save.expect("1=DONE/DONE 2=REFUSED/EXACT clear=[1]");
        save.count(1, 0, 2);
        save.repeat();
        helper.succeed();
    }

    /** Handover 2 is finished, but only one side of that is saved. The next replay finishes the other side once. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aHalfSavedReplayIsFinishedOnce(GameTestHelper helper) {
        for (boolean owner : new boolean[] {true, false}) {
            var save = refused(helper, Rule.IDENTITY, owner ? "half-owner" : "half-guard");
            save.settle();
            save.write(owner, !owner);
            save.read();
            save.expect("1=REFUSED/DONE 2=" + (owner ? "DONE/EXACT" : "EXACT/DONE") + " clear=[]");
            save.settle();
            save.reload();
            save.expect("1=REFUSED/DONE 2=DONE/DONE clear=[2]");
            save.count(2, 1, 1);
            save.repeat();
        }
        helper.succeed();
    }

    private static Save refused(GameTestHelper helper, Rule rule, String name) {
        var save = new Save(helper, rule, name);
        var first = save.guard(gun(1));
        var second = save.guard(sword());
        assign(first, 0);
        save.owner.getInventory().setItem(ELSEWHERE, gun(1));
        save.owner.getInventory().setItem(1, gun(2));
        rule.finish(save.record(1, 0, first, gun(1), sword()), first.getPersistentData());
        save.record(2, 1, second, gun(2), sword());
        save.reload();
        save.expect("1=REFUSED/DONE 2=EXACT/EXACT clear=[]");
        return save;
    }

    /** One owner, the guards that are there, and the log. Everything lies in a folder of the GameTest server's own world. */
    private static final class Save {
        final GameTestHelper helper;
        final Rule rule;
        final String name;
        final Path folder;
        final UUID id = UUID.randomUUID();
        final Map<UUID, Responder> guards = new LinkedHashMap<>();
        Player owner;
        List<HandoverMarks> records = new ArrayList<>();
        byte[] log;

        Save(GameTestHelper helper, Rule rule, String name) {
            var server = helper.getLevel().getServer();
            helper.assertTrue(server instanceof GameTestServer, "isolated test only");
            this.helper = helper;
            this.rule = rule;
            this.name = name + " " + rule;
            folder = server.getWorldPath(LevelResource.ROOT).resolve("afterfall-marks-test").resolve(name + "-" + rule);
            helper.assertTrue(!Files.exists(folder), "not a new world, " + folder);
            owner = player();
        }

        private Player player() {
            return new Player(helper.getLevel(), BlockPos.ZERO, 0, new GameProfile(id, "marks-test")) {
                @Override public boolean isSpectator() { return false; }
                @Override public boolean isCreative() { return false; }
            };
        }

        Responder guard(ItemStack hand) {
            var guard = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
            guard.setItemSlot(EquipmentSlot.MAINHAND, hand);
            guards.put(guard.getUUID(), guard);
            return guard;
        }

        HandoverMarks record(long sequence, int slot, Responder guard, ItemStack gun, ItemStack sword) {
            var record = new HandoverMarks(UUID.randomUUID(), new HandoverMatch(sequence, id, slot, guard.getUUID(), 0, gun, sword));
            try {
                new FrameLog(log()).append(record.encode(helper.getLevel().registryAccess()));
                log = Files.readAllBytes(log());
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
            return record;
        }

        private Path log() { return folder.resolve("handovers.log"); }

        /** The part that NeoForge keeps on respawn. */
        CompoundTag kept() {
            var data = owner.getPersistentData();
            if (!data.contains(Player.PERSISTED_NBT_TAG, Tag.TAG_COMPOUND)) data.put(Player.PERSISTED_NBT_TAG, new CompoundTag());
            return data.getCompound(Player.PERSISTED_NBT_TAG);
        }

        private Side ownerSide(HandoverMarks record) {
            return new Side(rule.number(record, kept()), owner.getInventory().getItem(record.match().slot()).copy(), false);
        }

        private Side guardSide(HandoverMarks record, Responder guard) {
            var data = guard.getPersistentData();
            return new Side(rule.number(record, data), guard.getMainHandItem().copy(), data.contains(GuardGoal.GUARD, Tag.TAG_COMPOUND));
        }

        private Verdict ofOwner(HandoverMarks record) { return record.match().owner(ownerSide(record)); }

        /** Null for a guard that is not there. */
        private Verdict ofGuard(HandoverMarks record) {
            var guard = guards.get(record.match().guard());
            return guard == null ? null : record.match().guard(guardSide(record, guard));
        }

        /**
         * The rule of this test, not a policy. A record moves something only while both sides are there and neither refuses.
         * If an earlier record matches the same item, the later one waits.
         */
        void settle() {
            for (int i = 0; i < records.size(); i++) {
                var record = records.get(i);
                var match = record.match();
                var ofOwner = ofOwner(record);
                var ofGuard = ofGuard(record);
                if (ofGuard == null || ofOwner == Verdict.REFUSED || ofGuard == Verdict.REFUSED) continue;
                var earlier = records.subList(0, i);
                if (ofOwner == Verdict.EXACT && earlier.stream().anyMatch(each -> each.match().slot() == match.slot()
                        && ofOwner(each) == Verdict.EXACT)) continue;
                if (ofGuard == Verdict.EXACT && earlier.stream().anyMatch(each -> each.match().guard().equals(match.guard())
                        && ofGuard(each) == Verdict.EXACT)) continue;
                if (ofOwner == Verdict.EXACT) {
                    owner.getInventory().setItem(match.slot(), match.replayOwner(ownerSide(record)).item());
                    rule.finish(record, kept());
                }
                if (ofGuard == Verdict.EXACT) {
                    var guard = guards.get(match.guard());
                    guard.setItemSlot(EquipmentSlot.MAINHAND, match.replayGuard(guardSide(record, guard)).item());
                    assign(guard, match.depot());
                    rule.finish(record, guard.getPersistentData());
                }
            }
        }

        void reload() {
            write(true, true);
            read();
        }

        void write(boolean withOwner, boolean withGuards) {
            try {
                if (withOwner) NbtIo.writeCompressed(owner.saveWithoutId(new CompoundTag()), folder.resolve("owner.dat"));
                if (withGuards) for (var guard : guards.values())
                    NbtIo.writeCompressed(guard.saveWithoutId(new CompoundTag()), file(guard.getUUID()));
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }

        private Path file(UUID guard) { return folder.resolve(guard + ".dat"); }

        /** New entities from the files. Nothing is taken over from the old ones. */
        void read() {
            try {
                owner = player();
                owner.load(NbtIo.readCompressed(folder.resolve("owner.dat"), NbtAccounter.unlimitedHeap()));
                for (var id : List.copyOf(guards.keySet())) {
                    var guard = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
                    guard.load(NbtIo.readCompressed(file(id), NbtAccounter.unlimitedHeap()));
                    helper.assertTrue(guard.getUUID().equals(id), name + ": another guard was loaded");
                    guards.put(id, guard);
                }
                helper.assertTrue(Arrays.equals(Files.readAllBytes(log()), log), name + ": the log was changed");
                records = HandoverMarks.read(log(), helper.getLevel().registryAccess());
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }

        /** Owner and guard for each record, and the records that both sides have finished. */
        void expect(String expected) {
            var text = new StringBuilder();
            var clear = new ArrayList<Long>();
            for (var record : records) {
                var ofOwner = ofOwner(record);
                var ofGuard = ofGuard(record);
                text.append(record.match().sequence()).append('=').append(ofOwner).append('/')
                        .append(ofGuard == null ? "absent" : ofGuard).append(' ');
                if (ofOwner == Verdict.DONE && ofGuard == Verdict.DONE) clear.add(record.match().sequence());
            }
            var found = text + "clear=" + clear;
            LogUtils.getLogger().info("AF5 marks {}: {}", name, found);
            helper.assertTrue(found.equals(expected), name + ": expected " + expected + " but got " + found);
        }

        /** Settling again, before and after another reload, changes nothing. */
        void repeat() {
            var before = snapshot();
            for (int i = 0; i < 2; i++) {
                settle();
                helper.assertTrue(snapshot().equals(before), name + ": a repeated replay changed something");
                reload();
                helper.assertTrue(snapshot().equals(before), name + ": a reload changed something");
            }
        }

        private CompoundTag snapshot() {
            var all = new CompoundTag();
            all.put("items", owner.getInventory().save(new ListTag()));
            all.put("owner", kept().copy());
            guards.forEach((id, guard) -> {
                var one = new CompoundTag();
                one.put("hand", guard.getMainHandItem().saveOptional(helper.getLevel().registryAccess()));
                one.put("data", guard.getPersistentData().copy());
                all.put(id.toString(), one);
            });
            return all;
        }

        void count(int first, int second, int swords) {
            var items = Stream.concat(owner.getInventory().items.stream(), guards.values().stream().map(Responder::getMainHandItem)).toList();
            var found = List.of(items.stream().filter(stack -> ItemStack.matches(stack, gun(1))).count(),
                    items.stream().filter(stack -> ItemStack.matches(stack, gun(2))).count(),
                    items.stream().filter(stack -> stack.is(Items.IRON_SWORD)).count());
            helper.assertTrue(found.equals(List.of((long) first, (long) second, (long) swords)),
                    name + ": expected " + first + ", " + second + " and " + swords + " of gun 1, gun 2 and swords but got " + found);
        }
    }

    /** As GuardGoal saves it, without needing a barrel. */
    private static void assign(Responder guard, long depot) {
        var duty = new CompoundTag();
        duty.putLong("depot", depot);
        guard.getPersistentData().put(GuardGoal.GUARD, duty);
    }

    private static ItemStack gun(int number) {
        var gun = new ItemStack(Items.CROSSBOW);
        gun.set(DataComponents.CUSTOM_NAME, Component.literal("Gun " + number));
        return gun;
    }

    private static ItemStack sword() { return new ItemStack(Items.IRON_SWORD); }
}
