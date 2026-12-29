"""Offline checks for fuel_ledger.py on invented records and saves. No game file is read.

The cases that the strict checks already cover, such as a plain rollback of BurnTime, appear only once.
"""
from collections import Counter
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import fuel_ledger
import reopen_check
import test_reopen_check

POS = (1835, 69, 6899)
COAL = "minecraft:coal"


def row(when, time, burn, coal=5, **other):
    return when, time, burn, +Counter({COAL: coal, **{f"minecraft:{name}": count for name, count in other.items()}})


# One engine that waits 9 ticks after loading, burns out, lights one coal and burns on, over 397 loaded ticks.
BEFORE = row("saved", 1000, 100.0)
RELIT = [row("loaded", 1200, 100.0), row("sample", 1209, 100.0), row("sample", 1309, 0.0), row("sample", 1310, 1599.0, 4),
         row("held", 1597, 1312.0, 4)]
AFTER = row("saved", 1597, 1312.0, 4)


def text(number, rows, pos=POS):
    return "\n".join(
        f"[Server thread/INFO]: AF_FUEL_LEDGER pass={number} when={when} time={time} pos={','.join(map(str, pos))} "
        f"burn={'absent' if burn is None else burn} items={','.join(f'{name}*{n}' for name, n in items.items()) or 'none'}"
        for when, time, burn, items in rows)


