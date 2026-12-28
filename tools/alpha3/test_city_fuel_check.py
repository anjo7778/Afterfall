"""Offline checks for city_fuel_check.py on invented logs and engine values. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import city_fuel_check
import engine_fix_check

REPO = Path(__file__).resolve().parents[2]
ENGINES = ((1830, 68, 6884), (1832, 68, 6884))
MARK = "AF_ENGINE_SAVE marked dimension=minecraft:overworld chunk=114,430 engines=2"
# Start and end of each visit as game time and BurnTime.
VISITS = {1: ((100, 700.0), (320, 480.0)), 2: ((321, 480.0), (541, 260.0)), 3: ((542, 260.0), (762, 40.0))}


def visit(number, marks=(MARK,)):
    (start, full), (end, left) = VISITS[number]
    lines = [engine_fix_check.ACTIVE]

    def add(kind, when, time, burn, extra=""):
        lines.extend(f"AF_ZCT_SAVE {kind} pass={number} when={when} time={time} pos={x},{y},{z} burn={burn}{extra}"
                     for x, y, z in ENGINES)

    add("fuel", "loaded", start, full)
    add("fuel", "ready", start + 20, full - 20)
    add("fuel", "held", end, left)
    add("state", "stopping", end, left, " unsaved=false")
    add("state", "unloading", end, left, " unsaved=false")
    lines += marks
    add("state", "written", end, left, " unsaved=false")
    return [*lines, f"AF_ZCT_SAVE copied pass={number}"]


class CityFuelTests(unittest.TestCase):
    def judge(self, log=None, saves=None, copies=3):
        log = log or [line for number in VISITS for line in visit(number)]
        saves = saves or [dict.fromkeys(ENGINES, end) for _, end in VISITS.values()]
        with TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "logs").mkdir()
            (root / "logs/latest.log").write_text("\n".join(log), encoding="utf8")
            for number in range(1, copies + 1):
                (root / "copies" / str(number)).mkdir(parents=True)
                (root / "copies" / str(number) / "level.dat").touch()
            with patch("reopen_check.engines", side_effect=saves), redirect_stdout(StringIO()) as out:
                code = city_fuel_check.main([str(root)])
        return code, out.getvalue()

    def test_continuous_fuel_with_the_fix_passes(self):
        code, out = self.judge()
        self.assertEqual(0, code, out)
        self.assertIn("PASS fuel continuity", out)

    def test_wrong_or_unproven_fuel_is_never_a_pass(self):
        log = [line for number in VISITS for line in visit(number)]
        old = [dict.fromkeys(ENGINES, end) for _, end in VISITS.values()]
        for name, changed, saves, copies, text in (
                ("rollback in the second save", log, [old[0], dict.fromkeys(ENGINES, (330, 471.0)), old[2]], 3,
                 "FAIL Fuel: Visit 2: engine at (1830, 68, 6884) ended with BurnTime 260.0 at 541, but the save holds 471.0"),
                ("rollback in the last save", log, [*old[:2], dict.fromkeys(ENGINES, (550, 252.0))], 3,
                 "FAIL Fuel: Visit 3: engine at (1830, 68, 6884) ended with BurnTime 40.0 at 762, but the save holds 252.0"),
                ("reset by the reopen", [line.replace("when=loaded time=542 pos=1830,68,6884 burn=260.0",
                                                      "when=loaded time=542 pos=1830,68,6884 burn=700.0") for line in log], old, 3,
                 "Reopen 2: engine at (1830, 68, 6884) was saved with BurnTime 260.0 but loaded with 700.0"),
                ("no final live value", [line for line in log if "state pass=2" not in line], old, 3,
                 "INCOMPLETE Fuel: Visit 2: no final live value"),
                ("no value after loading", [line for line in log if "pass=3 when=loaded" not in line], old, 3,
                 "INCOMPLETE Fuel: Reopen 2: incomplete fuel record"),
                ("one engine only", log, [{ENGINES[0]: save[ENGINES[0]]} for save in old], 3, "expected at least 2"),
                ("a save is missing", log, old, 2, "one of the three saves is missing")):
            with self.subTest(name):
                code, out = self.judge(changed, saves, copies)
                self.assertEqual(3, code, out)
                self.assertIn(text, out)
                self.assertNotIn("PASS", out)

    def test_missing_or_wrong_action_of_the_fix_is_told_apart(self):
        for name, marks, text in (("not needed", (), "INCOMPLETE Fuel fix: Visit 3: no chunk was marked"),
                                  ("wrong chunk", (MARK, MARK.replace("114,430", "115,430")),
                                   "FAIL Fuel fix: Visit 3: marked chunks without a known engine")):
            with self.subTest(name):
                code, out = self.judge([*visit(1), *visit(2), *visit(3, marks)])
                self.assertEqual(4, code, out)
                self.assertIn(text, out)
                self.assertNotIn("PASS", out)

    def test_fixture_reads_only_and_keeps_every_city_state_rule(self):
        source = (REPO / "src/cityfuel/java/dev/afterfall/CityFuelWatch.java").read_text(encoding="utf8")
        visits = (REPO / "src/citystate/java/dev/afterfall/CityStateCheck.java").read_text(encoding="utf8")
        reopen = (REPO / "src/reopen/java/dev/afterfall/ReopenCheck.java").read_text(encoding="utf8")
        for text in ("CENTER = new ChunkPos(114, 432);", "RADIUS = 4;"):  # The same chunks as the visits.
            self.assertIn(text, source)
            self.assertIn(text, visits)
        for text in ('"AF_ZCT_SAVE fuel pass={} when={} time={} pos={},{},{} burn={}"',
                     '"AF_ZCT_SAVE state pass={} when={} time={} pos={},{},{} burn={} unsaved={}"'):
            self.assertIn(text, source)
            self.assertIn(text, reopen)
        for text in ("setUnsaved", "setChanged", "blockEntityChanged", "loadWithComponents", "setBlock", "saveEverything",
                     "RegionTicket", "getChunkAt"):
            self.assertNotIn(text, source)

        script = (REPO / "tools/alpha3-state-fuel-check.sh").read_text(encoding="utf8")
        for text in ("github-hosted", "-I tools/alpha3-state.init.gradle -I tools/alpha3-state-fuel.init.gradle",
                     "--simulated", 'state_check.py "$root" --exit "$client"', 'city_fuel_check.py "$root"',
                     'if [[ $state != 0 ]]; then exit "$state"; fi'):
            self.assertIn(text, script)
        setup = (REPO / "tools/alpha3-state-fuel.init.gradle").read_text(encoding="utf8")
        for text in ("src/enginefuel/java", "src/cityfuel/java"):
            self.assertIn(text, setup)
            for name in ("build.gradle", "tools/alpha3-state.init.gradle", "tools/alpha3-state-check.sh"):
                self.assertNotIn(text, (REPO / name).read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
