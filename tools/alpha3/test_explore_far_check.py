"""Offline checks for explore_far_check.py, on the synthetic saves of the exploration tests. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
import unittest
from unittest import mock

import explore_check
import explore_far_check
import gun_restart_check
import test_explore_check as first

REPO = Path(__file__).resolve().parents[2]
FAR = explore_far_check.FAR
LAND = {"EAST": ((8, 0), (26, 0)), "WEST": ((-10, 0), (-28, 0))}  # One chunk for each stop, seen from chunk -1.
THIRD = [first.stop(3, -9, 18, 0), first.stop(3, -FAR), first.stop(3, 9, 18), first.stop(3, 0, 81)]


def distances(east):
    """How far each site chunk is from a player at this stop."""
    x, z = explore_check.CENTER
    return [max(abs(a - x - east), abs(b - z)) for a, b in explore_check.area(0)]


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class ExploreFarTest(unittest.TestCase):
    def judge(self, second):
        builder = first.ExploreTest()
        self.addCleanup(builder.doCleanups)
        with mock.patch.multiple(first, **LAND):
            builder.build(stops={2: second, 3: THIRD})
        with redirect_stdout(StringIO()) as out, mock.patch.multiple(explore_check, **first.SMALL):
            code = explore_far_check.main(["judge", str(builder.root), "--exits", "0", "0", "0"])
        return code, out.getvalue()

    def test_real_unloading_passes_but_is_no_release(self):
        state = "AF_ZCT_PROGRESS pass=2 east=27 land=81 site=0 held=0 unloaded=81 entities=0 spare=190/200 mean_ms=20"
        code, text = self.judge([first.stop(2, 9, 18, 0), state, first.stop(2, FAR), first.stop(2, 0, 81)])
        self.assertEqual(0, code, text)
        for part in ("EXPLORATION: PASSED", "RELEASE: BLOCKED", "Process 2, 1 progress lines, last: " + state):
            self.assertIn(part, text)

    def test_failed_run_and_partial_unloading_stay_failures(self):
        start, end = first.stop(2, 9, 18, 0), first.stop(2, 0, 81)
        for rows in ([start], [start, first.stop(2, 18), end], [start, first.stop(2, FAR, 0, 45), end], [start, first.stop(2, FAR, 9), end]):
            with self.subTest(rows):
                code, text = self.judge(rows)
                self.assertEqual(1, code, text)
                self.assertIn("FAIL Process 2: no proof of the stops (9, 27, 0)", text)


class ExploreFarFilesTest(unittest.TestCase):
    def test_distances_explain_the_failed_run(self):
        kept, readable = explore_far_check.KEPT, explore_far_check.VIEW + 2
        # Recorded at stop 9: 18 site chunks readable, none unloaded.
        self.assertEqual((18, 0), (sum(d <= readable for d in distances(9)), sum(d > kept for d in distances(9))))
        self.assertEqual(36, sum(d <= kept for d in distances(18)))  # These could never unload.
        for east in (FAR, -FAR):
            self.assertGreater(min(distances(east)), kept)

    def test_fixture_changes_only_the_stops_and_adds_records(self):
        frozen = (REPO / gun_restart_check.FROZEN).read_text(encoding="utf8")
        before, after = explore_check.derive(frozen), explore_far_check.derive(frozen)
        self.assertEqual(2, len(set(before.splitlines()) - set(after.splitlines())))
        for pair in ("{}", "()"):
            self.assertEqual(after.count(pair[0]), after.count(pair[1]))
        for text in ("FAR = 27;", "TRIPS = {{}, {9, 27, 0}, {-9, -27, 9, 0}};", "LIMIT = 1_200_000_000_000L;", "requireFar(level);",
                     "|| Math.abs(TRIPS[pass - 1][stop]) == FAR && !gone(level)) return false;",
                     ".allMatch(pos -> UNLOADED.contains(pos) && !level.areEntitiesLoaded(pos.toLong()));"):
            self.assertEqual(1, after.count(text), text)
        for text in ("RegionTicket", "TicketType", "setChunkForced", "setTickRate", "requestGameToSprint", "setBlock", "setItem"):
            self.assertNotIn(text, after)

    def test_run_is_the_first_one_with_another_judge(self):
        old, new = ((REPO / f"tools/{name}").read_text(encoding="utf8") for name in ("alpha3-explore.sh", "alpha3-explore-far.sh"))
        rows = [[row for row in text.splitlines() if not row.startswith("#")] for text in (
            old.replace("explore_check.py", "explore_far_check.py").replace("out=build/alpha3-explore", "out=build/alpha3-explore-far")
            .replace("(SAVE|GUNS|TRIP)", "(SAVE|GUNS|TRIP|PROGRESS)"), new)]
        self.assertEqual(*rows)


if __name__ == "__main__":
    unittest.main()
