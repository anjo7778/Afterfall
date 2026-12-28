"""Offline checks for the mandatory fuel verdict on invented records. No game file is read."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import candidate_jar
import fuel_accounting_check as accounting
import test_fuel_ledger as ledger
from test_fuel_ledger import row

FIRST = [row("loaded", 900, 200.0), row("held", 1000, 100.0)]
LAST = [row("loaded", 1700, 1312.0, 4), row("held", 1800, 1212.0, 4)]
VISITS = [FIRST, ledger.RELIT, LAST]
# Burns in every visit, but never needs another coal.
STEADY = [[row("loaded", 900, 1000.0), row("held", 1000, 900.0)], [row("loaded", 1200, 900.0), row("held", 1300, 800.0)],
          [row("loaded", 1700, 800.0), row("held", 1800, 700.0)]]


def relit(burn, coal):
    """The second visit with another result of the tick in which the engine lights its next coal."""
    return [*ledger.RELIT[:3], row("sample", 1310, burn, coal), row("held", 1597, burn - 287, coal)]


def world(first=VISITS, second=VISITS):
    """The log and the three saves of both engines, each save exactly as the visit ended."""
    engines = dict(zip(accounting.ENGINES, (first, second)))
    log = "\n".join(ledger.text(number, visits[number - 1], pos) for number in (1, 2, 3) for pos, visits in engines.items())
    return log, [{pos: ("saved", *visits[number][-1][1:]) for pos, visits in engines.items()} for number in range(3)]


class AccountingTests(unittest.TestCase):
    def run_check(self, log, saves, game=3):
        with patch.object(accounting, "evidence", return_value=(log, saves)), redirect_stdout(StringIO()) as out:
            code = accounting.main(["unused", "--game-exit", str(game)])
        return code, out.getvalue()

    def test_exact_conversion_in_both_engines_passes_beside_the_strict_failure(self):
        code, out = self.run_check(*world())
        self.assertEqual(3, code, out)
        for pos in accounting.ENGINES:
            self.assertIn(f"CONVERSION engine {pos}, visit 2, tick 1310: {{'minecraft:coal': 1}} gave 1599 units more, exact", out)
            self.assertIn(f"REOPEN 1 engine {pos}: 1 items less in the save, 1 exact conversions", out)
        self.assertIn("FUEL VERDICT: PASS", out)
        self.assertIn("GAME SCRIPT exit 3: NOT PASSED", out)
        self.assertEqual(0, self.run_check(*world(), game=0)[0])

    def test_one_engine_cannot_stand_for_the_other(self):
        for name, engines in (("first", (STEADY, VISITS)), ("second", (VISITS, STEADY))):
            with self.subTest(name):
                code, out = self.run_check(*world(*engines))
                self.assertEqual(accounting.MISSING, code, out)
                self.assertEqual(1, out.count("no exact conversion of an item was recorded"))
        log, saves = world()
        lines = [line for line in log.splitlines() if "6907" not in line]
        self.assertEqual(accounting.MISSING, self.run_check("\n".join(lines), saves)[0])

    def test_every_discrepancy_fails(self):
        def after(visit):
            """The last visit goes on exactly where the changed one ended."""
            burn, coal = visit[-1][2], visit[-1][3][ledger.COAL]
            return [FIRST, visit, [row("loaded", 1700, burn, coal), row("held", 1800, burn - 100, coal)]]

        for name, burn, coal in (("heat too small", 1598.0, 4), ("heat too large", 1601.0, 4), ("two coal for one", 1599.0, 3),
                                 ("heat without coal", 1599.0, 5)):
            with self.subTest(name):
                code, out = self.run_check(*world(second=after(relit(burn, coal))))
                self.assertEqual(accounting.FAILED, code, out)
                self.assertIn("FUEL VERDICT: FAIL", out)
        log, saves = world()
        pos = accounting.ENGINES[0]
        saves[1][pos] = row("saved", 1597, 1312.0, 3)
        code, out = self.run_check(log, saves)
        self.assertEqual(accounting.FAILED, code, out)
        self.assertIn("2 items less in the save, 1 exact conversions", out)

    def test_unseen_use_is_incomplete(self):
        jump = [*ledger.RELIT[:2], ledger.RELIT[4]]
        code, out = self.run_check(*world(second=[FIRST, jump, LAST]))
        self.assertEqual(accounting.MISSING, code, out)
        self.assertIn("NOT EXACT", out)

    def test_a_log_without_saves_never_passes_but_can_fail(self):
        for name, visits, code, text in (("good", VISITS, 2, "saves were not compared"),
                                         ("refilled", [*VISITS[:2], [row("loaded", 1700, 1312.0), row("held", 1800, 1212.0)]], 1, "FUEL CAME BACK")):
            with self.subTest(name), TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
                path = Path(folder) / "game.log"
                path.write_text(world(visits)[0], encoding="utf8")
                self.assertEqual(code, accounting.main(["--log", str(path)]), out.getvalue())
                self.assertIn(text, out.getvalue())
                self.assertNotIn("VERDICT: PASS", out.getvalue())

    def test_verdict_is_mandatory_and_hides_nothing(self):
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            codes = [accounting.main([folder, "--game-exit", str(game)]) for game in (0, 3, 1, 2, 6)]
        self.assertEqual([9, 9, 1, 2, 6], codes)
        self.assertEqual(5, out.getvalue().count("FUEL VERDICT: INCOMPLETE"))
        script = (candidate_jar.REPO / "tools/alpha3-fuel-accounting.sh").read_text(encoding="utf8")
        for text in ("!= github-hosted", "set -eu -o pipefail", 'bash "$script" || game=$?', '--game-exit "$game"'):
            self.assertIn(text, script)
        self.assertNotIn("|| true", script)
        for name in ("gun_city_check.py", "loot_persist_check.py", "save_check.py", "reopen_check.py", "../alpha3-safe-travel.sh"):
            self.assertNotIn("fuel_accounting", (candidate_jar.REPO / "tools/alpha3" / name).read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
