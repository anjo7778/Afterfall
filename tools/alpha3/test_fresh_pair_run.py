"""Offline checks for fresh_pair_run.py. The worlds and logs are synthetic and no game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import fresh_pair_run
import test_fresh_pair_check
import test_world_checks

REPO = Path(__file__).resolve().parents[2]


def log(started):
    """One game process that made one fresh world."""
    return "\n".join(f"[Render thread/INFO]: AF_ZCT_SAVE {text}" for text in (
        "start scope=full screen=Title", f"process part=1 pid=7 started={started}", "ready pass=1 chunks=81",
        "copied pass=1", "DONE part=1"))


class RunCase(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)

    def logs(self, *texts):
        for number, text in enumerate(texts, 1):
            path = self.root / str(number) / "logs/latest.log"
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text, encoding="utf8")

    def judge(self, *codes):
        target = self.root / "summary.md"
        with redirect_stdout(StringIO()) as out:
            code = fresh_pair_run.main([str(self.root), "--exits", *map(str, codes), "--summary", str(target)])
        return code, out.getvalue(), target.read_text(encoding="utf8")


class ProcessTests(RunCase):
    def test_script_makes_two_plain_worlds(self):
        script = (REPO / "tools/alpha3-fresh-pair-check.sh").read_text(encoding="utf8")
        for text in ("github-hosted", "for number in 1 2", "-Palpha3ReopenCheck=full -Palpha3RestartPart=1", "--simulated",
                     'mv "$root" "$pair/$number"', "fresh_pair_run.py", "GITHUB_STEP_SUMMARY"):
            self.assertIn(text, script)
        self.assertNotIn("alpha3EngineFuelFix", script)
        self.assertNotIn("RestartPart=2", script)

    def test_unfinished_or_repeated_runs_fail(self):
        for name, logs, codes, text in (
                ("crash", (log(1000),), (1,), "FAIL World 1: The client exited with 1"),
                ("second missing", (log(1000),), (1,), "FAIL World 2: the game was not started"),
                ("same process", (log(1000), log(1000)), (0, 0), "later game process"),
                ("no process", (log(1000), ""), (0, 0), "one fresh start for each world"),
                ("no saves", (log(1000), log(2000)), (0, 0), "nothing was compared")):
            with self.subTest(name):
                self.logs(*logs)
                code, out, summary = self.judge(*codes)
                self.assertEqual(1, code, out)
                self.assertIn(text, out)
                self.assertIn("**FAIL.**", summary)


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic worlds")
class PairTests(RunCase):
    def setUp(self):
        super().setUp()
        self.logs(log(1000), log(2000))
        self.worlds = test_fresh_pair_check.FreshPairTests()
        self.worlds.builder = test_world_checks.WorldCheckTests()
        self.worlds.builder.root = self.root
        self.worlds.world("1/copies/1", 1)

    def test_equal_worlds_pass(self):
        self.worlds.world("2/copies/1", 2)
        code, out, summary = self.judge(0, 0)
        self.assertEqual(0, code, out)
        self.assertIn("Result: PASS", out)
        for text in ("**PASS.**", "Glue entities 2 and 2", "Seed 7211", "### Failures\n\nNone.", "### Limits"):
            self.assertIn(text, summary)

    def test_summary_shows_the_difference(self):
        parts = self.worlds.builder.vehicles()
        parts["loot3"] = self.worlds.builder.barrel((1798, 66, 6850), seed=99)
        self.worlds.world("2/copies/1", 2, parts)
        code, out, summary = self.judge(0, 0)
        self.assertEqual(1, code, out)
        self.assertIn("Unopened loot at (1798, 66, 6850)", summary)
        self.assertNotIn("**PASS.**", summary)

    def test_open_points_are_not_a_pass(self):
        from nbtlib import Float

        self.worlds.world("2/copies/1", 1)  # The same save time and UUIDs, like a copy.
        self.assertEqual(2, self.judge(0, 0)[0])
        # An unknown error line needs a person too, and unjudged fields stay visible.
        parts = self.worlds.builder.vehicles()
        parts["mount0"]["CannonYaw"] = Float(90)
        self.root = self.worlds.builder.root = self.root / "again"
        self.logs(log(1000), log(2000) + "\n[Server thread/ERROR]: odd")
        self.worlds.world("1/copies/1", 1)
        self.worlds.world("2/copies/1", 2, parts)
        code, out, summary = self.judge(0, 0)
        self.assertEqual(2, code, out)
        for text in ("**INCOMPLETE.**", "World 2: 1 other error lines", "REVIEW createbigcannons:cannon_mount CannonYaw added"):
            self.assertIn(text, summary)


if __name__ == "__main__":
    unittest.main()
