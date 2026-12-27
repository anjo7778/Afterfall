"""Offline checks for matching garbage collection pauses to slow frames. Log lines are made up."""
from contextlib import redirect_stdout
from datetime import datetime, timedelta
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from arrival_gc import pauses, report, slow_frames

START = datetime(2026, 12, 26, 16, 30, 0)


def game(seconds, text):
    return f"[{START + timedelta(seconds=seconds):%d%b%Y %H:%M:%S}.000] [Render thread/INFO] [x/]: {text}"


def gc(end_ms, length, name="Pause Young (Normal) (G1 Evacuation Pause) 900M->400M(1200M)"):
    """One line in the format of -Xlog:gc:file=...:time,uptime, written when the pause ends."""
    time = (START + timedelta(milliseconds=end_ms)).astimezone()
    return f"[{time:%Y-%m-%dT%H:%M:%S}.{time.microsecond // 1000:03}{time:%z}][31.250s] GC(7) {name} {length}ms"


def detail(frame, start_ms, gap_ms, pre_ms, cpu_us=5000):
    return game(46, f"DETAIL frame={frame} startUs={start_ms * 1000} gapUs={gap_ms * 1000} loads=0 cpuUs={cpu_us} "
                    f"tickUs=0 pre={pre_ms * 1000} sky=-1 end=-1")


LOG = "\n".join([game(0, "ARRIVAL start skyControl=false"), game(45, "ARRIVAL window=3 spectator=true"),
                 detail(1, 0, 40, 5), detail(174, 6000, 600, 500, -1), detail(200, 9000, 100, 10)])


class GcTests(unittest.TestCase):
    def test_pause_lines(self):
        found = pauses("\n".join([gc(6400, "300.500"), gc(7000, "20.0", "Concurrent Mark Cycle"),
                                  gc(8000, "2.0", "Pause Remark 500M->500M(1200M)"), "[31.2s] Using G1"]))
        self.assertEqual(2, len(found))
        begin, end, name = found[0]
        self.assertAlmostEqual(0.3005, end - begin, places=5)
        self.assertAlmostEqual((START + timedelta(milliseconds=6400)).timestamp(), end, places=3)
        self.assertTrue(name.startswith("Pause Young"))
        for text in ("", "Using G1", gc(1, "5.0", "Concurrent Mark Cycle")):
            with self.assertRaises(ValueError):
                pauses(text)

    def test_overlap_with_frames(self):
        # The first pause runs from 6300 to 6700 ms, across the start of rendering and the end of frame 174.
        rows = slow_frames(LOG, pauses("\n".join([gc(6700, "400.0"), gc(9500, "50.0")])))
        self.assertEqual([174, 200, 1], [row["frame"] for row in rows])
        self.assertAlmostEqual(300, rows[0]["gc"], places=2)
        self.assertAlmostEqual(200, rows[0]["gc_before"], places=2)
        self.assertIsNone(rows[0]["cpu"])
        self.assertEqual([0, 0], [row["gc"] for row in rows[1:]])
        with self.assertRaises(ValueError):
            slow_frames(LOG.split("\n")[0], pauses(gc(1, "5.0")))

    def test_every_slow_frame_is_listed(self):
        """Run 20261226-205843 had six frames over 50 ms per visit, one more than the default count."""
        found = pauses(gc(1, "5.0"))
        slow = [detail(frame, 1000 * frame, 50 + frame, 5) for frame in range(1, 8)]
        log = "\n".join([LOG.split("\n")[0], *slow, detail(9, 9000, 50, 5)])
        self.assertEqual([7, 6, 5, 4, 3, 2, 1], [row["frame"] for row in slow_frames(log, found)])
        quiet = "\n".join([LOG.split("\n")[0], *(detail(frame, 1000 * frame, 30 + frame, 5) for frame in range(1, 8))])
        self.assertEqual([7, 6, 5, 4, 3], [row["frame"] for row in slow_frames(quiet, found)])

    def test_report(self):
        with TemporaryDirectory() as folder:
            client = Path(folder) / "runClient"
            (client / "logs").mkdir(parents=True)
            (client / "logs/latest.log").write_text(LOG, encoding="utf8")
            (client / "perf-gc.log").write_text("\n".join([gc(-5000, "80.0"), gc(6700, "400.0")]), encoding="utf8")
            out = StringIO()
            with redirect_stdout(out):
                report(Path(folder) / "run")
        self.assertIn("during the visit: 1, 400.0 ms in total, longest 400.0 ms", out.getvalue())
        self.assertIn("Frame 174  600.0 ms, 500.0 ms before rendering  GC 300.0 ms, 200.0 ms before rendering  "
                      "render thread CPU unknown", out.getvalue())


if __name__ == "__main__":
    unittest.main()
