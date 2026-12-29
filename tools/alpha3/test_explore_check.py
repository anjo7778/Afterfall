"""Offline checks for explore_check.py on small synthetic saves. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
import unittest
from unittest import mock

import explore_check
import gun_restart_check
import save_check
import test_entity_life as life
import test_gun_restart_check as guns
import test_loot_persist_check as loot
import test_same_save_check as same
import test_save_check

REPO = Path(__file__).resolve().parents[2]
HOME = -1, 0
EAST, WEST = ((8, 0), (17, 0)), ((-10, 0), (-19, 0))
SMALL = {"CENTER": HOME, "RADIUS": 0, "LOOT": {"military": 4}, "BOXES": [test_save_check.BOX]}  # One chunk for each stop.


def stop(number, east, site=0, unloaded=81):
    return f"AF_ZCT_TRIP stop pass={number} east={east} chunks=81 site={site} unloaded={unloaded}"


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class ExploreTest(unittest.TestCase):
    """The barrels of the loot tests are the site. The east is complete from the second copy on, the west in the third."""

    def build(self, change=lambda story: None, *, land=None, table="zct:tier/rare/office", stops=None, records=(), entities=None):
        """land overrides chunks as {(copy, chunk): (block, loot seed)}. entities holds a list for each copy."""
        import nbtlib
        from nbtlib import Compound, File, Int, List, Long, String

        def chunk(place, block="minecraft:stone", seed=5):
            barrel = Compound({"id": String("minecraft:barrel"), "x": Int(16 * place[0]), "y": Int(65), "z": Int(0),
                               "LootTable": String(table), "LootTableSeed": Long(seed)})
            return File({"Status": String("minecraft:full"), "xPos": Int(place[0]), "zPos": Int(place[1]),
                         "block_entities": List[Compound]([barrel]), "sections": List[Compound]([Compound({
                             "Y": Int(4), "block_states": Compound({"palette": List[Compound]([
                                 Compound({"Name": String(block)})])})})])})

        builder = guns.GunRestartTest()
        self.addCleanup(builder.doCleanups)
        builder.build(change=change)
        self.root = builder.root
        for number, places in ((1, ()), (2, EAST), (3, EAST + WEST)):
            world, rows = self.root / f"copies/{number}", {place: chunk(place) for place in places}
            rows |= {place: chunk(place, *values) for (copy, place), values in (land or {}).items() if copy == number}
            site = {key: save_check.parse(raw) for key, raw in save_check.records(world / "region")}
            same.SameSaveTest.write(world / "region/r.-1.0.mca", {**site, **{key: row for key, row in rows.items() if key[0] < 0}})
            same.SameSaveTest.write(world / "region/r.0.0.mca", {key: row for key, row in rows.items() if key[0] >= 0})
            if entities:
                (world / "entities").mkdir()
                same.SameSaveTest.write(world / "entities/r.-1.0.mca", {HOME: File({"Entities": List[Compound](entities[number - 1])})})
            level = nbtlib.load(world / "level.dat")
            level["Data"]["Time"] = Long(1000)
            level.save(world / "level.dat", gzipped=True)
        stops = stops or {2: [stop(2, 9, 18, 63), stop(2, 18), stop(2, 0, 81)],
                          3: [stop(3, -9, 18, 63), stop(3, -18), stop(3, 9, 18), stop(3, 0, 81)]}
        for number in (1, 2, 3):
            rows = list(records) if number == 2 else []
            lines = [*stops.get(number, []), *rows, f"AF_ZCT_LIFE closed part={number} lines={len(rows)} full=false"]
            with (self.root / f"logs/part{number}.log").open("a", encoding="utf8") as log:
                log.write("\n" + "\n".join(lines))

    @staticmethod
    def entity(kind, number, **values):
        from nbtlib import Compound, Double, IntArray, List, String

        return Compound({"id": String(kind), "UUID": IntArray([0, 0, 0, number]),
                         "Pos": List[Double](map(Double, (-10, 70, 3))), **values})

    def assert_result(self, expected, *texts, exits=("0", "0", "0")):
        with redirect_stdout(StringIO()) as out, mock.patch.multiple(explore_check, **SMALL):
            found = explore_check.main(["judge", str(self.root), "--exits", *exits])
        self.assertEqual(expected, found, out.getvalue())
        for text in (*texts, "RELEASE: BLOCKED"):  # Also after a pass.
            self.assertIn(text, out.getvalue())

    def test_exact_run_passes_but_is_no_release(self):
        self.build()
        self.assert_result(0, "EXPLORATION: PASSED", "land -9 chunks east: 1 of 1 chunks are new",
                           "the explored land around it: finished chunks 2  changed blocks 0")

    def test_loot_changed_by_a_trip_fails(self):
        self.build(lambda story: story["2-left"][0].pop(loot.KEPT))
        self.assert_result(1, "FAIL Visit 2, leaving: container at")
        self.build(land={(3, EAST[0]): ("minecraft:stone", 6)})  # Unopened, in the land next to the site.
        self.assert_result(1, "Loot at (128, 65, 0) changed")

    def test_changed_block_needs_an_explanation(self):
        self.build(land={(3, EAST[1]): ("minecraft:sculk", 5)})
        self.assert_result(2, "INCOMPLETE Copy 2 to 3: 4096 blocks changed in the explored land around it, 4096 of them sculk")

    def test_every_stop_and_the_unloading_need_proof(self):
        good = {3: [stop(3, -9, 18, 63), stop(3, -18), stop(3, 9, 18), stop(3, 0, 81)]}
        for rows in ([stop(2, 9), stop(2, 0, 81)], [stop(2, 9), stop(2, 18, 9), stop(2, 0, 81)],
                     [stop(2, 9), stop(2, 18, 0, 80), stop(2, 0, 81)], [stop(2, 9), stop(2, 18), stop(2, 0, 80)]):
            with self.subTest(rows):
                self.build(stops={2: rows, **good})
                self.assert_result(1, "FAIL Process 2: no proof of the stops (9, 18, 0)")

    def test_weak_or_missing_evidence_never_passes(self):
        self.build(land={(1, EAST[0]): ("minecraft:stone", 5)})
        self.assert_result(2, "INCOMPLETE Process 2: the land 9 chunks east was already complete")
        self.build(table="minecraft:chests/simple_dungeon")
        self.assert_result(2, "INCOMPLETE The land around the site holds no ZCT container")
        self.build()
        (self.root / "copies/3/level.dat").unlink()
        self.assert_result(1, "FAIL Process 3: The client exited with 1", "FAIL Not all three saves exist", exits=("0", "0", "1"))

    def test_vanished_entities(self):
        from nbtlib import Compound, Int, Long, Short, String

        old = self.entity("minecraft:item", life.OLD, Age=Short(5950), Lifespan=Int(6000),
                          Item=Compound({"id": String("minecraft:flint"), "count": Int(1)}))
        self.build(entities=([old], [], []), records=[life.ended(life.OLD, 1)])
        self.assert_result(3, "EXPLAINED minecraft:item", "NOT A PASS")
        self.build(entities=([old], [], []))
        self.assert_result(2, "INCOMPLETE Copy 1 to 2: minecraft:item", "0 recorded ends")
        cart = self.entity("minecraft:chest_minecart", 31, LootTable=String("minecraft:chests/simple_dungeon"), LootTableSeed=Long(3))
        self.build(entities=([cart], [cart], []))
        self.assert_result(1, "FAIL Copy 2 to 3: entity with loot lost: minecraft:chest_minecart")
        self.build(entities=([cart], [cart, cart], [cart]))
        self.assert_result(1, "FAIL Copy 1 to 2: entity saved twice")


class ExploreFilesTest(unittest.TestCase):
    def test_fixture_loads_nothing_itself(self):
        frozen = (REPO / gun_restart_check.FROZEN).read_text(encoding="utf8")
        derived = explore_check.derive(frozen)
        for pair in ("{}", "()"):
            self.assertEqual(derived.count(pair[0]), derived.count(pair[1]))
        for text in ("SEED = 3770L;", "CENTER = new ChunkPos(201, -122);", f"RADIUS = {explore_check.RADIUS};", "FAR = 18;",
                     "TRIPS = {{}, {9, 18, 0}, {-9, -18, 9, 0}};", "case TRAVELLING -> {", "case CLOSING -> {"):
            self.assertEqual(1, derived.count(text), text)
        # Neither tickets nor forced chunks, and as in the frozen file no item, block or loot table is supplied.
        for text in ("Ticket", "TICKET", "setChunkForced", "setBlock", "setLootTable", "unpackLootTable", "setItem",
                     "new ItemStack", "KeyMapping"):
            self.assertNotIn(text, derived)
        with self.assertRaisesRegex(ValueError, "exactly once"):
            explore_check.derive(derived)

    def test_far_stop_is_out_of_reach_of_the_site(self):
        # A view distance of 4 completes chunks up to two further away.
        site, near, far = (explore_check.area(east) for east in (0, 9, explore_check.FAR))
        self.assertEqual((81, 0, 0), (len(site), len(site & near), len(near & far)))
        self.assertGreater(min(x for x, _ in far) - 2, max(x for x, _ in site))

    def test_run_is_hosted_pinned_and_has_no_data_pack(self):
        def read(name):
            return (REPO / f"tools/{name}").read_text(encoding="utf8")

        script, setup, accepted = read("alpha3-explore.sh"), read("alpha3-explore.init.gradle"), read("alpha3-gun-restart.sh")
        for kind in ("sha256sum", "sha512sum", "neo_version=21.1.262", "cdn.modrinth.com", "--zct-only"):
            lines = [[row for row in text.splitlines() if kind in row and not row.startswith("#")] for text in (script, accepted)]
            self.assertTrue(lines[0])
            self.assertEqual(*lines)
        order = [script.index(text) for text in ("!= github-hosted", "explore_check.py prepare", "--download --zct-only",
                                                 "sha256sum -c", "sha512sum -c", "gradlew", "explore_check.py judge", 'exit "$result"')]
        self.assertEqual(sorted(order), order)
        options = [text[text.index("onboardAccessibility"):text.rindex("'''")]
                   for text in (setup, read("alpha3-gun-restart.init.gradle"))]
        self.assertEqual(*options)
        self.assertNotIn("datapacks", script + setup)
        self.assertNotIn("alpha3-explore", (REPO / "build.gradle").read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
