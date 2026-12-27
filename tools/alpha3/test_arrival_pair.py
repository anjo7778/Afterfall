"""Offline checks for the controlled arrival report. Run with unittest discovery."""
import unittest

from arrival_pair import load_window, match, run_loads, trace


def frames():
    return "\n".join(
        f"ARRIVAL trace={i+1} startUs={i*33000} gapUs=33000 preUs=2000 "
        "skyUs=3000 solidUs=4000 endUs=5000 loads=1" for i in range(60)
    )


class ArrivalTests(unittest.TestCase):
    def test_frame_boundaries(self):
        self.assertEqual(trace(frames())[-1][0], 60)
        self.assertEqual(trace(frames().replace("skyUs=3000", "skyUs=-1"))[0][4], -1)
        for broken in ("gapUs=0", "gapUs=33005", "preUs=5500", "skyUs=40000", "solidUs=-2"):
            key = broken.split("=")[0]
            original = next(token for token in frames().split() if token.startswith(key + "="))
            with self.subTest(broken=broken), self.assertRaises(ValueError):
                trace(frames().replace(original, broken, 1))
        with self.assertRaises(ValueError):
            trace(frames().split("\n", 1)[1])

    def test_complete_samples_only(self):
        samples = [(i, 20) for i in range(1, 16)]
        self.assertEqual(load_window(samples, 0.5, 15.5), 20)
        self.assertEqual(load_window(samples, 1, 15), 20)
        for broken in ([], samples[4:], samples[:-4], samples[:3] + samples[8:],
                       samples[::-1], [(1, float("nan"))] + samples[1:]):
            with self.assertRaises(ValueError):
                load_window(broken, 0.5, 15.5)

    def test_short_preparation_uses_startup_window(self):
        # Two busy samples during preparation, then quiet ones before the client.
        samples = [(i, 60 if i <= 2 else 20) for i in range(1, 81)]
        loads = run_loads(samples, 25, 70, 0.5, 2.5)
        self.assertEqual(loads["preparation"], 60)
        self.assertAlmostEqual(loads["startup"], (2 * 60 + 13 * 20) / 15)
        self.assertEqual(loads["visit"], 20)
        self.assertEqual(run_loads(samples, 25, 70).keys(), {"visit", "initial"})
        # A longer preparation extends the window beyond 15 seconds.
        self.assertAlmostEqual(run_loads(samples, 25, 70, 0.5, 20.5)["startup"], 24)
        for preparing, ready in ((12, 14), (0.5, 26), (3, 2)):
            with self.subTest(preparing=preparing), self.assertRaises(ValueError):
                run_loads(samples, 25, 70, preparing, ready)
        with self.assertRaises(ValueError):
            run_loads(samples[:5] + samples[12:], 25, 70, 0.5, 2.5)

    def test_fresh_recording(self):
        import json
        import tempfile
        from pathlib import Path
        from unittest.mock import Mock, patch
        from arrival_record import record

        # The CPU sampler is always simulated here, so the real package is not required.
        with patch.dict("sys.modules", psutil=Mock()), tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "world").mkdir()
            (root / "world/level.dat").write_bytes(b"fixture")
            (root / "mods").mkdir()
            for i in range(7):
                (root / f"mods/{i}.jar").write_bytes(bytes([i]))
            binary = root / "trial.jar"
            binary.write_bytes(b"trial")
            (root / "logs").mkdir()
            with patch("psutil.cpu_percent", return_value=80), self.assertRaises(ValueError):
                record(root, binary)
            self.assertFalse((root / "arrival.json").exists())

            def sample(interval):
                if (root / "load.csv").exists():
                    (root / "logs/latest.log").write_text("All dimensions are saved")
                return 20

            with patch("psutil.cpu_percent", side_effect=sample):
                record(root, binary)
            self.assertEqual(len(json.loads((root / "arrival.json").read_text())["jars"]), 7)
            self.assertEqual(len((root / "load.csv").read_text().splitlines()), 2)
            with self.assertRaises(FileExistsError):
                record(root, binary)

    def test_matching(self):
        control = ({"fixture": "same"}, {"visit": 42, "initial": 40, "preparation": 39, "startup": 39})
        match(control, (control[0], {"visit": 50, "initial": 40}))
        for mismatch in (({"fixture": "other"}, control[1]), (control[0], {"visit": 42}),
                         (control[0], {**control[1], "startup": 51}),
                         (control[0], {**control[1], "preparation": 66}),
                         (control[0], {k: v for k, v in control[1].items() if k != "startup"}),
                         (control[0], {**control[1], "initial": 49})):
            with self.assertRaises(ValueError):
                match(control, mismatch)
        with self.assertRaises(ValueError):
            match(({}, {"visit": 70, "initial": 60}), ({}, {"visit": 70, "initial": 60}))


if __name__ == "__main__":
    unittest.main()
