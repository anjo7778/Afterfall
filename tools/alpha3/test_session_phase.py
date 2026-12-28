"""Offline checks for session_phase.py on invented logs. No game, Gradle or mod file is used."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import session_phase

REPO = Path(__file__).resolve().parents[2]


def line(text, thread="Render thread", level="INFO"):
    return f"[09:07:16] [{thread}/{level}] [some.Logger/]: {text}"


def ready(visit):
    return line(f"AF_ZCT_SAVE ready pass={visit} chunks=81", "Server thread")


CLOSING = line("Stopping singleplayer server as player logged out", "Server thread")
STACK = ["java.lang.IllegalStateException: invented", *(f"\tat some.Type.step{i}(Type.java:{i})" for i in range(9)),
         "Caused by: java.io.IOException: deeper", "\tat some.Type.read(Type.java:1)"]
CLIENT = [line("Unreported exception thrown!", level="ERROR"), *STACK]
SERVER = [line("Encountered an unexpected exception", "Server thread", "ERROR"), *STACK]
CONSOLE = ["---- Minecraft Crash Report ----", "", "Description: Unexpected error", "", *STACK, "",
           "A detailed walkthrough of the error, its code path and all known details is as follows:"]
FAILED = "Process 'command 'java'' finished with non-zero exit value 255"


def copied(visit):
    return line(f"AF_ZCT_SAVE copied pass={visit}")


def visits(count):
    return [text for visit in range(1, count + 1) for text in (ready(visit), CLOSING, copied(visit))]


class SessionPhaseTests(unittest.TestCase):
    def run_report(self, *lines):
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            path = Path(folder) / "game.log"
            path.write_text("\n".join(lines), encoding="utf8")
            code = session_phase.main([str(path)])
        return code, out.getvalue()

    def test_first_fault_is_placed(self):
        for name, lines, expected in (
                ("client while open", [ready(3), *CLIENT, *CONSOLE], "visit 3, open, client thread"),
                ("server while open", [ready(3), *SERVER, *CONSOLE], "visit 3, open, server thread"),
                ("client while closing", [ready(3), CLOSING, *CLIENT, *CONSOLE], "visit 3, closing, client thread"),
                ("client while opening", [*CLIENT, *CONSOLE], "visit 3, opening, client thread"),
                ("console report only", [*CONSOLE], "visit 3, opening, thread not logged")):
            with self.subTest(name):
                code, out = self.run_report(*visits(2), *lines, FAILED)
                self.assertEqual(0, code, out)
                self.assertIn("FIRST FAULT in " + expected, out)
                self.assertIn("exit 255", out)
                for text in ("IllegalStateException: invented", "step2", "Caused by: java.io.IOException: deeper"):
                    self.assertIn(text, out)
                self.assertNotIn("step3", out)
                self.assertNotIn("detailed walkthrough", out)

    def test_network_fault_is_not_called_the_crash(self):
        fault = [line("Exception caught in connection", "Netty Server IO #1", "ERROR"), *STACK]
        for name, start, place in (("while open", [ready(1), *fault, CLOSING], "OTHER visit 1, open, Netty Server IO #1"),
                                   ("while closing", [ready(1), CLOSING, *fault], "OTHER visit 1, closing, Netty")):
            with self.subTest(name):
                rest = [copied(1), ready(2), CLOSING, copied(2), ready(3)]
                code, out = self.run_report(*start, *rest, *CLIENT)
                self.assertEqual(0, code, out)
                self.assertIn(place, out)
                self.assertIn("FIRST FAULT in visit 3, open", out)

    def test_hidden_stop_fault_and_completed_run(self):
        done = line("AF_ZCT_SAVE DONE passes=3")
        code, out = self.run_report(*visits(3), done)
        self.assertEqual(0, code, out)
        self.assertIn("No crash. All visits completed, the last was 3", out)
        self.assertNotIn("HIDDEN", out)
        hidden = line("Exception stopping the server", "Server thread", "ERROR")
        code, out = self.run_report(ready(1), CLOSING, hidden, *STACK, copied(1), ready(2), CLOSING, copied(2),
                                    ready(3), CLOSING, copied(3), done)
        self.assertEqual(0, code, out)
        self.assertIn("HIDDEN visit 1, closing", out)
        self.assertIn("the save may be incomplete", out)

    def test_missing_cause_is_incomplete(self):
        for name, lines in (("empty", ()), ("cut off", (*visits(2), ready(3), FAILED))):
            with self.subTest(name):
                code, out = self.run_report(*lines)
                self.assertEqual(2, code, out)
                self.assertIn("NO CAUSE IN THIS LOG", out)
        with redirect_stdout(StringIO()):
            self.assertEqual(2, session_phase.main([str(REPO / "no-such.log")]))

    def test_markers_match_the_unchanged_fixture(self):
        source = (REPO / "src/guncity/java/dev/afterfall/GunCityCheck.java").read_text(encoding="utf8")
        for text in ("AF_ZCT_SAVE ready pass={}", "AF_ZCT_SAVE copied pass={}", "AF_ZCT_SAVE DONE"):
            self.assertIn(text, source)


if __name__ == "__main__":
    unittest.main()
