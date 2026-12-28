"""Offline checks for the opt-in engine fuel fix: invented logs, and the limits of its source. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import engine_fix_check

REPO = Path(__file__).resolve().parents[2]
FIX = REPO / "src/enginefuel/java/dev/afterfall/EngineFuelSave.java"
MARK = "[Server thread/INFO]: AF_ENGINE_SAVE marked dimension=minecraft:overworld chunk=114,430 engines=2"


def state(number, when, x=1830):
    return (f"[Server thread/INFO]: AF_ZCT_SAVE state pass={number} when={when} time=900 pos={x},68,6884 "
            "burn=400.0 unsaved=false")


def visit(number, marks=(MARK,), written=True):
    return [f"[Server thread/INFO]: {engine_fix_check.ACTIVE}", state(number, "written"), state(number, "stopping"),
            state(number, "unloading"), *marks, *([state(number, "written")] if written else []),
            f"[Render thread/INFO]: AF_ZCT_SAVE copied pass={number}"]


class EngineFixTests(unittest.TestCase):
    def judge(self, **second):
        """Four visits. The options change the second one."""
        lines = visit(1, marks=()) + visit(2, **second) + visit(3) + visit(4)
        with redirect_stdout(StringIO()):
            return engine_fix_check.check("\n".join(lines))

    def test_scoped_marks_pass(self):
        self.assertEqual(([], []), self.judge())

    def test_wrong_marks_fail(self):
        for name, options, text in (
                ("other chunk", {"marks": (MARK, MARK.replace("114,430", "115,430"))}, "without a known engine"),
                ("other dimension", {"marks": (MARK, MARK.replace("overworld", "the_nether"))}, "without a known engine"),
                ("twice", {"marks": (MARK, MARK)}, "more than once"),
                ("not written", {"written": False}, "not written afterwards")):
            with self.subTest(name):
                failures, review = self.judge(**options)
                self.assertEqual([], review)
                self.assertTrue(any(text in failure for failure in failures), failures)

    def test_missing_proof_is_incomplete(self):
        failures, review = self.judge(marks=())
        self.assertEqual(([], 1), (failures, len(review)), review)
        with redirect_stdout(StringIO()):
            self.assertEqual(7, len(engine_fix_check.check("")[1]))  # Four visits not active, three without a mark.
            with TemporaryDirectory() as folder:
                self.assertEqual(2, engine_fix_check.main([folder]))

    def test_fix_is_opt_in_and_only_marks(self):
        source = FIX.read_text(encoding="utf8")
        self.assertEqual(1, source.count("setUnsaved(true)"))
        for text in ('"AF_ENGINE_SAVE active engine={}"', '"AF_ENGINE_SAVE marked dimension={} chunk={},{} engines={}"',
                     '"simulated:portable_engine"', "if (chunk.isUnsaved()) return;"):
            self.assertIn(text, source)
        # No engine writes, no saves started, no chunk lookups or tickets, no block changes.
        for text in ("setChanged", "blockEntityChanged", "loadWithComponents", "putInt", "saveEverything", "saveAllChunks",
                     "getChunkSource", "getChunkAt", "getChunkNow", "RegionTicket", "setBlock"):
            self.assertNotIn(text, source)
        self.assertNotIn("enginefuel", (REPO / "build.gradle").read_text(encoding="utf8"))
        profile = (REPO / "tools/alpha3-reopen.gradle").read_text(encoding="utf8")
        self.assertIn("gradleProperty('alpha3EngineFuelFix')", profile)
        self.assertEqual(1, profile.count("src/enginefuel/java"))
        self.assertIn("full-fix)", (REPO / "tools/alpha3-reopen-check.sh").read_text(encoding="utf8"))
        # The gate must not know about the fix.
        self.assertNotIn("AF_ENGINE_SAVE", (REPO / "tools/alpha3/fuel_continuity.py").read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
