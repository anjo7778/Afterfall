"""Offline checks for fuel_continuity.py on invented log lines. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import fuel_continuity
import reopen_check
from test_reopen_check import SOURCE

POS = (1830, 68, 6884)
REOPEN = SOURCE.parents[5] / "tools/alpha3-reopen-check.sh"


def lines(number, *rows):
    return "\n".join(f"[Server thread/INFO]: AF_ZCT_SAVE state pass={number} when={when} time={time} "
                     f"pos={','.join(map(str, POS))} burn={burn} unsaved={str(unsaved).lower()}"
                     for when, time, burn, unsaved in rows)


class ContinuityTests(unittest.TestCase):
    def judge(self, rows, disk, least=1):
        with redirect_stdout(StringIO()):
            return fuel_continuity.check(lines(1, *rows), [{POS: disk}], least)

    def test_rollback_of_hosted_run_fails(self):
        """Samples and disk values of run 52212007828, second visit. The live end value at 853 is invented."""
        log = "\n".join(f"AF_ZCT_SAVE fuel pass=2 when={when} time={time} pos=1830,68,6884 burn={burn}"
                        for when, time, burn in (("loaded", 633, 656.0), ("ready", 651, 647.0), ("held", 851, 447.0)))
        with redirect_stdout(StringIO()):
            old = reopen_check.check_fuel(log, [{POS: (420, 656.0)}, {POS: (658, 641.0)}], 1)
        self.assertEqual(([], []), old)  # The reopen check alone cannot see it.
        failures, review = self.judge((("written", 658, 641.0, False), ("held", 851, 447.0, False),
                                       ("stopping", 853, 445.0, False)), (658, 641.0))
        self.assertEqual((1, []), (len(failures), review), failures)
        self.assertIn("ended with BurnTime 445.0 at 853, but the save holds 641.0 from 658, +196.0", failures[0])
        self.assertIn("not marked as changed", failures[0])

    def test_current_save_passes(self):
        for name, rows, disk in (
                ("written at the end", (("stopping", 853, 445.0, True), ("unloading", 853, 445.0, True),
                                        ("written", 853, 445.0, False)), (853, 445.0)),
                ("unloaded before the end", (("held", 851, 447.0, False), ("unloading", 852, 446.0, True),
                                             ("written", 852, 446.0, False)), (852, 446.0)),
                ("idle engine", (("stopping", 853, 445.0, False),), (420, 445.0))):
            with self.subTest(name):
                self.assertEqual(([], []), self.judge(rows, disk))

    def test_every_difference_fails_with_its_cause(self):
        end = ("stopping", 853, 445.0, False)
        for name, rows, disk, text in (
                ("one tick", (end,), (852, 446.0), "+1.0 after reopening"),
                ("lost", (end,), (853, 0.0), "-445.0 after reopening"),
                ("marked but not written", (("stopping", 853, 445.0, True),), (658, 641.0), "was not written"),
                ("write did not arrive", (end, ("written", 853, 445.0, False)), (658, 641.0), "last write was 445.0 at 853")):
            with self.subTest(name):
                failures, review = self.judge(rows, disk)
                self.assertEqual((1, []), (len(failures), review), failures)
                self.assertIn(text, failures[0])

    def test_missing_evidence_is_incomplete(self):
        end = ("stopping", 853, 445.0, False)
        for name, rows, disk, least, count in (("no end", (("held", 851, 447.0, False),), (658, 641.0), 1, 2),
                                               ("no live value", ((*end[:2], "absent", False),), (658, 641.0), 1, 2),
                                               ("no saved value", (end,), (658, None), 1, 2),
                                               ("too few engines", (end,), (853, 445.0), 2, 1)):
            with self.subTest(name):
                failures, review = self.judge(rows, disk, least)
                self.assertEqual(([], count), (failures, len(review)), review)
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            self.assertEqual(2, fuel_continuity.main([folder]))
        self.assertIn("not judged", out.getvalue())

    def test_normal_saves_are_reported(self):
        held, paused, flushed = (("held", 851, 447.0, False), ("paused_save", 851, 447.0, False),
                                 ("flushed_save", 851, 447.0, False))
        for name, rows, texts in (
                ("clean chunk", (held, paused, flushed), ("pause menu save, engine (1830, 68, 6884): chunk not marked as "
                                                          "changed before it, did not write",
                                                          "save-all flush, engine (1830, 68, 6884): chunk not marked")),
                ("only the flush writes", ((*held[:3], True), (*paused[:3], True), ("written", 851, 447.0, False), flushed),
                 ("pause menu save, engine (1830, 68, 6884): chunk marked as changed before it, did not write",
                  "save-all flush, engine (1830, 68, 6884): chunk marked as changed before it, wrote 447.0"))):
            with self.subTest(name), redirect_stdout(StringIO()) as out:
                self.assertEqual([], fuel_continuity.normal_saves(lines(4, *rows), [POS]))
                for text in texts:
                    self.assertIn(text, out.getvalue())
        with redirect_stdout(StringIO()):
            self.assertEqual(1, len(fuel_continuity.normal_saves(lines(4, held, paused), [POS])))

    def test_game_fixture_agrees(self):
        source = SOURCE.read_text(encoding="utf8")
        for text in ('"AF_ZCT_SAVE state pass={} when={} time={} pos={},{},{} burn={} unsaved={}"',
                     "VISITS = ZCT_ONLY ? PASSES : PASSES + 1;", 'state("written"', 'siteState("held"',
                     "if (pass > PASSES) normalSaves(server);",
                     *(f'State("{moment}"' for moment, _ in fuel_continuity.SAVES), 'siteState("stopping"',
                     'state("unloading"'):
            self.assertIn(text, source)
        # The fixture must observe only: no change of the mark, of an engine or of a chunk.
        for text in ("setUnsaved", "setChanged", "blockEntityChanged", "loadWithComponents", "setBlock"):
            self.assertNotIn(text, source)
        script = REOPEN.read_text(encoding="utf8")
        self.assertIn("fuel_continuity.py", script)
        self.assertIn("exit 3", script)


if __name__ == "__main__":
    unittest.main()
