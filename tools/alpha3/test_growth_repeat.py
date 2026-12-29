"""Offline checks for growth_repeat.py on small synthetic saves and logs. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
import unittest

import growth_check
import growth_repeat
import test_growth_control as control
from test_growth_check import log

TOOLS = Path(__file__).parents[1]
SENSOR, CATALYST, SHRIEKER = control.SENSOR, control.CATALYST, "minecraft:sculk_shrieker"
OLD, SAME, VARIES, ALONE = control.OLD_PLACE, control.NEW_PLACE, (3244, -44, -1915), (3246, -44, -1915)  # Chunks 199 and 202.
GROWN = {OLD: SENSOR, SAME: CATALYST, VARIES: SENSOR}
SECOND = {SAME: CATALYST, VARIES: SHRIEKER}
REPORT = "--- Whole world against grown world\nFAIL Whole against grown: Block entity at (1, -40, 1): something"


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class GrowthRepeatTest(unittest.TestCase):
    def build(self, grown=GROWN, second=SECOND, *, first=None, before=None):
        builder = control.GrowthControlTest()
        builder.setUp()
        self.addCleanup(builder.doCleanups)
        self.root = builder.root
        (self.root / "logs/part4.log").write_text(log(3, 81, started=4), encoding="utf8")
        (self.root / "report.txt").write_text(REPORT, encoding="utf8")
        site = dict.fromkeys(growth_check.SITE, control.FULL)
        old = {pos: kind for pos, kind in grown.items() if pos[0] // 16 <= growth_check.BORDER}
        # The first visit leaves the next column decorated and the one after it without decoration.
        unfinished = {(201, z): "minecraft:initialize_light" for z in range(-126, -117)}
        unfinished |= {(202, z): "minecraft:carvers" for z in range(-126, -117)}
        builder.world("copies/1", {**dict.fromkeys(growth_check.OLD, control.FULL), **unfinished}, 1,
                      old if before is None else before)
        builder.world("saves/zct-grown", site, 2, grown)
        builder.world("copies/whole-1", site, 3, first or {})
        if second is not None:
            builder.world("saves/zct-whole", site, 4, second)

    def assert_result(self, expected, *texts, code=0):
        with redirect_stdout(StringIO()) as out:
            found = growth_repeat.main([str(self.root), str(self.root / "report.txt"), "--exit", str(code)])
        self.assertEqual(expected, found, out.getvalue())
        for text in (*texts, "there is no waiver for sculk"):
            self.assertIn(text, out.getvalue())

    def test_each_place_gets_its_reason(self):
        self.build()
        self.assert_result(
            0, "none of the 3 sculk places needs the restart", "Old chunks compared 36  changed blocks 0",
            f"SCULK BEFORE THE RESTART {OLD} chunk (199, -122): minecraft:stone in the first whole world",
            f"SCULK SAME WITHOUT A RESTART {SAME} chunk (202, -120): minecraft:stone in the first whole world, {CATALYST} in "
            f"the second, {CATALYST} in the grown one",
            f"SCULK VARIES WITHOUT A RESTART {VARIES} chunk (202, -120): minecraft:stone in the first whole world, {SHRIEKER} in "
            f"the second, {SENSOR} in the grown one")

    def test_place_that_only_the_grown_world_has_stays_open(self):
        self.build({**GROWN, ALONE: SENSOR, (3247, 70, -1915): "minecraft:chest"})
        self.assert_result(3, f"SCULK OPEN {ALONE}", "1 of 4 sculk places stay open", "OTHER OPEN (3247, 70, -1915)")

    def test_save_before_the_restart_proves_only_sculk_that_was_there(self):
        self.build({**GROWN, ALONE: SENSOR}, before={OLD: SENSOR, ALONE: SENSOR})
        self.assert_result(0, f"SCULK BEFORE THE RESTART {ALONE} chunk (202, -120)",
                           f"before the restart {SENSOR} in a chunk at minecraft:carvers")
        # Both whole worlds have sculk in the decorated column 201, the grown one never had it. That stays open.
        place = (3220, -44, -1915)
        self.build(second={**SECOND, place: SENSOR}, first={place: SENSOR})
        self.assert_result(3, f"SCULK OPEN {place} chunk (201, -120)",
                           "before the restart minecraft:stone in a chunk at minecraft:initialize_light")
        # Other sculk at the same place was replaced after the restart.
        self.build({**GROWN, ALONE: SENSOR}, before={OLD: SENSOR, ALONE: SHRIEKER})
        self.assert_result(3, f"SCULK OPEN {ALONE}", f"before the restart {SHRIEKER} in a chunk")

    def test_changed_old_chunk_is_damage_and_explains_nothing(self):
        self.build(before={})
        self.assert_result(1, "FAIL 1 blocks changed in old chunks", f"SCULK OPEN {OLD}", "REPEAT DIAGNOSIS: FAILED")

    def test_missing_evidence_and_failed_runs_are_no_answer(self):
        self.build({}, {})
        self.assert_result(2, "INCOMPLETE No sculk block entity differed this time")
        self.build(second=None)
        self.assert_result(1, "FAIL Not all four saves exist")
        self.build()
        self.assert_result(1, "FAIL Process 4: The client exited with 1", code=1)
        report = self.root / "report.txt"
        report.write_text(f"{REPORT}\nFAIL Process 2: The client exited with 1", encoding="utf8")
        self.assert_result(1, "FAIL Strict report: FAIL Process 2")
        report.write_text("", encoding="utf8")
        self.assert_result(2, "INCOMPLETE The strict report did not compare the worlds")
        report.write_text(REPORT, encoding="utf8")
        (self.root / "logs/part4.log").write_text(log(3, 81), encoding="utf8")  # The log of process 3 once more.
        self.assert_result(1, "FAIL The logs do not show process 4 as a later process")


class GrowthRepeatFilesTest(unittest.TestCase):
    def test_strict_check_runs_first_and_its_exit_wins(self):
        script = (TOOLS / "alpha3-growth-repeat.sh").read_text(encoding="utf8")
        order = [script.index(text) for text in (
            "!= github-hosted", "bash tools/alpha3-growth-complete.sh", 'mv "$root/saves/zct-whole"', "-Palpha3GrowthPart=3",
            "growth_repeat.py \"$root\"", 'if [[ $game != 0 ]]; then exit "$game"; fi\nexit "$result"')]
        self.assertEqual(sorted(order), order)
        for name in ("growth_check.py", "growth_pairs.py", "fresh_pair_check.py"):
            self.assertNotIn("growth_repeat", (TOOLS / "alpha3" / name).read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
