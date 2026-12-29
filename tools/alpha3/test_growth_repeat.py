"""Offline checks for growth_repeat.py on small synthetic saves and logs. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
import re
import unittest
from unittest.mock import patch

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


def printed(text):
    """The positions in the printed list. Its lines start with two spaces and hold nothing else."""
    return {tuple(map(int, pos.split(","))) for line in re.findall(r"^  (-?\d+,.*)$", text, re.M) for pos in line.split()}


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
            found = growth_repeat.main([str(self.root), str(self.root / "report.txt"), "--exit", str(code),
                                        "--list", str(self.root / "blocks.tsv")])
        self.assertEqual(expected, found, out.getvalue())
        for text in (*texts, "there is no waiver for sculk"):
            self.assertIn(text, out.getvalue())
        return out.getvalue()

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
        self.assert_result(3, f"SCULK OPEN {ALONE}", "1 of 4 sculk places stay open",
                           "LIST OPEN 1x first stone, second stone, grown chest, before the restart stone at carvers\n"
                           "  3247,70,-1915\n")

    def test_open_place_of_another_block_is_never_a_clean_result(self):
        self.build({**GROWN, (3247, 70, -1915): "minecraft:andesite"})
        self.assert_result(3, "0 of 3 sculk places stay open, and 1 of 1 other places")

    def test_1766_open_places_as_in_run_52436717238_are_all_counted_and_kept(self):
        kinds = ["minecraft:andesite"] * 1000 + ["minecraft:tuff"] * 700 + ["minecraft:bricks"] * 66
        many = {(3232 + i % 16, 64 + i // 256, -1920 + i // 16 % 16): kind for i, kind in enumerate(kinds)}
        twin = (3215, 70, -1910)  # Only the second whole world has it.
        self.build({**GROWN, **many}, {**SECOND, twin: "minecraft:granite"})
        texts = ("0 of 3 sculk places stay open, and 1766 of 1766 other places", "All other blocks by reason {'OPEN': 1766}",
                 "CHUNK (202, -120) OPEN 1766: {'Y 48 to 159': 1766}", "OPEN KIND 66x minecraft:stone to minecraft:bricks",
                 "Open kinds 3 with 1766 places, shown 3 with 1766", "COMPLETE LIST blocks.tsv: 1770 places")
        full = self.assert_result(3, *texts, "Printed 1770 of 1770 places. 0 are only in the complete list")
        self.assertNotIn("INCOMPLETE", full)
        data = (self.root / "blocks.tsv").read_bytes()
        rows = [line.split("\t") for line in data.decode("utf8").splitlines()]
        self.assertEqual(list(growth_repeat.COLUMNS), rows[0])
        found = {tuple(map(int, row[:3])): row[3:] for row in rows[1:]}
        self.assertEqual((1770, 1770), (len(rows) - 1, len(found)))
        self.assertEqual({**many, OLD: SENSOR, SAME: CATALYST, VARIES: SENSOR, twin: "minecraft:stone"},
                         {pos: row[3] for pos, row in found.items()})
        self.assertEqual(set(many), {pos for pos, row in found.items() if row[0] == growth_repeat.OPEN})
        self.assertEqual(growth_repeat.TWIN, found[twin][0])
        self.assertEqual(found.keys(), printed(full))

        # A smaller limit shortens the printed list only. Every count, the file and the exit stay the same.
        with patch.object(growth_repeat, "MAX_LIST", 5000):
            short = self.assert_result(3, *texts)
        self.assertEqual(data, (self.root / "blocks.tsv").read_bytes())
        shown = printed(short)
        self.assertTrue(set() < shown < found.keys())
        self.assertIn(f"Printed {len(shown)} of 1770 places. {1770 - len(shown)} are only in the complete list", short)
        self.assertLessEqual(shown, set(many))  # Open places come first.
        self.assertLess(len(short), len(full))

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
    def test_printed_report_stays_small_for_any_number_of_places(self):
        # Every block of 25 sections, with many kinds. No save is needed.
        rows = {(3184 + x, y, -1984 + z): (growth_repeat.OPEN, "minecraft:stone", "minecraft:stone", f"some:block_{x * z % 500}",
                                          "minecraft:air", "minecraft:carvers")
                for x in range(80) for y in range(16) for z in range(80)}
        with redirect_stdout(StringIO()) as out:
            growth_repeat.print_rows(rows)
        text = out.getvalue()
        self.assertLess(len(text), growth_repeat.MAX_LIST + 20_000)
        shown = len(printed(text))
        self.assertIn("All places by reason {'OPEN': 102400} total 102400", text)
        self.assertIn(f"Printed {shown} of 102400 places. {102400 - shown} are only in the complete list", text)
        self.assertEqual(102400, sum(int(count) for count in re.findall(r"^CHUNK \(.*\) OPEN (\d+):", text, re.M)))

    def test_strict_check_runs_first_and_its_exit_wins(self):
        script = (TOOLS / "alpha3-growth-repeat.sh").read_text(encoding="utf8")
        order = [script.index(text) for text in (
            "!= github-hosted", "bash tools/alpha3-growth-complete.sh", 'mv "$root/saves/zct-whole"', "-Palpha3GrowthPart=3",
            "growth_repeat.py \"$root\"", "--list build/alpha3-growth-repeat-blocks.tsv", 'if [[ $game != 0 ]]; then exit "$game"; fi\nexit "$result"')]
        self.assertEqual(sorted(order), order)
        for name in ("growth_check.py", "growth_pairs.py", "fresh_pair_check.py"):
            self.assertNotIn("growth_repeat", (TOOLS / "alpha3" / name).read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