class LedgerTests(unittest.TestCase):
    def visit(self, rows, before=BEFORE, after=AFTER):
        with redirect_stdout(StringIO()):
            return fuel_ledger.visit(before, rows, after)

    def test_ordinary_use_is_exact(self):
        self.assertEqual(([], [], 388, 1), self.visit(RELIT))
        again = [*RELIT[:2], row("unloaded", 1259, 50.0), row("loaded", 5259, 50.0), row("sample", 5309, 0.0),
                 row("sample", 5310, 1600.0, 4), row("held", 5410, 1500.0, 4)]
        for name, rows, after, burned, used in (
                ("unloaded in between, relit in a tick without burning", again, row("saved", 5410, 1500.0, 4), 200, 1),
                ("last piece", [row("loaded", 1200, 100.0, 1), row("sample", 1300, 0.0, 1), row("sample", 1301, 1599.0, 0),
                                row("held", 1400, 1500.0, 0)], row("saved", 1400, 1500.0, 0), 200, 1),
                ("written before the end, then idle", [row("loaded", 1200, 100.0), row("held", 1500, 100.0)],
                 row("saved", 1300, 100.0), 0, 0)):
            with self.subTest(name):
                before = row("saved", 1000, rows[0][2], rows[0][3][COAL])
                self.assertEqual(([], [], burned, used), self.visit(rows, before, after))

    def test_loss_gain_and_rollback_fail(self):
        for name, rows, after, expected in (
                ("coal gone without heat", [*RELIT[:3], row("sample", 1310, 0.0, 4), row("held", 1597, 0.0, 4)],
                 row("saved", 1597, 0.0, 4), "FUEL LOST: 1600 units gone in 1 ticks"),
                ("two coal for one", [*RELIT[:3], row("sample", 1310, 1599.0, 3), row("held", 1597, 1312.0, 3)],
                 row("saved", 1597, 1312.0, 3), "FUEL LOST: 1601 units"),
                ("one unit too many", [*RELIT[:4], row("held", 1597, 1311.0, 4)], row("saved", 1597, 1311.0, 4),
                 "FUEL LOST: 288 units gone in 287 ticks"),
                ("heat without coal", [*RELIT[:3], row("sample", 1310, 1599.0), row("held", 1597, 1312.0)],
                 row("saved", 1597, 1312.0), "IMPOSSIBLE GAIN of 1599 units"),
                ("coal appears", [*RELIT[:4], row("held", 1597, 1312.0)], row("saved", 1597, 1312.0), "IMPOSSIBLE GAIN of items"),
                ("clock", [*RELIT[:3], row("sample", 1308, 0.0), row("held", 1308, 0.0)], row("saved", 1308, 0.0), "TIME WENT BACK"),
                ("closed time burned", [row("loaded", 1200, 0.0), row("held", 1200, 0.0)], row("saved", 1200, 0.0),
                 "tick 1000 to 1200: FUEL LOST from saved to loaded"),
                ("refilled by the reopen", [row("loaded", 1200, 100.0, 6), row("held", 1200, 100.0, 6)],
                 row("saved", 1200, 100.0, 6), "FUEL CAME BACK from saved to loaded"),
                ("lost while unloaded", [*RELIT[:4], row("unloaded", 1310, 1599.0, 4), row("loaded", 1400, 1509.0, 4),
                                         row("held", 1400, 1509.0, 4)], row("saved", 1400, 1509.0, 4),
                 "FUEL LOST from unloaded to loaded"),
                ("old save", RELIT, row("saved", 1250, 59.0), "FUEL CAME BACK from held to saved"),
                ("old items, current heat", RELIT, row("saved", 1597, 1312.0), "FUEL CAME BACK from held to saved"),
                ("lost by the save", RELIT, row("saved", 1597, 1312.0, 3), "FUEL LOST from held to saved"),
                ("same worth, other form", RELIT, (*AFTER[:2], 2912.0, Counter({COAL: 3})), "FUEL CHANGED from held to saved")):
            with self.subTest(name):
                failures, _, _, _ = self.visit(rows, after=after)
                self.assertEqual(1, len(failures), failures)
                self.assertIn(expected, failures[0])

    def test_missing_evidence_is_never_a_pass(self):
        for name, rows, after, expected in (
                ("lighting not seen", [*RELIT[:2], RELIT[4]], AFTER, "the moment was not recorded"),
                # In a long gap a lost coal and a burned one cannot be told apart by their sum alone.
                ("lost or burned", [RELIT[0], row("held", 3000, 100.0, 4)], row("saved", 3000, 100.0, 4), "the moment was not recorded"),
                ("pace", [RELIT[0], *RELIT[2:]], AFTER, "the change of pace was not recorded"),
                ("unknown fuel", [row("loaded", 1200, 100.0, stick=2), row("held", 1201, 199.0, stick=1)],
                 row("saved", 1201, 199.0, stick=1), "no burn time known"),
                ("no start", RELIT[1:], AFTER, "broken order"), ("no end", RELIT[:-1], RELIT[-2], "broken order"),
                ("loaded twice", [RELIT[0], *RELIT], AFTER, "broken order"),
                ("absent value", [*RELIT[:-1], row("held", 1597, None, 4)], AFTER, "BurnTime is absent"),
                ("no records", [], AFTER, "no records"), ("no save", RELIT, None, "not in the save after")):
            with self.subTest(name):
                before = rows[0] if name == "unknown fuel" else BEFORE
                failures, review, _, _ = self.visit(rows, ("saved", 1000, *before[2:]), after)
                self.assertEqual([], failures)
                self.assertEqual(1, len(review), review)
                self.assertIn(expected, review[0])

    def test_real_values_of_run_52212007828_fail(self):
        """The known rollback. Its log also lacks the moment when the engine began to burn."""
        rows = [row("loaded", 633, 656.0), row("sample", 651, 647.0), row("held", 851, 447.0)]
        failures, review, _, _ = self.visit(rows, row("saved", 420, 656.0), row("saved", 658, 641.0))
        self.assertEqual((1, 1), (len(failures), len(review)))
        self.assertIn("FUEL CAME BACK from held to saved", failures[0])
        self.assertIn("burned 9 units in 18 ticks", review[0])

    def test_whole_world_needs_use_and_every_visit(self):
        first = [row("loaded", 900, 200.0), row("held", 1000, 100.0)]
        last = [row("loaded", 1700, 1312.0, 4), row("held", 1800, 1212.0, 4)]
        saves = [{POS: BEFORE}, {POS: AFTER}, {POS: row("saved", 1800, 1212.0, 4)}]
        log = [text(1, first), text(2, RELIT), text(3, last)]

        def check(lines, saves=saves, least=1):
            with redirect_stdout(StringIO()):
                return fuel_ledger.check("\n".join(lines), saves, least)

        self.assertEqual(([], [], 1), check(log))
        for name, result, expected in (("a visit without records", check(log[:2]), "visit 3, no records"),
                                       ("an engine too few", check(log, least=2), "expected at least 2"),
                                       ("a save without the engine", check(log, [saves[0], {}, saves[2]]), "visit 2, not in the save after")):
            with self.subTest(name):
                self.assertEqual([], result[0])
                self.assertIn(expected, " ".join(result[1]))
        idle = [[row("loaded", time, 100.0), row("held", time + 50, 100.0)] for time in (900, 1200, 1500)]
        failures, review, _ = check([text(n, rows) for n, rows in enumerate(idle, 1)], [{POS: BEFORE}] * 3)
        self.assertEqual(([], [f"Engine {POS}: no fuel use was proven"]), (failures, review))

    def test_no_other_check_depends_on_it(self):
        """A pass here must not soften a strict check. Only the separate fuel and reconciled verdicts may use it."""
        for path in Path(__file__).parents[1].rglob("*"):
            if path.suffix in (".py", ".sh", ".gradle") and path.name not in (
                    Path(__file__).name, "fuel_ledger.py", "fuel_accounting_check.py", "test_fuel_accounting_check.py",
                    "reconciled_check.py"):
                self.assertNotIn("fuel_ledger", path.read_text(encoding="utf8"), path.name)
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()):
            self.assertEqual(2, fuel_ledger.main([folder]))

    @unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
    def test_items_and_heat_are_read_from_a_save(self):
        from nbtlib import Compound, Double, List
        import test_world_checks

        with TemporaryDirectory() as folder:
            builder = test_world_checks.WorldCheckTests()
            builder.root = Path(folder)
            engines = [builder.entity(pos, reopen_check.ENGINE, BurnTime=Double(700), Inventory=Compound(
                {"Items": List[Compound]([builder.stack(COAL, 6)])})) for pos in test_reopen_check.ENGINES]
            found = fuel_ledger.saved(builder.world("copies/1", engines))
        self.assertEqual({pos: ("saved", 1000, 700.0, Counter({COAL: 6})) for pos in test_reopen_check.ENGINES}, found)


if __name__ == "__main__":
    unittest.main()
