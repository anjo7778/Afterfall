"""Offline checks for the startup probe. Java is never started."""
from contextlib import redirect_stderr, redirect_stdout
from io import StringIO
import json
import os
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import startup_probe as probe
from test_startup_tally import CLEAN

ARGUMENTS = ["-Dname=a \"quoted\" value", "-cp", "B:\\libraries\\one.jar;B:\\two.jar", "example.Main", "--nogui"]


class ProbeTests(unittest.TestCase):
    def setUp(self):
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.arguments, self.environment = self.root / "runServer.args", self.root / "runServer.env"
        self.write(ARGUMENTS)
        self.environment.write_text('{"MOD_CLASSES": "example"}')
        self.java = self.root / "jdk"
        (self.java / "bin").mkdir(parents=True)
        (self.java / "release").write_text('JAVA_VERSION="21.0.12"\n')
        for name in ("java", "java.exe"):
            (self.java / "bin" / name).write_bytes(b"never started")
        self.target = self.root / "startup-probe-1"
        self.source = self.root / "mods"
        self.source.mkdir()
        self.command = [str(p) for p in (self.source, self.arguments, self.environment, self.target)]
        for context in (patch.dict(os.environ, JAVA_HOME=str(self.java)), redirect_stdout(StringIO()),
                        redirect_stderr(StringIO())):
            context.__enter__()
            self.addCleanup(context.__exit__, None, None, None)

    def write(self, values):
        self.arguments.write_text("\n".join(json.dumps(value) for value in values), encoding="utf8")

    def test_arguments(self):
        self.assertEqual(probe.read_arguments(self.arguments), ARGUMENTS)
        for extra in ("--world", "--world=live", "--universe", "--gameDir", "-Xmx8G", "-XX:+UseZGC",
                      "-XX:ActiveProcessorCount=8", "-Dneoforge.gameTestServer=true"):
            self.write([*ARGUMENTS, extra])
            with self.subTest(extra=extra), self.assertRaises(ValueError):
                probe.read_arguments(self.arguments)
        self.write(["example.Main"])
        with self.assertRaises(ValueError):
            probe.read_arguments(self.arguments)

    def test_only_the_current_game_directory(self):
        pair = ["--gameDir", "."]
        self.write([*ARGUMENTS, *pair])
        self.assertEqual(probe.read_arguments(self.arguments), [*ARGUMENTS, *pair])
        for extra in ([*pair, *pair], [*pair, "--gameDir", "B:\\live"], ["--gameDir", "B:\\live", *pair],
                      ["--gameDir", ".."], ["--gameDir", "./"], ["--gameDir", ".\\world"], ["--gameDir", ""],
                      ["--gameDir", " ."], ["--gameDir", "--nogui"], ["--gameDir"], ["--gameDir=."],
                      ["-gameDir", "."], ["--gameD", "."], [*pair, "--gameDir=B:\\live"],
                      [*pair, "--world", "."], ["-world", "live"], ["--univ", "B:\\live"]):
            self.write([*ARGUMENTS, *extra])
            with self.subTest(extra=extra), self.assertRaises(ValueError):
                probe.read_arguments(self.arguments)

    def test_server_starts_in_the_new_directory(self):
        # Python stands in for the server and resolves "." as Java would.
        self.target.mkdir()
        code = "import os; print(os.path.abspath('.'))"
        self.assertEqual(probe.run([sys.executable, "-c", code], self.target, dict(os.environ), 20)["exit"], 0)
        self.assertEqual(Path((self.target / "console.txt").read_text().strip()).resolve(), self.target)

    def test_destination(self):
        self.assertEqual(probe.check_destination(self.target), self.target)
        self.target.mkdir()
        for path, error in ((self.target, FileExistsError), (self.root / "world", ValueError),
                            (self.root / "missing/startup-probe-1", FileNotFoundError),
                            (probe.REPO / "startup-probe-1", ValueError)):
            with self.subTest(path=path), self.assertRaises(error):
                probe.check_destination(path)

    def test_java_version(self):
        self.assertEqual(probe.find_java().parent, self.java / "bin")
        (self.java / "release").write_text('JAVA_VERSION="17.0.1"\n')
        with self.assertRaises(ValueError):
            probe.find_java()

    def test_missing_mods_write_and_start_nothing(self):
        with patch.object(probe.subprocess, "Popen") as started:
            for extra in ([], ["--launch", "--accept-eula"]):
                with self.subTest(extra=extra), self.assertRaises(FileNotFoundError):
                    probe.main([*self.command, *extra])
            for extra in (["--launch"], ["--limit", "5"]):
                with self.subTest(extra=extra), self.assertRaises(SystemExit):
                    probe.main([*self.command, *extra])
            with patch.object(probe, "verified_jars", return_value=dict.fromkeys(range(7))):
                self.assertEqual(probe.main(self.command), 0)
        started.assert_not_called()
        self.assertFalse(self.target.exists())

    def test_launch_and_tally(self):
        def server(command, directory, environment, limit):
            self.assertEqual(command[1:], [*probe.FLAGS, f"@{self.arguments}"])
            self.assertEqual((environment["MOD_CLASSES"], limit), ("example", 300))
            self.assertIn("level-name=\n", (directory / "server.properties").read_text())
            (directory / "logs").mkdir()
            (directory / "logs/latest.log").write_text(CLEAN, encoding="utf8")
            (directory / "probe.json").write_text('{"exit": 0, "timed_out": false}')

        with (patch.object(probe, "stage", side_effect=lambda source, target, **_: target.mkdir()),
              patch.object(probe, "run", side_effect=server)):
            self.assertEqual(probe.main([*self.command, "--launch", "--accept-eula"]), 0)

    def test_bounded_run(self):
        # Python stands in for the server process.
        for name, code, limit, expected in (("quick", "raise SystemExit(3)", 20, (3, False)),
                                            ("stuck", "import time; time.sleep(60)", 0.5, (None, True))):
            directory = self.root / name
            directory.mkdir()
            result = probe.run([sys.executable, "-c", code], directory, dict(os.environ), limit)
            self.assertEqual((result["exit"], result["timed_out"]), expected)
            self.assertLess(result["seconds"], 20)
            self.assertEqual(json.loads((directory / "probe.json").read_text()), result)


if __name__ == "__main__":
    unittest.main()
