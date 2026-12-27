"""Early-exit fixtures. The REAL lines are from the 105604 client log, the others follow the lab sources."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from test_arrival_report import CALLBACKS, REAL_FAILED, REAL_FIRST, ROLLBACK
import visit_watch
from visit_watch import Visit, replay, watch

BOOT = "[26Dec2026 11:56:00.000] [main/INFO] [Launcher/]: starting"
REGISTER = ("[26Dec2026 11:56:14.900] [main/ERROR] [GameData/]: "
            "Failed to register some entries, see suppressed exceptions for details")
UNBOUND = "[26Dec2026 11:56:20.000] [Render thread/ERROR] [Minecraft/]: unbound value neoforge:swim_speed"
START = "[26Dec2026 11:57:00.000] [Render thread/INFO] [ArrivalFrames/]: ARRIVAL start skyControl=true"
STOP = "[26Dec2026 11:57:46.000] [Render thread/INFO] [Minecraft/]: Stopping!"
WINDOWS = [f"[26Dec2026 11:57:{15 * i:02}.500] [Render thread/INFO] [ArrivalFrames/]: ARRIVAL window={i} spectator=true"
           for i in (1, 2, 3)]
GOOD = [BOOT, START, *WINDOWS, STOP]
FAILED = [BOOT, CALLBACKS, REGISTER, ROLLBACK, UNBOUND]


def text(lines):
    return "\n".join(lines) + "\n"


class VisitWatchTests(unittest.TestCase):
    def test_registration_rollback_is_known_at_once(self):
        (result, reason), line, later = replay(text(FAILED), 1)
        self.assertEqual(("registration", REGISTER, 2), (result, line, len(later)))
        self.assertIn("before the visit started", reason)
        self.assertIn("First error: " + CALLBACKS, reason)
        # The rollback line is enough by itself, and an exit code of 0 cannot hide it.
        self.assertEqual("registration", replay(text([BOOT, ROLLBACK, *GOOD]), 0)[0][0])

    def test_real_failure(self):
        """Regression for build/replay-20261226-152846.txt. The stack trace follows the deciding line."""
        trace = ["java.lang.RuntimeException", "\tat net.neoforged.neoforge.registries.GameData.postRegisterEvents"]
        visit = Visit()
        visit.feed(text([BOOT, REAL_FIRST]))
        self.assertIsNone(visit.verdict())
        (result, reason), line, later = replay(text([BOOT, REAL_FIRST, REAL_FAILED, *trace, ROLLBACK]), 1)
        self.assertEqual(("registration", REAL_FAILED, 3), (result, line, len(later)))
        self.assertEqual(f"client before the visit started: {REAL_FAILED}. First error: {REAL_FIRST}", reason)
        self.assertEqual(1.891, visit_watch.seconds_between(REAL_FIRST, line))

    def test_lines_that_must_not_stop_a_visit(self):
        quoted = "[26Dec2026 11:56:01.000] [main/INFO] [Mod/]: Rolling back to VANILLA state is not needed"
        visit = Visit()
        visit.feed(text([BOOT, quoted, CALLBACKS, START]))
        self.assertIsNone(visit.verdict())  # Other errors are left to the full report.

    def test_premature_exit_names_the_stage(self):
        for lines, stage in (([], "before the visit started"), ([BOOT], "before the visit started"),
                             (GOOD[:2], "0 of 3 windows"), (GOOD[:4], "2 of 3 windows"),
                             (GOOD[:5], "3 of 3 windows"), ([BOOT, STOP], "before the visit started")):
            for code in (0, 1):
                with self.subTest(stage=stage, code=code):
                    result, reason = replay(text(lines), code)[0]
                    self.assertEqual("premature", result)
                    self.assertIn(stage, reason)
                    self.assertIn(f"exited with {code}", reason)

    def test_finished_visit(self):
        self.assertEqual("finished", replay(text(GOOD), 0)[0][0])
        self.assertEqual("review", replay(text(GOOD), 1)[0][0])
        visit = Visit()
        visit.feed(text(GOOD))
        self.assertIsNone(visit.verdict())  # Still shutting down.

    def test_crash_line(self):
        crash = "#@!@# Game crashed! Crash report saved to: #@!@# crash.txt"
        self.assertEqual("crash", replay(text([BOOT, START, crash]), 1)[0][0])

    def test_server_side(self):
        joined, saved = "[x] [Server thread/INFO]: Dev joined the game", "[x] [Server thread/INFO]: All dimensions are saved"
        self.assertEqual("finished", replay(text([joined, saved]), 0, "server")[0][0])
        for lines, stage in (([saved], "before any player joined"), ([joined], "after the player joined")):
            result, reason = replay(text(lines), 0, "server")[0]
            self.assertEqual("premature", result)
            self.assertIn(stage, reason)
        self.assertEqual("registration", replay(text([ROLLBACK]), 1, "server")[0][0])

    def follow(self, steps, limit=100):
        """Run watch() without real time. Each step is bytes to append and the exit code seen before them."""
        with TemporaryDirectory() as folder:
            path, now = Path(folder) / "latest.log", [0]
            queue = iter(steps)

            def poll():
                data, code = next(queue, (b"", None))
                if data is not None:
                    with path.open("ab") as log:
                        log.write(data)
                return code

            def sleep(seconds):
                now[0] += seconds

            return watch(poll, path, limit, clock=lambda: now[0], sleep=sleep), now[0]

    def test_watch_split_lines_and_late_log(self):
        data = text(FAILED).encode()
        cut = data.index(b"Failed to register") + 5
        (result, _), waited = self.follow([(None, None), (data[:cut], None), (data[cut:], None)])
        self.assertEqual(("registration", 2), (result, waited))
        snow = ("[26Dec2026 11:56:01.000] [main/INFO]: \u2603\r\n" + text(GOOD)).encode()
        at = snow.index("\u2603".encode()) + 1
        (result, _), _ = self.follow([(snow[:at], None), (snow[at:], None), (b"", 0)])
        self.assertEqual("finished", result)

    def test_watch_reads_the_last_lines_after_exit(self):
        (result, _), _ = self.follow([(text(GOOD)[:-1].encode(), 0)])  # No final newline.
        self.assertEqual("finished", result)
        (result, reason), waited = self.follow([(text(GOOD[:3]).encode(), None), (b"", 1)])
        self.assertEqual(("premature", 1), (result, waited))
        self.assertIn("1 of 3 windows", reason)

    def test_watch_limit_and_replaced_log(self):
        (result, reason), waited = self.follow([(text(GOOD[:2]).encode(), None)], limit=5)
        self.assertEqual(("timeout", 5), (result, waited))
        self.assertIn("0 of 3 windows", reason)
        with TemporaryDirectory() as folder:
            path = Path(folder) / "latest.log"
            tail = visit_watch.Tail(path)
            path.write_bytes(b"old line one\nold line two\n")
            tail.read()
            path.write_bytes(b"new\n")
            self.assertEqual("new\n", tail.read())

    def test_replay_command(self):
        with TemporaryDirectory() as folder:
            path = Path(folder) / "latest.log"
            for lines, code, expected in ((FAILED, 1, "Known 14.9 s after the first log line, 5.1 s before the last"),
                                          (GOOD, 0, "finished")):
                path.write_text(text(lines), encoding="utf8")
                before, out = path.read_bytes(), StringIO()
                with redirect_stdout(out):
                    self.assertEqual(code, visit_watch.main([str(path), "--exit", str(code)]))
                self.assertIn(expected, out.getvalue())
                self.assertEqual(before, path.read_bytes())


if __name__ == "__main__":
    unittest.main()
