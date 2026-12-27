"""Offline checks for the CPU breakdown. No recordings or games are needed."""
from contextlib import redirect_stdout
from datetime import datetime
from io import StringIO
import json
from pathlib import Path
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest.mock import patch

from arrival_cpu import breakdown, busiest, parse, report, windows


def rows(first, last, machine, jvm):
    return [(float(t), machine, jvm) for t in range(first, last + 1)]


def recording(samples):
    """Match jfr print --json, including its nanosecond timestamps."""
    return json.dumps({"recording": {"events": [
        {"type": "jdk.CPULoad", "values": {
            "startTime": datetime.fromtimestamp(t).astimezone().strftime("%Y-%m-%dT%H:%M:%S.%f000%z"),
            "jvmUser": jvm / 200, "jvmSystem": jvm / 200, "machineTotal": machine / 100}}
        for t, machine, jvm in samples]}})


class CpuTests(unittest.TestCase):
    def test_parse(self):
        base = 1_800_000_000  # Windows cannot convert local times near 1970.
        parsed = parse(recording([(base + 1, 80, 6), (base, 50, 4)]))
        self.assertEqual([row[0] for row in parsed], [base, base + 1])
        self.assertAlmostEqual(parsed[1][1], 80)
        self.assertAlmostEqual(parsed[1][2], 6)
        for bad in ('{"recording": {"events": []}}', recording([(base, 150, 5)]),
                    recording([(base, 50, -5)])):
            with self.assertRaises(ValueError):
                parse(bad)

    def test_other_load(self):
        # Controller readings from the rejected sky visit 20261226-102631.
        server, client = rows(0, 60, 86.4, 6.46), rows(30, 60, 86.4, 7.33)
        machine, own, game, other = breakdown(server, client, 40, 55)
        self.assertAlmostEqual(machine, 86.4)
        self.assertAlmostEqual(other, 72.61)
        # The client does not exist during server preparation.
        self.assertIsNone(breakdown(server, client, 5, 20)[2])
        self.assertAlmostEqual(breakdown(server, client, 5, 20)[3], 79.94)
        # Never read missing client samples as an idle client.
        for bad in (rows(30, 45, 86.4, 7), rows(48, 60, 86.4, 7)):
            with self.assertRaises(ValueError):
                breakdown(server, bad, 40, 55)

    def test_busiest_seconds(self):
        server, client = rows(0, 20, 30, 5), rows(0, 20, 30, 5)
        server[12] = client[12] = (12.0, 90, 5)
        self.assertEqual(busiest(server, client, 0, 20)[0], (12.0, 80))
        self.assertEqual(busiest(server, rows(50, 60, 30, 5), 0, 20), [])

    def test_report_uses_the_same_windows(self):
        def line(t, text):
            return f"[{datetime.fromtimestamp(t):%d%b%Y %H:%M:%S}.000] [main/INFO]: {text}"

        base = 1_800_000_000
        server_log = "\n".join([line(base, "STAGE preparing 81"), line(base + 2, "STAGE READY chunks=81")])
        client_log = "\n".join([line(base + 40, "ARRIVAL start"), line(base + 85, "ARRIVAL window=3")])
        spans = windows(server_log, client_log)
        self.assertEqual({k: (a - base, b - base) for k, (a, b) in spans.items()},
                         {"preparation": (0, 2), "startup": (0, 15), "initial": (40, 55), "visit": (40, 85)})
        self.assertEqual(windows("", client_log).keys(), {"initial", "visit"})
        with TemporaryDirectory() as tmp:
            for name, log in (("run", server_log), ("runClient", client_log)):
                (Path(tmp) / name / "logs").mkdir(parents=True)
                (Path(tmp) / name / "logs/latest.log").write_text(log, encoding="utf8")

            def tool(command, **_):
                late = "runClient" in command[-1]
                return SimpleNamespace(stdout=recording(rows(base + 25 * late, base + 90, 60, 10)))

            out = StringIO()
            with (patch("arrival_cpu.shutil.which", return_value="jfr"),
                  patch("arrival_cpu.subprocess.run", side_effect=tool), redirect_stdout(out)):
                report(Path(tmp) / "run")
        self.assertIn("client not recorded yet  other 50.0%", out.getvalue())
        self.assertIn("server 10.0%  client 10.0%  other 40.0%", out.getvalue())


if __name__ == "__main__":
    unittest.main()
