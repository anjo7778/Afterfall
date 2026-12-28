"""Offline checks for fresh_pair_check.py on synthetic worlds. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import BytesIO, StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import zlib

import fresh_pair_check
import save_check
import test_world_checks

GLUE = ((1830.5, 70.0, 6890.5), (1832.5, 70.0, 6890.5))
FAR = (1890, 70, 6890)  # Chunk (118, 430), outside the 25 chunks of the site.


class BlockTests(unittest.TestCase):
    def test_only_natural_blocks_may_differ_outside_the_boxes(self):
        key, box = (112, 4, 428), (1793, 64, 6848, 1793, 64, 6848)  # The box is the cell with index 1.
        stone = ["minecraft:stone"] * 4096

        def changed(index, state):
            return {key: [state if i == index else old for i, old in enumerate(stone)]}

        for name, index, state, expected in (("same", 5, "minecraft:stone", (0, 0)), ("ore", 5, "minecraft:coal_ore", (0, 0)),
                                             ("plant", 5, "minecraft:tall_grass[half=lower]", (0, 0)),
                                             ("planks", 5, "minecraft:oak_planks", (0, 1)),
                                             ("ore in the building", 1, "minecraft:coal_ore", (1, 0))):
            with self.subTest(name), redirect_stdout(StringIO()):
                failures, review = fresh_pair_check.check_blocks({key: stone}, changed(index, state), [box])
                self.assertEqual(expected, (len(failures), len(review)), failures + review)
        self.assertEqual([], review)
        self.assertIn("first at (1793, 64, 6848)", failures[0])


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic worlds")
class FreshPairTests(unittest.TestCase):
    """Two worlds with the 29 loot barrels, all vehicle parts and two glue entities of the vehicle base."""

    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.builder = test_world_checks.WorldCheckTests()
        self.builder.root = Path(folder.name)
        self.first = self.world("first", 1)

    @staticmethod
    def entity(place, uuid, kind="simulated:honey_glue", **values):
        from nbtlib import Compound, Double, Int, IntArray, List, String

        return Compound({"id": String(kind), "Pos": List[Double](map(Double, place)), "Size": Int(3),
                         "UUID": IntArray([uuid] * 4), **values})

    def world(self, name, number, parts=None, moving=None, chunk=(114, 430), **options):
        """The number stands for one generated world. It gives the save time and the random UUIDs.

        The entities are saved in the record of the given chunk, even if the world has no such chunk.
        """
        import nbtlib
        from nbtlib import Compound, File, IntArray, List, Long, String

        parts = self.builder.vehicles() if parts is None else parts
        world = self.builder.world(name, parts.values(), border="minecraft:full", **options)
        level = nbtlib.load(world / "level.dat")
        level["Data"] |= {"DataPacks": Compound({"Enabled": List[String]([String("vanilla")])}),
                          "LastPlayed": Long(number), "Player": Compound({})}
        level["fml"] = Compound({"LoadingModList": List[Compound](
            [Compound({"ModId": String("zct_cities"), "ModVersion": String("0.58.0")})])})
        level.save(world / "level.dat", gzipped=True)
        if moving is None:
            moving = [self.entity(place, 10 * number + i) for i, place in enumerate(GLUE)]
        out = BytesIO()
        self.assertEqual((3, 13), (chunk[0] // 32, chunk[1] // 32))  # The region file below.
        File({"Position": IntArray(chunk), "Entities": List[Compound](moving)}).write(out)
        packed = zlib.compress(out.getvalue())
        region, slot = bytearray(8192), 4 * (chunk[0] % 32 + 32 * (chunk[1] % 32))
        region[slot:slot + 4] = (2).to_bytes(3, "big") + b"\x01"
        region += (len(packed) + 1).to_bytes(4, "big") + b"\x02" + packed
        (world / "entities").mkdir()
        (world / "entities/r.3.13.mca").write_bytes(region)
        return world

    def check(self, second, first=None):
        with redirect_stdout(StringIO()):
            return fresh_pair_check.check(first or self.first, second, "full")

    def test_equal_worlds_pass_although_uuids_differ(self):
        second = self.world("second", 2)
        self.assertEqual(([], []), self.check(second))
        # The check for two copies of one save calls the same glue lost, so it cannot be used for this.
        with redirect_stdout(StringIO()):
            self.assertIn("2 glue entities lost", save_check.check_glue(self.first, second)[0])

    def test_every_generated_difference_fails(self):
        from nbtlib import Compound, Int, String

        def weaker(parts):
            parts["depot0"]["HeldItem"]["Item"]["components"]["createbigcannons:power"] = Int(1)

        def more(parts):
            parts["depot0"]["HeldItem"]["Item"]["count"] = Int(2)

        def repainted(parts):
            parts["plate5"]["Material"] = Compound({"Name": String("minecraft:stone")})

        def reseeded(parts):
            parts["loot3"] = self.builder.barrel((1798, 66, 6850), seed=99)

        def other_table(parts):
            parts["loot3"] = self.builder.barrel((1798, 66, 6850), "zct:tier/epic/vehicle", 3)

        def extra(parts):
            parts["new"] = self.builder.entity((1826, 68, 6870),"createbigcannons:cannon_mount")

        for name, change, text in (("weaker", weaker, "stores different items"), ("more", more, "only first []"),
                                   ("repainted", repainted, "create:copycat at (1797, 67, 6860)"),
                                   ("reseeded", reseeded, "('zct:tier/rare/vehicle', 99) in the second"),
                                   ("table", other_table, "zct:tier/epic/vehicle"),
                                   ("no_barrel", lambda parts: parts.pop("loot0"), "None in the second"),
                                   ("no_mount", lambda parts: parts.pop("mount0"), "nothing in the second"),
                                   ("extra", extra, "nothing in the first")):
            parts = self.builder.vehicles()
            change(parts)
            with self.subTest(name):
                failures, _ = self.check(self.world(name, 2, parts))
                self.assertTrue(any(text in failure for failure in failures), failures)
        failures, _ = self.check(self.world("turned", 2, stairs={test_world_checks.IN_VEHICLES: "south"}))
        self.assertEqual(1, len(failures), failures)
        self.assertIn("1 blocks differ in the known boxes, first at (1830, 70, 6890)", failures[0])

    def test_glue_and_entity_loot_are_compared_both_ways(self):
        from nbtlib import Int, Long, String

        left, right = GLUE
        kept = self.entity(left, 20)
        less = self.world("less", 2, moving=[kept])
        self.assertEqual(["1 glue entities only in the first world, first simulated:honey_glue at (1832.5, 70.0, 6890.5)"],
                         self.check(less)[0])
        self.assertIn("only in the second world", self.check(self.first, less)[0][0])
        resized = self.world("resized", 3, moving=[kept, self.entity(right, 30, Size=Int(4))])
        self.assertEqual(2, len(self.check(resized)[0]))

        def cart(name, number, seed):
            values = {"LootTable": String("zct:tier/rare/vehicle"), "LootTableSeed": Long(seed)}
            return self.world(name, number, moving=[self.entity(left, number), self.entity(
                right, 100 + number, "minecraft:chest_minecart", **values)])

        carts = cart("cart", 4, 7)
        self.assertEqual([], self.check(cart("same_cart", 5, 7), carts)[0])
        self.assertIn("1 entities with a loot table only in the first", self.check(cart("other_cart", 6, 8), carts)[0][0])

    def test_glue_in_unfinished_chunks_is_not_skipped(self):
        """Hosted run 52231701587 reported no glue, because only chunks complete in both worlds were read.

        The game saves an entity by its position, also when that chunk is not complete.
        """
        from nbtlib import Int

        chunk, places = (116, 424), ((1860.5, 70.0, 6790.5), (1862.5, 70.0, 6790.5))

        def world(name, number, rows, sizes=(3, 3)):
            return self.world(name, number, chunk=chunk, moving=[
                self.entity(place, 10 * number + i, Size=Int(size)) for i, (place, size) in enumerate(zip(rows, sizes))])

        first, second = world("far1", 1, places), world("far2", 2, places)
        self.assertNotIn(chunk, save_check.full_chunks(first))
        self.assertEqual(2, sum(save_check.glue(first).values()))
        with redirect_stdout(StringIO()) as out:
            self.assertEqual(([], []), fresh_pair_check.check(first, second, "full"))
        for text in ("Glue entities 2 and 2", "Glue entities in chunk (116, 424): 2 and 2, chunk not complete in both worlds",
                     "Glue entities still waiting in unfinished chunks 0 and 0"):
            self.assertIn(text, out.getvalue())
        # One world may have generated less out there, so a missing one is open. It is never a pass.
        for name, rows in (("one", places[:1]), ("none", ())):
            with self.subTest(name):
                failures, review = self.check(world(name, 3, rows), first)
                self.assertEqual(([], 1), (failures, len(review)), review)
                self.assertIn("only in the first world in chunks not complete in both", review[0])
        # Glue that both worlds have must be equal wherever it is.
        failures, review = self.check(world("resized_far", 4, places, (3, 4)), first)
        self.assertEqual((2, []), (len(failures), review), failures)

    def test_loot_outside_the_site(self):
        from nbtlib import Compound, List

        def world(name, number, table=None, seed=1, items=None):
            far = (self.builder.barrel(FAR, table, seed) if table else
                   self.builder.entity(FAR, "minecraft:barrel", Items=List[Compound]([self.builder.stack(items)])))
            return self.world(name, number, self.builder.vehicles() | {"far": far})

        for name, a, b, expected in (("zct", {"table": "zct:tier/common/shop"}, {"table": "zct:tier/common/shop", "seed": 2}, (1, 0)),
                                     ("dungeon", {"table": "minecraft:chests/simple_dungeon"},
                                      {"table": "minecraft:chests/simple_dungeon", "seed": 2}, (0, 1)),
                                     # Rolled loot is random, so other items are never a failure.
                                     ("rolled", {"items": "minecraft:bread"}, {"items": "minecraft:emerald"}, (0, 1))):
            with self.subTest(name):
                failures, review = self.check(world(name + "2", 2, **b), world(name + "1", 1, **a))
                self.assertEqual(expected, (len(failures), len(review)), failures + review)

    def test_weak_evidence_is_incomplete(self):
        failures, review = self.check(self.world("copy", 1))
        self.assertEqual(([], 2), (failures, len(review)), review)
        self.assertIn("do not show two separate worlds", review[0])
        self.assertIn("same random UUID", review[1])
        failures, review = self.check(self.world("bare2", 3, moving=[]), self.world("bare1", 2, moving=[]))
        self.assertEqual(([], ["No vehicle glue found, so glue was not compared"]), (failures, review))

    def test_command_exit_codes(self):
        for world, code, text in ((self.world("good", 2), 0, "PASS"), (self.world("copy", 1), 2, "INCOMPLETE"),
                                  (self.world("partial", 3, missing=[(116, 432)]), 1, "could not be compared"),
                                  (self.first, 1, "same save")):
            with self.subTest(text), redirect_stdout(StringIO()) as out:
                self.assertEqual(code, fresh_pair_check.main([str(self.first), str(world), "--scope", "full"]))
            self.assertIn(text, out.getvalue())


if __name__ == "__main__":
    unittest.main()
