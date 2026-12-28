"""Offline checks for strict_reconcile.py on invented saves and fuel records. No game file is read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
import shutil
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import fuel_accounting_check as accounting
import gun_city_check
import reopen_check
import save_check
import strict_reconcile
import test_fuel_accounting_check as records
import test_reopen_check

CARGO = (1840, 70, 6890)  # Inside the second vehicle box.


def visits(coal):
    """The values reported for run 52302273238: 318 before reopen 2, then 675 units burned in 697 ticks, 1243 after it."""
    row = records.row
    return [[row("loaded", 900, 500.0, coal), row("held", 1000, 400.0, coal)],
            [row("loaded", 1200, 400.0, coal), row("held", 1282, 318.0, coal)],
            [row("loaded", 2000, 318.0, coal), row("sample", 2022, 318.0, coal), row("sample", 2340, 0.0, coal),
             row("sample", 2341, 1599.0, coal - 1), row("held", 2697, 1243.0, coal - 1)]]


def strict(root, code):
    """The save comparison of the strict check with its real rules and texts. Its loot part needs records of a whole visit."""
    copies = [root / "copies" / str(number) for number in (1, 2, 3)]
    failures = [f"The client exited with {code}"] if code else []
    for number, pair in enumerate(zip(copies, copies[1:]), 1):
        failures += [f"Reopen {number}: {problem}" for problem in save_check.check(*pair, reopen_check.SCOPES["full"]["boxes"])]
    return failures, []


class SourceTests(unittest.TestCase):
    def test_it_stays_outside_the_gates(self):
        """No judge or script may depend on the diagnosis, so it can never soften the strict verdict."""
        for path in Path(__file__).parents[1].rglob("*"):
            if path.suffix in (".py", ".sh", ".gradle") and path.name not in (Path(__file__).name, "strict_reconcile.py"):
                self.assertNotIn("strict_reconcile", path.read_text(encoding="utf8"), path.name)
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            self.assertEqual(2, strict_reconcile.main([folder, "--exit", "0"]))
        self.assertIn("RECONCILIATION: INCOMPLETE", out.getvalue())
        self.assertIn("STRICT VERDICT, unchanged: not available", out.getvalue())


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class ReconcileTests(unittest.TestCase):
    def engine(self, pos, burn, coal, *, flat=False, slot=0):
        from nbtlib import Byte, Compound, Double, Int, List, String

        stacks = [Compound({"Slot": Byte(slot), "id": String(strict_reconcile.COAL), "count": Int(coal)})] if coal else []
        items = Compound({"Items": List[Compound](stacks)})
        return self.saves.builder.entity(pos, reopen_check.ENGINE, BurnTime=Double(burn),
                                         **(items if flat else {"Inventory": Compound({**items, "Size": Int(1)})}))

    def build(self, change=lambda parts: None, *, coal=1, flat=False, stairs=None):
        """Three saves and the fuel records. The change is made to the third save only."""
        from nbtlib import Compound

        self.saves = test_reopen_check.SaveTests()
        self.saves.setUp()
        self.addCleanup(self.saves.doCleanups)
        story = visits(coal)
        for number, rows in enumerate(story, 1):
            _, _, burn, held = rows[-1]

            def place(parts):
                for name in ("engine0", "engine1"):
                    del parts[name]
                for pos in accounting.ENGINES:
                    parts[pos] = self.engine(pos, burn, held[strict_reconcile.COAL], flat=flat)
                parts["cargo"] = self.saves.builder.entity(CARGO, "create:depot", HeldItem=Compound(
                    {"Item": self.saves.builder.stack("minecraft:iron_ingot", 3)}))
                if number == 3:
                    change(parts)

            self.saves.copy(number, change=place, stairs=stairs if number == 3 else None)
        (self.saves.root / "logs/latest.log").write_text("\n".join(
            records.ledger.text(number, rows, pos) for number, rows in enumerate(story, 1) for pos in accounting.ENGINES),
            encoding="utf8")
        return self.saves.root

    def judge(self, root, code=0, judge=strict):
        with mock.patch.object(gun_city_check, "judge", judge), redirect_stdout(StringIO()) as out:
            result = strict_reconcile.main([str(root), "--exit", str(code)])
        return result, out.getvalue()

    def test_the_reported_coal_is_reconciled_and_the_strict_failure_stays(self):
        for flat, count in ((False, 2), (True, 4)):  # With Items at the top level, the container check fails as well.
            with self.subTest(flat=flat):
                code, out = self.judge(self.build(flat=flat))
                self.assertEqual(0, code, out)
                for pos in accounting.ENGINES:
                    self.assertIn(f"ENGINE Reopen 2: {reopen_check.ENGINE} at {pos}: 318 + 1600 - 675 burned = 1243, 1 coal used", out)
                    self.assertIn(f"EXPLAINED Reopen 2: {reopen_check.ENGINE} at {pos} lost or altered stored [('minecraft:coal', 1)]", out)
                self.assertEqual(count, out.count("EXPLAINED Reopen 2"))
                self.assertIn("RECONCILIATION: PASS", out)
                self.assertIn(f"STRICT VERDICT, unchanged: NOT PASSED, {count} failures", out)

    def test_anything_else_is_unexplained(self):
        from nbtlib import Compound, Int, String

        first = accounting.ENGINES[0]

        def field(name):
            return lambda parts: parts[name].update({"Extra": Int(1)})

        def burn(parts):
            parts[first] = self.engine(first, 1242.0, 0)

        def fewer(parts):
            parts["cargo"]["HeldItem"]["Item"]["count"] = Int(2)

        def moved(parts):
            parts[first] = self.engine(first, 1243.0, 1, slot=1)

        def named(parts):
            parts[first]["Inventory"]["Items"][0]["components"] = Compound({"minecraft:custom_name": String("x")})

        for name, options, text in (
                ("engine data", {"change": field(first)}, "'Extra added'"),
                ("heat", {"change": burn}, "Fuel verdict:"),
                ("cargo item", {"change": fewer}, "Strict failure without an explanation: Reopen 2: create:depot"),
                ("cargo data that the strict check only prints", {"change": field("cargo")}, "create:depot at (1840, 70, 6890) changed: ['Extra added']"),
                ("coal in another slot", {"change": moved, "coal": 2}, "coal was added or moved"),
                ("coal with other data", {"change": named, "coal": 2}, "other data changed"),
                ("engine gone", {"change": lambda parts: parts.pop(first)}, "missing, new or changed block entities"),
                ("block", {"stairs": {(1830, 70, 6890): "north"}}, "Strict failure without an explanation: Reopen 2: Building")):
            with self.subTest(name):
                code, out = self.judge(self.build(**options))
                self.assertEqual(1, code, out)
                self.assertIn(text, out)
                self.assertIn("RECONCILIATION: FAIL", out)
        code, out = self.judge(self.build(), code=1)
        self.assertEqual(1, code, out)
        self.assertIn("Strict failure without an explanation: The client exited with 1", out)

    def test_both_sides_must_agree_and_evidence_is_needed(self):
        root = self.build()
        code, out = self.judge(root, judge=lambda *_: ([], []))
        self.assertEqual(1, code, out)
        self.assertEqual(2, out.count("UNEXPLAINED The strict check did not report"))
        code, out = self.judge(root, judge=lambda *args: (strict(*args)[0], ["something"]))
        self.assertEqual(2, code, out)
        self.assertIn("INCOMPLETE Strict check incomplete: something", out)
        log = root / "logs/latest.log"
        text = log.read_text(encoding="utf8")
        log.write_text("\n".join(line for line in text.splitlines() if "time=2341" not in line), encoding="utf8")
        self.assertEqual(2, self.judge(root)[0])
        log.write_text(text, encoding="utf8")
        shutil.rmtree(root / "copies/3")
        self.assertEqual(2, self.judge(root)[0])


if __name__ == "__main__":
    unittest.main()
