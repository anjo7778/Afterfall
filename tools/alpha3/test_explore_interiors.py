"""Offline checks for explore_interiors.py on synthetic logs and blocks. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import explore_interiors
import explore_places
from test_explore_change_check import KEY, raw

X, Z = 16 * KEY[0] + 5, 16 * KEY[1] + 5  # Well inside a chunk of the site.
FENCE = "minecraft:oak_fence[east={},north=false,south=false,waterlogged=false,west=false]".format
AIR, CAVE, STONE, MAGMA = (f"minecraft:{name}" for name in ("air", "cave_air", "stone", "magma_block"))
LAVA, SOURCE, COLUMN = "minecraft:lava[level=1]", "minecraft:water[level=0]", "minecraft:bubble_column[drag=true]"
FINISHED = "chunk finished. Near: minecraft:oak_fence; marked for finishing"


def row(pos, before, after, note, verdict="BUILDING", history="x by y"):
    return f"  {verdict} {pos}: {before} to {after}; {note}; history {history}"


def flow(pos, *near, before=CAVE):
    return row(pos, before, LAVA, f"flowing. Near: {', '.join(near)}")


def log(*rows, counts=None, missing=""):
    """A log whose first area holds these rows."""
    built = sum(line.startswith("  BUILDING") for line in rows)
    lines = ["  BUILDING (1, 2, 3): an earlier section", "=== PLACES. The verdicts above stay as they are"]
    for number, (step, area) in enumerate((step, area) for step in explore_interiors.STEPS for area in explore_interiors.AREAS):
        lines += [f"--- Places, copy {step[0]} to {step[1]}, {area}", "  NATURAL 0  BUILDING 0  UNRESOLVED 0", *(rows if number == 0 else ())]
    low, high = counts or (built, len(rows) - built)
    return "\n".join([*lines, *([missing] if missing else []),
                      f"PLACES: 9 changed, 0 natural, {low} at building material, {high} unresolved. 0 may be damage"])


def judge(text):
    with redirect_stdout(StringIO()) as out:
        return explore_interiors.judge_log(text), out.getvalue()


class LogTest(unittest.TestCase):
    def assert_log(self, code, *texts, rows=(), **options):
        found, out = judge(log(*rows, **options))
        self.assertEqual(code, found, out)
        for text in (*texts, "release stays blocked"):
            self.assertIn(text, out)

    def test_connection_is_proven_only_beside_unchanged_blocks(self):
        fence = row((X, 70, Z), FENCE("true"), FENCE("false"), FINISHED)
        self.assert_log(0, "1 adapted to blocks", "1 have a side that ended", rows=[fence])
        gone = row((X + 1, 70, Z), "minecraft:bricks", AIR, "no rule", "UNRESOLVED")
        self.assert_log(1, "its neighbour east changed from minecraft:bricks", rows=[fence, gone])
        self.assert_log(1, "1 adapted to blocks", rows=[fence, gone.replace(f"({X + 1},", f"({X - 1},")])  # Not on the changed side.
        self.assert_log(2, "had not marked it", rows=[fence.replace("; marked for finishing", "")])
        edge = row((16 * 205 + 15, 70, Z), FENCE("false"), FENCE("true"), FINISHED)  # The next chunk is outside the site.
        self.assert_log(2, "may not have been compared", rows=[edge])
        wall = "minecraft:stone_brick_wall[east=low,north=none,south=none,up={},waterlogged=false,west=none]".format
        self.assert_log(1, "its neighbour east changed", rows=[row((X, 70, Z), wall("true"), wall("false"), FINISHED), gone])
        self.assert_log(1, "LOOK", rows=[row((X, 70, Z), FENCE("true"), FENCE("true").replace("oak", "birch"), FINISHED)])

    def test_pools_are_judged_by_their_material(self):
        near = (X, -20, Z), (X + 2, -21, Z + 1)
        far = X, 40, Z
        self.assert_log(0, "LAND pool of 2", "top 88 below the lowest known room floor", "material: none",
                        rows=[flow(near[0], "minecraft:raw_iron_block"), flow(near[1], "minecraft:infested_deepslate")])
        self.assert_log(2, "HINT pool of 2", "material: minecraft:oak_fence, minecraft:rail",
                        rows=[flow(near[0], "minecraft:oak_fence"), flow(near[1], "minecraft:rail")])
        for block in ("zct:shelf", "minecraft:bricks", "minecraft:cobblestone"):
            self.assert_log(1, "LOOK pool of 1", "LAND pool of 1", rows=[flow(near[0], block), flow(far, "minecraft:raw_iron_block")])
        many = [f"minecraft:infested_{kind}" for kind in ("stone", "deepslate")] * 3  # Six names, so there may be more.
        self.assert_log(2, "maybe more", rows=[flow(far, *dict.fromkeys(many), "minecraft:melon", "minecraft:pumpkin", "minecraft:lilac", "minecraft:peony")])

    def test_bubbles_plants_and_missing_parts(self):
        column = [row((X, y, Z), SOURCE, COLUMN, "nothing recorded; a tick was waiting", "UNRESOLVED", "none") for y in range(33, 42)]
        self.assert_log(2, f"column at x {X}, z {Z}, y 33 to 41", "magma block at y 32", rows=column)
        self.assert_log(1, "1 may be damage", rows=[column[0].replace("level=0", "level=3")])
        self.assert_log(2, "OPEN (", rows=[row((X, -20, Z), CAVE, LAVA, "nothing recorded", "UNRESOLVED", "none")])
        self.assert_log(0, "PLANT", rows=[row((X, 9, Z), "minecraft:brown_mushroom", AIR, FINISHED)])
        self.assert_log(2, "but its sum says (5, 0)", counts=(5, 0))
        self.assert_log(2, "The run itself reported", missing="MISSING Copy 2 to 3: the history is missing")
        code, out = judge("nothing")
        self.assertEqual(2, code)
        self.assertIn("Not all four areas", out)


class SavesTest(unittest.TestCase):
    def look(self, blocks, rest=AIR):
        return lambda pos: blocks.get(pos, rest)

    def fluid(self, blocks, structures=()):
        """The place is (0, 0, 0). blocks names the first block in each direction, two away, and stone is there otherwise."""
        sides = {side: blocks.get(side, STONE) for side in explore_interiors.SIDES}
        return explore_interiors.judge_fluid((0, 0, 0), self.look({tuple(2 * step for step in explore_interiors.SIDES[side]): block
                                                                   for side, block in sides.items() if block}), structures)[0]

    def test_rooms_caves_and_structures(self):
        shaft = [("minecraft:mineshaft", (-3, -1, -3, 3, 2, 3))]
        planks, shelf = "minecraft:oak_planks", "zct:shelf"
        for blocks, structures, wanted in (
                ({}, (), "OUTSIDE"), ({"up": None}, (), "BETWEEN"), ({"east": planks}, (), "BETWEEN"),
                ({"up": planks, "down": planks}, (), "INSIDE"), (dict.fromkeys(("north", "south", "east", "west"), planks), (), "INSIDE"),
                ({"up": planks, "down": planks}, shaft, "STRUCTURE"), ({"up": shelf, "down": planks}, shaft, "INSIDE"),
                ({"up": planks, "down": planks}, [("minecraft:mineshaft", (5, 0, 0, 9, 2, 3))], "INSIDE"),
                ({}, [("zct:tower", (-3, -1, -3, 3, 2, 3))], "BETWEEN")):
            with self.subTest((blocks, structures)):
                self.assertEqual(wanted, self.fluid(blocks, structures))

    def test_connection_and_bubble_need_both_copies(self):
        bricks = self.look({(1, 0, 0): "minecraft:bricks"})
        for new, wanted in ((bricks, "ADAPTED"), (self.look({}), "LOOK")):
            self.assertEqual(wanted, explore_interiors.judge_connection((0, 0, 0), FENCE("true"), FENCE("false"), bricks, new)[0])
        column = {(0, y, 0): COLUMN for y in (1, 2, 3)}
        for old, new, wanted in ((MAGMA, MAGMA, "MAGMA"), (STONE, MAGMA, "LOOK"), (MAGMA, STONE, "LOOK")):
            sides = self.look({(0, 0, 0): old}, SOURCE), self.look({(0, 0, 0): new, **column}, SOURCE)
            self.assertEqual(wanted, explore_interiors.judge_bubble((0, 3, 0), COLUMN, *sides)[0])


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic chunks")
class RealFormatTest(unittest.TestCase):
    def test_lines_of_the_real_report_are_read(self):
        wall = "zct:wall"
        with redirect_stdout(StringIO()) as out:
            explore_places.report({KEY: raw(wall)}, {KEY: raw(AIR)}, {KEY}, {})
        rows = [line for line in out.getvalue().splitlines() if line.startswith("  UNRESOLVED (")]
        text = "\n".join(f"job\tCalvale\t2026-12-29T01:02:03.4567890Z {line}" for line in log(*rows).splitlines())
        found, problems = explore_interiors.read_log(text)
        self.assertEqual([], problems)
        self.assertEqual(4096, len(found[1, 2]))
        self.assertEqual(("UNRESOLVED", wall, AIR, "nothing recorded", "none"), found[1, 2][16 * KEY[0], 96, 16 * KEY[1]])

    def test_pieces_of_saved_structures(self):
        from nbtlib import Compound, IntArray, List, String

        box = -1, 2, 3, 4, 5, 6
        starts = Compound({"minecraft:mineshaft": Compound({"id": String("minecraft:mineshaft"), "Children": List[Compound]([
            Compound({"id": String("minecraft:mscorridor"), "BB": IntArray(box)})])}), "other": Compound({"id": String("INVALID")})})
        chunks = [(KEY, raw(structures=Compound({"starts": starts}))), ((0, 0), raw())]
        with mock.patch("save_check.records", return_value=chunks):
            self.assertEqual([("minecraft:mineshaft", box)], explore_interiors.pieces(Path("nowhere")))

    def test_whole_saves_are_judged(self):
        def full(world):
            return {KEY: raw(SOURCE if world.name == "1" else COLUMN)}

        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            root = Path(folder)
            for number in (1, 2):
                (root / f"copies/{number}").mkdir(parents=True)
                (root / f"copies/{number}/level.dat").touch()
            with mock.patch("save_check.full_chunks", side_effect=full), mock.patch("save_check.records", return_value=[]):
                self.assertEqual(1, explore_interiors.main(["saves", folder]))
        for text in ("Places by verdict {'LOOK': 4096}", "the history is missing", "MISSING Copy 2 to 3"):
            self.assertIn(text, out.getvalue())


if __name__ == "__main__":
    unittest.main()
