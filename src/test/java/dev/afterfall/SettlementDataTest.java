package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;
import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SettlementDataTest {
    private static SettlementData populated() {
        var data = new SettlementData();
        for (int n = 1; n <= 2; n++) {
            var site = SettlementRosterTest.site(n, n == 1 ? Owner.PLAYER : Owner.FACTION);
            assertTrue(data.found(site.id(), site.kind(), site.owner(), site.x(), site.z(), site.project()));
            assertTrue(data.advance(site.id(), id(n + 20), n * 4));
            assertTrue(data.register(id(n + 30), n == 1 ? Role.CIVILIAN : Role.MILITARY,
                    new Skills(3, n, 5), new Needs(0, 100, n), Personality.PRACTICAL));
            assertTrue(data.recruit(id(n + 30), site.id()));
        }
        assertTrue(data.register(id(33), Role.POLICE, Role.POLICE.initial, new Needs(1, 2, 3), Personality.BOLD));
        assertTrue(data.isDirty());
        return data;
    }

    @Test
    void reopenAndResumeBothProjects(@TempDir Path dir) throws IOException {
        var path = dir.resolve(SettlementData.FILE_NAME + ".dat");
        var data = populated();
        var expectedPeople = data.survivors();
        var expectedSites = data.settlements();
        NbtIo.writeCompressed(data.save(new CompoundTag(), null), path);
        var reopened = SettlementData.load(NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap()), null);
        assertEquals(expectedPeople, reopened.survivors());
        assertEquals(expectedSites, reopened.settlements());
        assertFalse(reopened.recruit(id(31), id(2)));
        assertFalse(reopened.register(id(32), Role.POLICE, Role.POLICE.initial, new Needs(1, 2, 3), Personality.BOLD));
        assertFalse(reopened.advance(id(2), id(22), 8));
        assertFalse(reopened.isDirty());
        assertTrue(reopened.advance(id(1), id(21), 5));
        assertTrue(reopened.advance(id(2), id(22), 9));
        assertTrue(reopened.recruit(id(33), id(1)));
        var again = SettlementData.load(reopened.save(new CompoundTag(), null), null);
        assertEquals(5, again.settlements().getFirst().project().orElseThrow().completed());
        assertEquals(9, again.settlements().getLast().project().orElseThrow().completed());
        assertEquals(Optional.of(id(1)), again.survivors().getLast().settlement());
    }

    @Test
    void refuseConflictingOrUnsupportedFiles() {
        var tag = populated().save(new CompoundTag(), null);
        var people = tag.getList("Survivors", Tag.TAG_COMPOUND);
        var duplicate = people.getCompound(0).copy();
        duplicate.putString("Settlement", id(2).toString());
        people.add(duplicate);
        assertBlocked(tag);
        people.removeLast();
        people.getCompound(0).putString("Settlement", id(999).toString());
        assertBlocked(tag);
        var future = populated().save(new CompoundTag(), null);
        future.putInt("Version", SaveVersion.CURRENT + 1);
        assertBlocked(future);
    }

    private static void assertBlocked(CompoundTag tag) {
        var blocked = SettlementData.load(tag, null);
        assertTrue(blocked.survivors().isEmpty());
        assertFalse(blocked.found(id(1), Owner.PLAYER, id(11), 0, 0, Optional.empty()));
        assertFalse(blocked.isDirty());
        assertThrows(IllegalStateException.class, () -> blocked.save(new CompoundTag(), null));
    }
}
