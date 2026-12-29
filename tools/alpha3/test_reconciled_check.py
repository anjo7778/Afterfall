"""Offline checks for the reconciled verdict on invented saves and records. No game file is read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import gun_city_check
import reconciled_check
import test_fuel_accounting_check as records
import test_strict_reconcile as saves

row = records.row
FIRST = reconciled_check.accounting.ENGINES[0]
RUN = saves.visits(1)  # The values reported for run 52302273238. That run itself is gone and keeps its exit 3.
BEFORE, AFTER = row("saved", 1282, 318.0, 1), row("saved", 2697, 1243.0, 0)


class AccountTests(unittest.TestCase):
    def test_every_tick_and_unit_is_accounted_for(self):
        self.assertEqual(("318 + 1 x 1600 - 675 = 1243, 697 ticks loaded = 675 burning + 22 idle", [], []),
                         reconciled_check.account(RUN[2], BEFORE, AFTER))
        away = [*RUN[2][:2], row("unloaded", 2122, 218.0, 1), row("loaded", 5000, 218.0, 1), row("sample", 5218, 0.0, 1),
                row("sample", 5219, 1599.0, 0), row("held", 5575, 1243.0, 0)]
        self.assertEqual("318 + 1 x 1600 - 675 = 1243, 697 ticks loaded = 675 burning + 22 idle",
                         reconciled_check.account(away, BEFORE, AFTER)[0])

    def test_loss_gain_and_gaps_are_told_apart(self):
        rows = RUN[2]
        for name, seen, before, after, kind, text in (
                ("unit lost", [*rows[:-1], row("held", 2697, 1242.0, 0)], BEFORE, row("saved", 2697, 1242.0, 0), 1, "357 units in 356"),
                ("heat from nothing", [*rows[:3], row("sample", 2341, 1601.0, 0), row("held", 2697, 1245.0, 0)], BEFORE,
                 row("saved", 2697, 1245.0, 0), 1, "-1 units in 1"),
                ("coal kept but burned", [*rows[:3], row("sample", 2341, 1599.0, 1), row("held", 2697, 1243.0, 1)], BEFORE,
                 row("saved", 2697, 1243.0, 1), 1, "-1599 units"),
                ("other item gone", [row("loaded", 2000, 318.0, 1, stick=1), *rows[1:]], row("saved", 1282, 318.0, 1, stick=1), AFTER, 1,
                 "items other than used coal"),
                ("save kept the coal", rows, BEFORE, row("saved", 2697, 1243.0, 1), 1, "inventory does not fit"),
                ("changed while closed", rows, row("saved", 1282, 400.0, 1), AFTER, 1, "do not start and end"),
                ("lighting not seen", [*rows[:3], rows[-1]], BEFORE, AFTER, 2, "a change was not recorded"),
                ("idle time not seen", [rows[0], *rows[2:]], BEFORE, AFTER, 2, "a change was not recorded"),
                ("no records", [], BEFORE, AFTER, 2, "no records"), ("no save", rows, None, AFTER, 2, "no save"),
                ("no value", rows, row("saved", 1282, None, 1), AFTER, 2, "absent")):
            with self.subTest(name):
                result = reconciled_check.account(seen, before, after)
                self.assertTrue(any(text in problem for problem in result[kind]), result)

    def test_original_exits_and_gates_stay(self):
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            codes = [reconciled_check.main([folder, "--game-exit", str(code)]) for code in (0, 1, 2, 5, 6, 8, 9, 3)]
        self.assertEqual([0, 1, 2, 5, 6, 8, 9, reconciled_check.MISSING], codes)
        self.assertIn("the reconciliation was not tried", out.getvalue())
        tools = Path(__file__).parents[1]
        script = (tools / "alpha3-reconciled.sh").read_text(encoding="utf8")
        for text in ("!= github-hosted", 'bash tools/alpha3-fuel-accounting.sh "$1" || original=$?', '--game-exit "$original"',
                     'exit "$result"'):
            self.assertIn(text, script)
        # The original judges and scripts do not know the new verdict, so it cannot soften them.
        for path in tools.rglob("*"):
            if path.suffix in (".py", ".sh", ".gradle") and path.name not in (
                    Path(__file__).name, "reconciled_check.py", "alpha3-reconciled.sh"):
                text = path.read_text(encoding="utf8")
                if path.name.startswith("test_"):  # Another test may list the two file names as allowed, but not use them.
                    text = text.replace('"reconciled_check.py"', "").replace('"test_reconciled_check.py"', "")
                self.assertNotIn("reconciled_check", text, path.name)


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class VerdictTests(unittest.TestCase):
    def setUp(self):
        self.saves = saves.ReconcileTests()
        self.addCleanup(self.saves.doCleanups)

    def judge(self, root, blood=([], []), strict=saves.strict):
        with mock.patch.object(gun_city_check, "judge", strict), redirect_stdout(StringIO()) as out, \
                mock.patch.object(reconciled_check.blood_pack_check, "judge", return_value=blood):
            code = reconciled_check.main([str(root), "--game-exit", "3"])
        return code, out.getvalue()

    def test_burned_coal_is_accepted_and_the_original_failure_stays_visible(self):
        for options in ({"keyed": True}, {"keyed": True, "coal": 3}, {"flat": True}):
            with self.subTest(options):
                code, out = self.judge(self.saves.build(**options))
                self.assertEqual(0, code, out)
                for pos in reconciled_check.accounting.ENGINES:
                    self.assertIn(f"ACCOUNT engine {pos}, reopen 2: 318 + 1 x 1600 - 675 = 1243, 697 ticks loaded", out)
                    self.assertIn(f"ORIGINAL STRICT FAILURE, kept: Reopen 2: simulated:portable_engine at {pos} lost", out)
                self.assertIn("ORIGINAL VERDICT: exit 3, NOT PASSED", out)
                self.assertIn("RECONCILED VERDICT: PASS", out)

    def test_anything_else_is_rejected(self):
        from nbtlib import Int

        def engine(burn, coal):
            return lambda parts: parts.update({FIRST: self.saves.engine(FIRST, burn, coal, keyed=True)})

        def cargo(parts):
            parts["cargo"]["HeldItem"]["Item"]["count"] = Int(2)

        for name, options in (
                ("coal lost beside the use", {"change": engine(1243.0, 0), "coal": 2}),
                ("coal duplicated", {"change": engine(1243.0, 1)}), ("heat lost", {"change": engine(1200.0, 0)}),
                ("heat gained", {"change": engine(1300.0, 0)}), ("other item lost", {"change": cargo}),
                ("other data changed", {"change": lambda parts: parts["cargo"].update({"Extra": Int(1)})}),
                ("block changed", {"stairs": {(1830, 70, 6890): "north"}})):
            with self.subTest(name):
                code, out = self.judge(self.saves.build(keyed=True, **options))
                self.assertEqual(reconciled_check.REJECTED, code, out)
                self.assertIn("RECONCILED VERDICT: FAIL", out)
                self.assertIn("ORIGINAL VERDICT: exit 3, NOT PASSED", out)
        root = self.saves.build(keyed=True)
        for name, options, text in (
                ("blood pack", {"blood": (["changed"], [])}, "REJECTED Blood pack: changed"),
                ("other strict failure", {"strict": lambda *args: ([*saves.strict(*args)[0], "Reopen 1: something"], [])},
                 "REJECTED Strict failure without an explanation: Reopen 1: something"),
                ("no strict failure", {"strict": lambda *_: ([], [])}, "exit 3 came from something else")):
            with self.subTest(name):
                code, out = self.judge(root, **options)
                self.assertEqual(reconciled_check.REJECTED, code, out)
                self.assertIn(text, out)

    def test_missing_evidence_is_no_pass(self):
        root = self.saves.build(keyed=True)
        self.assertEqual(reconciled_check.MISSING, self.judge(root, blood=([], ["not seen"]))[0])
        log = root / "logs/latest.log"
        lines = log.read_text(encoding="utf8").splitlines()
        for name, gap in (("lighting", "time=2341"), ("idle time", "time=2022"), ("start", "time=2000")):
            with self.subTest(name):
                log.write_text("\n".join(line for line in lines if gap not in line), encoding="utf8")
                code, out = self.judge(root)
                self.assertEqual(reconciled_check.MISSING, code, out)
                self.assertIn("RECONCILED VERDICT: INCOMPLETE", out)


if __name__ == "__main__":
    unittest.main()
