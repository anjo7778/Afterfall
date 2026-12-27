"""Offline checks for judging one visit. Logs are made up, and world and settings checks are replaced."""
from contextlib import redirect_stderr, redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import arrival_pair
import arrival_visit
from test_arrival_render import client_log

LOADS = {"visit": 46.5, "initial": 60.0, "preparation": 30.0, "startup": 5.0}
HOLD = "\nARRIVAL hold settled=1 inputs=0 movedTicks=0 firstMoveMs=-1 driftMm=0 turnDeg=0"
SERVER = "ARRIVAL server loadsBefore=81 newBefore=0 loadsDuring=88 newDuring=0"
FULL = {(x, z): "minecraft:full" for x in range(107, 122) for z in range(425, 440)}


class VisitTests(unittest.TestCase):
    def run_visit(self, *, client=client_log() + HOLD, server=SERVER, loads=LOADS, after=FULL, extra=()):
        with TemporaryDirectory() as folder:
            root, reference = Path(folder) / "run", Path(folder) / "start"
            for path in (root / "world", reference):
                path.mkdir(parents=True)
                (path / "level.dat").write_bytes(b"")
            for path, text in ((root, server), (Path(folder) / "runClient", client)):
                (path / "logs").mkdir(parents=True)
                (path / "logs/latest.log").write_text(text, encoding="utf8")
            settings = {"side_effect": loads} if isinstance(loads, Exception) else {"return_value": ({}, loads)}
            out = StringIO()
            with (patch.object(arrival_visit, "read_run", **settings), patch.object(arrival_visit, "verify_links"),
                  patch.object(arrival_visit, "statuses", side_effect=lambda p: FULL if p == reference else after),
                  redirect_stdout(out)):
                code = arrival_visit.main([str(reference), str(root), *extra])
            return code, out.getvalue()

    def test_good_visit_is_not_a_comparison(self):
        code, out = self.run_visit()
        self.assertEqual(0, code, out)
        self.assertIn("PASS this visit alone. No comparison was made", out)
        self.assertIn("startup load from 0.0% to 13.0%", out)
        self.assertIn("initial load from 52.0% to 65.0%", out)
        self.assertIn("visit load from 38.5% to 54.5%", out)

    def test_each_problem_is_named(self):
        good = client_log() + HOLD
        cases = (({"client": good.replace(" pitch=29", " pitch=0")}, "camera and frame trace"),
                 ({"client": good.replace("gapUs=61000", "gapUs=49000")}, "camera and frame trace"),
                 ({"extra": ["--sky"]}, "camera and frame trace"),
                 ({"client": good.replace("movedTicks=0", "movedTicks=3")}, "spectator hold"),
                 ({"client": client_log()}, "spectator hold"),
                 ({"server": SERVER.replace("newDuring=0", "newDuring=1")}, "chunk status"),
                 ({"after": {**FULL, (107, 425): "minecraft:biomes"}}, "chunk status"),
                 ({"loads": {**LOADS, "initial": 65.1}}, "CPU load"),
                 ({"loads": {"visit": 40, "initial": 40}}, "CPU load"))
        for options, name in cases:
            with self.subTest(options=str(options)[-60:]):
                code, out = self.run_visit(**options)
                self.assertEqual(1, code)
                self.assertEqual([name], [line[5:].split(":")[0] for line in out.splitlines() if line.startswith("FAIL")])
                self.assertNotIn("PASS this visit", out)

    def test_one_failure_does_not_hide_another(self):
        _, out = self.run_visit(loads=ValueError("Missing server traffic"), client=client_log(),
                                server="")
        for text in ("frame windows and samples: ValueError: Missing server traffic", "CPU load: ValueError: Missing",
                     "FAIL chunk status", "FAIL spectator hold"):
            self.assertIn(text, out)
        self.assertNotIn("FAIL camera", out)

    def test_load_rules_agree_with_the_pair_check(self):
        """The printed limits must be the ones match() accepts, so they cannot drift apart."""
        def matches(value):
            try:
                arrival_pair.match(({}, LOADS), ({}, {**LOADS, "visit": value}))
            except ValueError:
                return False
            return True

        self.assertEqual([False, True, True, False], [matches(v) for v in (38.4, 38.5, 54.5, 54.6)])
        busy = {key: arrival_visit.CAP + 0.1 for key in LOADS}
        with self.assertRaises(ValueError):
            arrival_pair.match(({}, busy), ({}, busy))
        limit = {key: arrival_visit.CAP for key in LOADS}
        arrival_pair.match(({}, limit), ({}, limit))

    def test_near_miss_stays_rejected(self):
        """Rounded loads of run 20261226-190221. Both visits were quiet, but 8.3 points apart."""
        vehicle = {"visit": 26.1, "initial": 27.5, "preparation": 41.0, "startup": 23.8}
        sky = {"visit": 17.8, "initial": 23.4, "preparation": 28.8, "startup": 18.3}
        with self.assertRaisesRegex(ValueError, "Unmatched visit CPU load"):
            arrival_pair.match(("same", vehicle), ("same", sky))
        # Only the whole visit failed. Preparation is capped, not matched.
        arrival_pair.match(("same", {**vehicle, "visit": 25.8}), ("same", sky))

    def test_accepted_pair_stays_accepted(self):
        """Rounded loads of run 20261226-201255. Only preparation is more than 8 points apart, and it is not matched."""
        vehicle = {"visit": 23.3, "initial": 25.9, "preparation": 25.5, "startup": 21.9}
        sky = {"visit": 19.2, "initial": 26.6, "preparation": 36.8, "startup": 19.3}
        arrival_pair.match(("same", vehicle), ("same", sky))
        with self.assertRaisesRegex(ValueError, "Unmatched startup CPU load"):
            arrival_pair.match(("same", {**vehicle, "startup": 27.4}), ("same", sky))

    def test_missing_world_is_refused(self):
        with TemporaryDirectory() as folder, redirect_stderr(StringIO()), self.assertRaises(SystemExit):
            arrival_visit.main([folder, folder])


if __name__ == "__main__":
    unittest.main()
