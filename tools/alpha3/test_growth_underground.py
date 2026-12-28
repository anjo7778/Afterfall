"""Offline checks for growth_underground.py on invented reports. The key lines are written by the real comparison."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import fresh_pair_check
import growth_underground

SENSOR, CATALYST = "minecraft:sculk_sensor", "minecraft:sculk_catalyst"
OLD_PLACE, NEW_PLACE = (3190, -40, -1940), (3240, -44, -1915)  # Chunks 199 and 202.
SIGN = {(3185, 70, -1930): {"id": "minecraft:sign"}}
OLD_LINE = "Old chunks compared 36  changed blocks 0  block entities 59 to 59"
LOOT_LINE = ("Unopened containers in the common chunks of the first world "
             "{'zct:tier/rare/office': 18, 'zct:tier/common/shop': 2}  without a fixed seed 0")


def report(whole, grown, *, old=OLD_LINE, loot=LOOT_LINE, extra=(), block=None, boxes=()):
    """The report of growth_check.py for these block entities in the 25 chunks, given as position to id.

    block is what stands at (3184, 64, -1952) in the grown world instead of stone.
    """
    sides = [{**SIGN, **{pos: {"id": kind} if isinstance(kind, str) else kind for pos, kind in side.items()}}
             for side in (whole, grown)]
    with redirect_stdout(StringIO()) as out:
        print(old)
        failures = fresh_pair_check.check_block_entities(*sides)
        section = (199, 4, -122)
        blocks = fresh_pair_check.check_blocks({section: ["minecraft:stone"]},
                                               {section: [block or "minecraft:stone"]}, boxes)
        print(loot)
        for problem in failures + blocks[0]:
            print("FAIL Whole against grown:", problem)
        for problem in blocks[1]:
            print("INCOMPLETE Whole against grown:", problem)
        for line in extra:
            print(line)
    return out.getvalue()


class UndergroundTests(unittest.TestCase):
    def run_tool(self, text):
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            path = Path(folder) / "report.txt"
            path.write_text(text, encoding="utf8")
            code = growth_underground.main([str(path)])
        return code, out.getvalue()

    def test_only_sculk_is_separated_and_the_strict_failure_stays(self):
        code, out = self.run_tool(report({OLD_PLACE: SENSOR}, {NEW_PLACE: CATALYST}))
        self.assertEqual(0, code, out)
        self.assertIn(f"UNDERGROUND {OLD_PLACE} chunk (199, -122): {SENSOR} in the whole world, nothing in the grown "
                      "world, first visit, before the restart", out)
        self.assertIn("generated after the restart", out)
        self.assertIn("RESTART: 1 cannot come from it, because their chunks did not change. 1 stay open", out)
        self.assertIn("STRUCTURE AND LOOT EVIDENCE: EXACT", out)
        self.assertIn("STRICT VERDICT, unchanged: FAILED, 2 failures", out)

    def test_anything_else_stays_a_failure(self):
        sculk = {OLD_PLACE: SENSOR}
        for name, text in (
                ("chest underground", report({OLD_PLACE: "minecraft:chest"}, {})),
                ("built sensor", report({OLD_PLACE: "minecraft:calibrated_sculk_sensor"}, {})),
                ("sculk replaced by a chest", report(sculk, {OLD_PLACE: "minecraft:chest"})),
                ("sculk near the surface", report({(3190, 70, -1940): SENSOR}, {})),
                ("old block", report(sculk, {}, old=OLD_LINE.replace("blocks 0", "blocks 1"))),
                ("old block entity", report(sculk, {}, old=OLD_LINE.replace("to 59", "to 58"))),
                ("loot", report(sculk, {}, extra=["FAIL Whole against grown: Unopened loot at (3186, 68, -1937): None"])),
                ("crash", report(sculk, {}, extra=["FAIL Process 2: The client exited with 1"]))):
            with self.subTest(name):
                code, out = self.run_tool(text)
                self.assertEqual(1, code, out)
                self.assertIn("STRUCTURE AND LOOT EVIDENCE: DIFFERENT", out)
                self.assertNotIn("RESTART:", out)

    def test_controls_for_structure_changes_next_to_sculk(self):
        """Each case has a tolerated sculk difference, so only the other difference may decide the result."""
        sculk, room = {OLD_PLACE: SENSOR}, [(3184, 64, -1952, 3184, 64, -1952)]
        shrieker = "minecraft:sculk_shrieker"
        for name, code, text in (
                ("sculk of another kind", 0, report(sculk, {OLD_PLACE: shrieker})),
                ("highest underground sculk", 0, report({**sculk, (3190, -1, -1940): shrieker}, {})),
                ("sculk at the limit", 1, report({**sculk, (3190, 0, -1940): shrieker}, {})),
                ("block in a room", 1, report(sculk, {}, block="minecraft:air", boxes=room)),
                ("natural block outside, perhaps a wall", 2, report(sculk, {}, block="minecraft:air")),
                ("building block outside", 2, report(sculk, {}, block="minecraft:bricks"))):
            with self.subTest(name):
                found, out = self.run_tool(text)
                self.assertEqual(code, found, out)
                self.assertIn(f"UNDERGROUND {OLD_PLACE}", out)
                self.assertIn("NOT COMPARED between the two worlds", out)
                self.assertIn("STRICT VERDICT, unchanged: FAILED", out)

    def test_missing_evidence_is_incomplete(self):
        good = report({OLD_PLACE: SENSOR}, {})
        cut = "\n".join(line for line in good.splitlines() if not line.startswith("FAIL"))
        ancient = LOOT_LINE.replace("{", "{'minecraft:chests/ancient_city': 3, ")
        for name, text in (
                ("empty", ""), ("cut failures", cut),
                ("no old chunks", good.replace(OLD_LINE, "")),
                ("fewer old chunks", good.replace("compared 36", "compared 35")),
                ("no loot", good.replace(LOOT_LINE, LOOT_LINE.split("{")[0] + "{}  without a fixed seed 0")),
                ("ancient city", good.replace(LOOT_LINE, ancient)),
                ("other terrain", good + "INCOMPLETE Whole against grown: 3 differences outside the boxes\n"),
                ("printed field", report({OLD_PLACE: SENSOR, (3186, 71, -1930): {"id": "minecraft:bell", "Extra": 1}},
                                         {(3186, 71, -1930): {"id": "minecraft:bell", "Extra": 2}}))):
            with self.subTest(name):
                code, out = self.run_tool(text)
                self.assertEqual(2, code, out)
                self.assertIn("STRUCTURE AND LOOT EVIDENCE: INCOMPLETE", out)
        with redirect_stdout(StringIO()) as out:
            self.assertEqual(2, growth_underground.main(["no-such-report.txt"]))
        self.assertIn("STRICT VERDICT, unchanged: not available", out.getvalue())

    def test_it_stays_outside_the_gates(self):
        for path in Path(__file__).parents[1].rglob("*"):
            if path.suffix in (".py", ".sh", ".gradle") and path.name not in (Path(__file__).name, "growth_underground.py"):
                self.assertNotIn("growth_underground", path.read_text(encoding="utf8"), path.name)
        # The one line that the tests write by hand must still be the one that the judge prints.
        source = Path(growth_underground.__file__).with_name("growth_check.py").read_text(encoding="utf8")
        for part in ('"Old chunks compared"', '" changed blocks"', '" block entities"'):
            self.assertIn(part, source)


if __name__ == "__main__":
    unittest.main()
