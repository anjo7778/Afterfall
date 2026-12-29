"""Offline checks for explore_places.py on synthetic histories and chunks. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import explore_far_check
import explore_limit_trial
import explore_places
from test_explore_change_check import KEY, raw

REPO = Path(__file__).resolve().parents[2]
AIR, GRAVEL, GRASS, CARPET, STONE = (f"minecraft:{name}" for name in ("air", "gravel", "short_grass", "moss_carpet", "stone"))
WATER, LAVA = "minecraft:water[level={}]".format, "minecraft:lava[level={}]".format
LEAVES = "minecraft:oak_leaves[distance={},persistent=false,waterlogged=false]".format
FLOW, SPREAD, FALL, LAND = "FlowingFluid.tick", "FlowingFluid.spreadTo>FlowingFluid.spread", "FallingBlockEntity.fall>FallingBlock.tick", "FallingBlockEntity.tick"
SUPPORT, FINISH, SILENT = "Block.updateOrDestroy>Block.updateOrDestroy", "LevelChunk.postProcessGeneration", "silent after FlowingFluid.spreadTo"


def place(before, after, *chain, near=STONE):
    return explore_places.judge_place((5, 6, 7), before, after, list(chain), lambda pos: near if pos == (5, 5, 7) else AIR)


class PlaceTest(unittest.TestCase):
    def test_each_step_must_be_one_the_code_can_make(self):
        for before, after, cause, wanted in (
                (LEAVES(7), LEAVES(3), "LeavesBlock.tick", "leaf distance"), (LEAVES(7), AIR, "LeavesBlock.tick", None),
                (GRASS, WATER(2), SPREAD, "plant washed away"), (CARPET, WATER(2), SPREAD, "plant washed away"), (STONE, WATER(2), SPREAD, None),
                (GRASS, WATER(2), FLOW, None), (WATER(0), AIR, FLOW, None), (WATER(3), AIR, FLOW, "flowing"),
                (GRAVEL, AIR, FALL, "block fell"), (STONE, AIR, FALL, None), (WATER(0), GRAVEL, LAND, "block landed"),
                (GRASS, GRAVEL, LAND, "block landed"), (CARPET, GRAVEL, LAND, None),
                (GRASS, AIR, SUPPORT, "plant lost its support"), (STONE, AIR, SUPPORT, None), (GRASS, WATER(0), SUPPORT, None),
                ("minecraft:seagrass", WATER(0), SUPPORT, "plant lost its support"), ("minecraft:seagrass", AIR, SUPPORT, None),
                (LAVA(0), "minecraft:obsidian", "LiquidBlock.neighborChanged", "lava met water"),
                (LAVA(2), "minecraft:obsidian", "LiquidBlock.neighborChanged", None),
                (LAVA(2), "minecraft:cobblestone", "LiquidBlock.neighborChanged", "lava met water"),
                (AIR, "minecraft:cobblestone", "LiquidBlock.onPlace", "lava met water"),
                (AIR, "minecraft:cobblestone", "LiquidBlock.neighborChanged", None),
                (WATER(0), STONE, "LavaFluid.spreadTo", "lava met water"),
                ("minecraft:oak_fence[east=true]", "minecraft:oak_fence[east=false]", FINISH, "chunk finished"),
                ("minecraft:oak_fence[east=true]", "minecraft:oak_fence[east=false]", SILENT, "adapted to a neighbour"),
                ("minecraft:oak_fence[east=true]", AIR, FINISH, None), ("minecraft:oak_fence[east=true]", AIR, SILENT, None),
                (WATER(0), WATER(3), SILENT, None), (GRASS, AIR, "ServerPlayerGameMode.destroyBlock", None), (GRASS, AIR, "-", None)):
            with self.subTest((before, after, cause)):
                self.assertEqual(wanted, explore_places.step_rule(before, after, cause))

    def test_whole_history_must_fit_both_copies(self):
        # Gravel fell into a water source and on, which is the only way here that a source ends.
        chain = (WATER(0), "Any.announcement"), (GRAVEL, LAND), (AIR, FALL), (WATER(8), SPREAD)
        self.assertEqual(("NATURAL", "block landed, block fell, flowing"), place(WATER(0), WATER(8), *chain))
        for before, after, steps, text in ((WATER(0), AIR, (), "nothing recorded"), (WATER(0), AIR, chain, "history ends at"),
                                           (STONE, WATER(8), chain, "no rule for"), (WATER(0), WATER(8), chain[:1] + chain[3:], "no rule for"),
                                           (GRAVEL, STONE, ((AIR, FALL), (STONE, "Mod.place")), "no rule for")):
            with self.subTest(text):
                verdict, why = place(before, after, *steps)
                self.assertEqual("UNRESOLVED", verdict)
                self.assertIn(text, why)

    def test_building_nearby_is_kept_apart(self):
        for near in ("zct_cities:wall", "minecraft:bricks", "minecraft:oak_log[axis=y]", "othermod:oak_leaves"):
            self.assertEqual(("BUILDING", f"plant washed away. Near: {near.partition('[')[0]}"), place(CARPET, WATER(1), (WATER(1), SPREAD), near=near))
        fence = "minecraft:oak_fence[east={}]".format  # Building material itself.
        self.assertEqual("BUILDING", place(fence("true"), fence("false"), (fence("false"), FINISH))[0])
        self.assertEqual("NATURAL", place(LEAVES(7), LEAVES(6), (LEAVES(6), "LeavesBlock.tick"), near="zct_cities:wall")[0])


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic chunks")
class ChunkTest(unittest.TestCase):
    def test_every_unresolved_place_is_printed(self):
        x, y, z = 16 * KEY[0], 96, 16 * KEY[1]
        chains = {(x + i, y, z): [(WATER(1), SPREAD)] for i in range(3)} | {(x + 3, y, z): [(WATER(1), "Mod.pour")]}
        with redirect_stdout(StringIO()) as out:
            totals, bad = explore_places.report({KEY: raw(GRASS)}, {KEY: raw(WATER(1))}, {KEY}, chains)
        lines = out.getvalue().splitlines()
        self.assertEqual(({"NATURAL": 3, "UNRESOLVED": 4093}, 4093), (dict(totals), bad))
        self.assertEqual(4093, sum(line.startswith("  UNRESOLVED (") for line in lines))
        self.assertIn(f"  UNRESOLVED {(x + 3, y, z)}: {GRASS} to {WATER(1)}; no rule for {GRASS} to {WATER(1)}; history {WATER(1)} by Mod.pour", lines)
        self.assertIn(f"  UNRESOLVED {(x, y + 1, z)}: {GRASS} to {WATER(1)}; nothing recorded; next to it: FlowingFluid.spreadTo; history none", lines)


class RunTest(unittest.TestCase):
    def test_places_never_improve_the_strict_verdict(self):
        for strict, places, wanted in ((0, 0, 0), (3, 0, 3), (2, 0, 2), (1, 0, 1), (0, 2, 2), (3, 2, 2), (2, 1, 1), (0, 1, 1)):
            with (redirect_stdout(StringIO()) as out, mock.patch.object(explore_limit_trial, "main", return_value=strict),
                  mock.patch.object(explore_places, "judge", return_value=places)):
                self.assertEqual(wanted, explore_places.main(["judge", "nowhere", "--exits", "0", "0", "0"]))
            self.assertIn("RELEASE: BLOCKED", out.getvalue())
        with redirect_stdout(StringIO()) as out, mock.patch.object(explore_limit_trial, "main", return_value=0):
            self.assertEqual(2, explore_places.main(["judge", "nowhere", "--exits", "0", "0", "0"]))
        self.assertIn("MISSING Copy 1 to 2", out.getvalue())

    def test_history_must_be_complete(self):
        with TemporaryDirectory() as folder:
            root = Path(folder)
            self.assertEqual(({}, "missing"), explore_places.read_trace(root, 2))
            (root / "live").mkdir()
            for head, fine in (("closed\t2\t2\tfalse", True), ("closed\t2\t3\tfalse", False), ("closed\t2\t2\ttrue", False), ("closed\t3\t2\tfalse", False)):
                (root / "live/trace-part2.tsv").write_text(
                    f"{head}\n1\t2\t-3\t9\tBlock{{minecraft:gravel}}\t{LAND}\n1\t2\t-3\t11\tBlock{{minecraft:air}}\t{FALL}\n", encoding="utf8")
                chains, problem = explore_places.read_trace(root, 2)
                self.assertEqual(fine, problem is None)
                self.assertEqual("NATURAL", place(WATER(0), AIR, *chains[1, 2, -3])[0])

    def test_recorder_only_reads_and_the_run_adds_nothing_else(self):
        source = (REPO / "src/blocktrace/java/dev/afterfall/BlockTrace.java").read_text(encoding="utf8")
        for text in ("setCanceled", "setBlock", "discard(", "RegionTicket", "getChunkSource().getChunk(", "getChunkAt(", "scheduleTick"):
            self.assertNotIn(text, source)
        far = explore_far_check.FAR + explore_far_check.VIEW
        for text in (f"WEST = 201 - {far};", f"EAST = 201 + {far};", "NORTH = -122 - 4;", "SOUTH = -122 + 4;"):
            self.assertIn(text, source)
        setup = (REPO / "tools/alpha3-explore-places.init.gradle").read_text(encoding="utf8")
        self.assertEqual(1, setup.count("srcDir"))
        self.assertNotIn("blocktrace", (REPO / "build.gradle").read_text(encoding="utf8"))
        old, new = ((REPO / f"tools/{name}").read_text(encoding="utf8") for name in ("alpha3-explore-limit.sh", "alpha3-explore-places.sh"))
        last = "-I tools/alpha3-explore-limit.init.gradle"
        old = (old.replace("explore_limit_trial.py", "explore_places.py").replace("out=build/alpha3-explore-limit", "out=build/alpha3-explore-places")
               .replace(last, f"{last} -I tools/alpha3-explore-places.init.gradle").replace("|BLOCKS)", "|BLOCKS|TRACE)")
               .replace('cat "$out-report.txt"; echo', 'head -c 900000 "$out-report.txt"; echo'))
        self.assertEqual(*[[row for row in text.splitlines() if not row.startswith("#")] for text in (old, new)])


if __name__ == "__main__":
    unittest.main()
