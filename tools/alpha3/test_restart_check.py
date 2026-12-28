"""Offline checks for restart_check.py. The saves and logs are synthetic and no game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import restart_check
import test_engine_fix_check as fix_lines
import test_reopen_check as base


def half(number, burn=900.0, started=None):
    """The log of one process, with the engine values of a world that stands still."""
    states = [f"[Server thread/INFO]: AF_ZCT_SAVE state pass={number} when={{}} time=1000 "
              f"pos={','.join(map(str, pos))} burn={burn} unsaved=false" for pos in base.ENGINES]
    return "\n".join([
        base.START, f"[Render thread/INFO]: AF_ZCT_SAVE process part={number} pid=7 started={started or 1000 * number}",
        f"[Server thread/INFO]: {fix_lines.engine_fix_check.ACTIVE}",
        *(line for pos in base.ENGINES
          for line in base.fuel(number, (1000, burn), (1010, burn), (1210, burn), pos=pos)),
        f"[Server thread/INFO]: AF_ZCT_SAVE ready pass={number} chunks=81",
        *(state.format("unloading") for state in states), fix_lines.MARK, *(state.format("written") for state in states),
        f"[Render thread/INFO]: AF_ZCT_SAVE copied pass={number}",
        f"[Render thread/INFO]: AF_ZCT_SAVE DONE part={number}"])


class ProcessTests(unittest.TestCase):
    def check(self, *logs):
        with redirect_stdout(StringIO()):
            return restart_check.check_processes(logs)

    def test_two_later_processes_are_required(self):
        self.assertEqual([], self.check(half(1), half(2)))
        self.assertIn("later process", self.check(half(1), half(2, started=1000))[0])
        for logs in ((half(1), ""), (half(1), half(1)), (half(1) + "\n" + half(2), "")):
            self.assertIn("one process for each half", self.check(*logs)[0])

    def test_game_fixture_agrees(self):
        source = base.SOURCE.read_text(encoding="utf8")
        for text in ('"AF_ZCT_SAVE process part={} pid={} started={}"', '"AF_ZCT_SAVE DONE part={}"',
                     'Integer.getInteger("afterfall.restartPart", 0)', "LAST = PART == 0 ? VISITS : PART;"):
            self.assertIn(text, source)
        repo = base.SOURCE.parents[5]
        self.assertIn("systemProperty 'afterfall.restartPart', restartPart",
                      (repo / "tools/alpha3-reopen.gradle").read_text(encoding="utf8"))
        script = (repo / "tools/alpha3-restart-check.sh").read_text(encoding="utf8")
        for text in ("github-hosted", "-Palpha3EngineFuelFix", "alpha3RestartPart=$part", "restart_check.py"):
            self.assertIn(text, script)


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class RestartTests(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        import test_world_checks

        self.saves = base.SaveTests()
        self.saves.root = self.root
        self.saves.builder = test_world_checks.WorldCheckTests()
        self.saves.builder.root = self.root
        (self.root / "logs").mkdir()
        for number in (1, 2):
            (self.root / f"logs/part{number}.log").write_text(half(number), encoding="utf8")

    def judge(self, *codes):
        out = StringIO()
        with redirect_stdout(out):
            code = restart_check.main([str(self.root), "--exits", *map(str, codes or (0, 0))])
        return code, out.getvalue()

    def test_unchanged_world_passes(self):
        self.saves.copy(1)
        self.saves.repeat(1, 2)
        code, out = self.judge()
        self.assertEqual(0, code, out)
        for text in ("Glue entities 1 to 1", "Vehicle parts with their items after the restart", "PASS one hosted"):
            self.assertIn(text, out)

    def test_each_loss_fails(self):
        def no_cartridge(parts):
            del parts["depot0"]["HeldItem"]

        def no_plate(parts):
            parts.pop("plate3")

        for name, options, texts in (
                ("cargo", {"change": no_cartridge}, ("FAIL Cargo: create:depot at (1800, 68, 6870) lost",
                                                     "FAIL Cargo: Vehicle parts after the restart")),
                ("part", {"change": no_plate}, ("FAIL Cargo: create:copycat at (1795, 67, 6860) missing",)),
                ("glue", {"glue": ()}, ("FAIL Save: Reopen 1: 1 glue entities lost",)),
                ("fuel", {"burn": 1000}, ("FAIL Fuel continuity: Visit 2",))):
            with self.subTest(name):
                self.setUp()
                self.saves.copy(1)
                self.saves.copy(2, **options)
                code, out = self.judge()
                self.assertEqual(1, code, out)
                for text in texts:
                    self.assertIn(text, out)

    def test_reset_by_the_restart_fails(self):
        """The second process loads another value than the first one saved."""
        self.saves.copy(1)
        self.saves.copy(2, burn=1600)
        (self.root / "logs/part2.log").write_text(half(2, burn=1600.0), encoding="utf8")
        code, out = self.judge()
        self.assertEqual(1, code)
        self.assertIn("was saved with BurnTime 900.0 but loaded with 1600.0", out)

    def test_unfinished_restart_fails(self):
        self.saves.copy(1)
        (self.root / "logs/part2.log").unlink()
        code, out = self.judge(0, 1)
        self.assertEqual(1, code)
        self.assertIn("FAIL Process 2: The client exited with 1", out)
        self.assertIn("nothing was compared", out)


if __name__ == "__main__":
    unittest.main()
