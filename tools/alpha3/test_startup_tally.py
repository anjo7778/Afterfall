"""Offline checks for the startup-only launch count."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from startup_tally import END, MODS, classify, main, upper_bound
from test_arrival_report import CALLBACKS, REAL_FAILED, REAL_FIRST, ROLLBACK
from visit_watch import replay

CLEAN = "\n".join([*MODS, f"[26Dec2026 12:00:00.000] [main/ERROR] [Main/]: {END} "])


class StartupTests(unittest.TestCase):
    def test_classify(self):
        self.assertEqual(classify(CLEAN)[0], "clean")
        self.assertEqual(classify("\n".join([*MODS, CALLBACKS, ROLLBACK]))[0], "registration")
        for log in ("", "\n".join(MODS), CLEAN + "\n" + CLEAN, CLEAN.replace(MODS[0], ""),
                    CLEAN + "\n[main/ERROR]: another problem", CLEAN + "\n" + CALLBACKS):
            with self.subTest(log=log[-60:]):
                self.assertEqual(classify(log)[0], "review")

    def test_real_failure_agrees_with_visit_watch(self):
        """The real 105604 lines get the same result from both tools, wherever the log ends."""
        for lines, expected in (([REAL_FIRST, REAL_FAILED, ROLLBACK], "registration"),
                                ([REAL_FIRST, REAL_FAILED], "registration"),  # Ended before the rollback line.
                                ([REAL_FIRST], "review")):  # Not yet known to be fatal.
            log = "\n".join([*MODS, *lines])
            with self.subTest(lines=len(lines)):
                result, reason = classify(log)
                self.assertEqual(expected, result)
                self.assertIn(REAL_FIRST, reason)
                self.assertEqual(expected == "registration", replay(log, 1, "server")[0][0] == "registration")
        # Without the error level the text is not a failure by itself.
        harmless = REAL_FAILED.replace("/ERROR]", "/INFO]")
        self.assertEqual("review", classify(CLEAN + "\n" + harmless + "\n" + CALLBACKS)[0])
        self.assertEqual("clean", classify(CLEAN + "\n" + harmless)[0])

    def test_upper_bound(self):
        self.assertAlmostEqual(upper_bound(0, 20), 1 - 0.05 ** (1 / 20), places=9)
        self.assertGreater(upper_bound(1, 20), upper_bound(0, 20))
        self.assertEqual(upper_bound(3, 3), 1)
        for bad in ((0, 0), (2, 1)):
            with self.assertRaises(ValueError):
                upper_bound(*bad)

    def test_count_every_launch(self):
        with TemporaryDirectory() as tmp, redirect_stdout(StringIO()) as out:
            roots = [Path(tmp) / str(i) for i in range(4)]
            for root, log in zip(roots, (CLEAN, CLEAN, ROLLBACK)):
                (root / "logs").mkdir(parents=True)
                (root / "logs/latest.log").write_text(log, encoding="utf8")
                (root / "probe.json").write_text('{"exit": 0, "timed_out": false}')
            self.assertEqual(main(roots[:2]), 0)
            for bad in ('{"exit": null, "timed_out": true}', '{"exit": 1, "timed_out": false}'):
                (roots[1] / "probe.json").write_text(bad)
                self.assertEqual(main(roots[1:2]), 1)
            (roots[1] / "probe.json").unlink()
            self.assertEqual(main(roots[1:2]), 1)
            (roots[1] / "probe.json").write_text('{"exit": 0, "timed_out": false}')
            self.assertEqual(main(roots), 1)
            self.assertIn("Registration failures 1 of 3. Launches needing review 1", out.getvalue())
            (roots[0] / "world").mkdir()
            self.assertEqual(main(roots[:2]), 1)
            with self.assertRaises(ValueError):
                main([roots[1], roots[1]])


if __name__ == "__main__":
    unittest.main()
