"""Offline checks for explore_triage.py. The report text comes from the real report code on synthetic chunks. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import entity_life
import explore_change_check
import explore_triage
from test_explore_change_check import KEY, raw

LEAVES = "minecraft:oak_leaves[distance={},persistent=false,waterlogged=false]"
TICK = "LeavesBlock.tick>BlockBehaviour$BlockStateBase.tick"
SITE, LAND = explore_triage.AREAS


def record(after, cause, count=4096):
    """The recorder saw the first places of the section at Y 96."""
    return {(16 * KEY[0] + i % 16, 96 + i // 256, 16 * KEY[1] + i // 16 % 16): (entity_life.state(after), cause) for i in range(count)}


def report(first=None, strict=None, complete="complete, 1 places"):
    """A whole report. Only the site between copies 1 and 2 changed, as printed in first."""
    empty = "Changed blocks 0  in chunks that had never been active before 0\n"
    count = strict if strict is not None else 4096 if first else 0
    text = f"INCOMPLETE Copy 1 to 2: {count} blocks changed in {SITE}, 0 of them sculk, first at (1, 2, 3): []\n" if count else ""
    text += "=== EVIDENCE ONLY. The result above stays as it is\n"
    for a, b in explore_triage.STEPS:
        text += f"--- Evidence, copy {a} to {b}\nEntity record complete  block record {complete}\n"
        for area in (SITE, LAND):
            text += f"In {area}:\n" + (first if first and (a, area) == (1, SITE) else empty)
    return text + "=== END OF EVIDENCE. Result of the check: exit 2\n"


def triage(text):
    with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
        path = Path(folder) / "report.txt"
        path.write_text(text, encoding="utf8")
        return explore_triage.main(["report", str(path)]), out.getvalue()


class ShapeTest(unittest.TestCase):
    def test_only_changes_that_the_code_can_make_are_natural(self):
        water = "minecraft:water[level={}]".format
        for before, after, wanted in (
                (LEAVES.format(7), LEAVES.format(3), "leaves"),
                (LEAVES.format(7), LEAVES.format(3).replace("waterlogged=false", "waterlogged=true"), None),
                (LEAVES.format(7), "minecraft:air", None),
                ("minecraft:oak_fence[east=true]", "minecraft:oak_fence[east=false]", None),
                ("minecraft:cave_air", water(3), "fluid"), (water(3), "minecraft:air", "fluid"), (water(3), water(8), "fluid"),
                (water(0), "minecraft:air", "suspect"), (water(0), water(1), "suspect"), (water(3), "minecraft:lava[level=2]", "suspect"),
                ("minecraft:bricks", "minecraft:air", None), ("minecraft:moss_carpet", water(2), None)):
            with self.subTest((before, after)):
                self.assertEqual(wanted, explore_triage.shape(before, after))
        self.assertEqual("fluid", explore_triage.family("FlowingFluid.spreadTo>FlowingFluid.spread"))
        for cause in (None, "-", "Mod.other>LeavesBlock.tick"):  # The nearest code counts.
            self.assertIsNone(explore_triage.family(cause))

    def test_minimum_holds_for_any_assignment(self):
        change = LEAVES.format(7), LEAVES.format(6)
        for pairs, causes, proven in ((100, 100, 100), (90, 80, 70), (40, 50, 0)):
            result = explore_triage.Result(100)
            explore_triage.from_group(result, 100, "same block, other properties", "recorded", [(pairs, *change)], [(causes, TICK)])
            self.assertEqual((proven, 0, 100 - proven), (result.proven, result.look, sum(result.open.values())))
        for evidence in ("waiting", "unfinished", "none"):
            result = explore_triage.Result(100)
            explore_triage.from_group(result, 100, "same block, other properties", evidence, [(100, *change)], [])
            self.assertEqual((0, 100), (result.proven, sum(result.open.values())))


class ReportTest(unittest.TestCase):
    def test_missing_or_contradicting_reports_are_never_clean(self):
        self.assertEqual(0, triage(report())[0])
        for text, wanted in (("", "No evidence section"), (report().replace(f"In {LAND}:", "In another place:"), "not in the report"),
                             (report(strict=5), "differ"), (report(complete="missing"), "block record is missing"),
                             (report().partition("=== END")[0], "end of the evidence section is missing")):
            with self.subTest(wanted):
                code, out = triage(text)
                self.assertEqual(2, code, out)
                self.assertIn(wanted, out)


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic chunks")
class BothWaysTest(unittest.TestCase):
    def both(self, before, after, seen):
        """The exit and output for the printed report, and the result for the chunks themselves."""
        old, new = {KEY: raw(before)}, {KEY: raw(after)}
        with redirect_stdout(StringIO()) as out:
            explore_change_check.report_blocks(old, new, {KEY}, seen)
        text = report(out.getvalue())
        code, shown = triage(text)
        logged = "".join(f"job\tCalvale\t2026-12-29T01:02:03.4567890Z {line}\n" for line in text.splitlines())
        self.assertEqual((code, shown), triage(logged))
        return code, shown, explore_triage.judge_places(old, new, {KEY}, seen)

    def test_proven_ticks(self):
        for before, after, cause in ((LEAVES.format(6), LEAVES.format(7), TICK),
                                     ("minecraft:air", "minecraft:water[level=1]", "FlowingFluid.spreadTo>FlowingFluid.spreadToSides")):
            with self.subTest(cause):
                code, out, result = self.both(before, after, record(after, cause))
                self.assertEqual(0, code, out)
                self.assertEqual((4096, 4096, 0), (result.total, result.proven, result.look))
                self.assertIn("NOTE at least 4096x", out)
                self.assertIn("nothing is waived", out)

    def test_damage_is_listed_even_with_a_known_cause(self):
        code, out, result = self.both("zct_cities:wall", "minecraft:water[level=1]", record("minecraft:water[level=1]", "FlowingFluid.spreadTo"))
        self.assertEqual(1, code, out)
        self.assertIn("LOOK (3248, 96, -1936): zct_cities:wall to minecraft:water[level=1]", out)
        self.assertIn("LOOK and 4056 more without a listed place", out)
        self.assertEqual((0, 4096, 4096), (result.proven, result.look, len(result.places)))
        for seen in (record("minecraft:air", "FlowingFluid.tick"), {}):  # A lost source, once in the counts, once also as places.
            code, out, result = self.both("minecraft:water[level=0]", "minecraft:air", seen)
            self.assertEqual(1, code, out)
            self.assertEqual((4096, 0), (result.look, sum(result.open.values())))
            self.assertIn("LOOK 4096  OPEN 0", out)

    def test_unknown_or_wrong_cause_stays_open(self):
        after = LEAVES.format(6)
        for seen, proven in (({}, 0), (record(after, "Mod.other"), 0), (record(after, TICK, 1000), 1000), (record(LEAVES.format(5), TICK), 0)):
            code, out, result = self.both(LEAVES.format(7), after, seen)
            self.assertEqual(2, code, out)
            self.assertEqual((proven, 4096 - proven), (result.proven, sum(result.open.values())))
            self.assertIn(f"PROVEN {proven}  LOOK 0  OPEN {4096 - proven}", out)


if __name__ == "__main__":
    unittest.main()
