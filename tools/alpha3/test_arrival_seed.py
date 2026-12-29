"""Offline checks for the seed preflight in src/arrivalseed, on synthetic logs. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import arrival_seed_check

REPO = Path(__file__).resolve().parents[2]
FOLDER = REPO / "src/arrivalseed"
SITE = "Site[x=33, y=70, z=4, heading=X, city=[zct_cities:city_tile@5]]"


def log(seed, result, *, loader="21.1.262", done=True):
    lines = [f"start seed={seed} neoforge={loader}", f"arrival seed={seed} x=1 y=70 z=2 spawn=0,70,0 radius=10", f"result={result}"]
    return "\n".join(f"[Server thread/INFO] AF_SEED {line}" for line in lines + [f"done seed={seed}"] * done)


def measured(fit, actual="false"):
    return f"measured possible=400 fit={fit} actual={actual} without_city=0 site={SITE if actual == 'true' else None}"


class SeedCheckTest(unittest.TestCase):
    def judge(self, *runs):
        with TemporaryDirectory() as folder:
            (Path(folder) / "logs").mkdir()
            for seed, text, _ in runs:
                (Path(folder) / f"logs/seed-{seed}.log").write_text(text, encoding="utf8")
            with redirect_stdout(StringIO()) as out:
                code = arrival_seed_check.main([folder, *(f"{seed}:{exit_code}" for seed, _, exit_code in runs)])
        return code, out.getvalue()

    def test_best_seed_is_named_and_none_is_hidden(self):
        code, out = self.judge((1001, log(1001, "no_city"), 0), (1002, log(1002, measured(100)), 0), (1003, log(1003, measured(300, "true")), 0),
                               (1004, "", 1))
        self.assertEqual(0, code, out)
        for text in ("CANDIDATE 1003. About 75%", "1001 NONE", "1002 STREET", "1004 FAILED", SITE, "'none': 1, 'incomplete': 0, 'failed': 1"):
            self.assertIn(text, out)

    def test_nothing_found(self):
        for expected, text, exit_code in (
                (3, log(1, "no_city"), 0), (3, log(1, measured(0)), 0), (2, log(1, "incomplete why=not_loaded"), 0), (1, log(1, measured(400)), 1),
                (1, log(1, measured(400), done=False), 0), (1, log(1, measured(400), loader="21.1.235"), 0), (1, log(2, measured(400)), 0),
                (1, log(1, measured(400)) + "\nAF_SEED result=no_city", 0), (1, "", 0)):
            with self.subTest((expected, text[-60:], exit_code)):
                self.assertEqual(expected, self.judge((1, text, exit_code))[0])


class SeedFilesTest(unittest.TestCase):
    def test_fixture_only_reads_and_uses_the_same_ground_truth(self):
        text = (FOLDER / "java/dev/afreach/SeedPreflight.java").read_text(encoding="utf8")
        for part in ("setBlock", "addFreshEntity", "teleportTo", "moveTo(", "setPos(", "setDefaultSpawnPos", "setSpawn", "setRespawnPosition", "setDayTime",
                     "addRegionTicket", "setChunkForced", "getChunk(", "getRule(", "structureManager", "ArrivalHandoff", "performPrefixedCommand"):
            self.assertNotIn(part, text)
        host = (REPO / "src/arrivalhost/java/dev/afreach/ArrivalHost.java").read_text(encoding="utf8")
        for first, last in (("            var cell = new BlockPos(x, y, z);", "z + 0.5));"), ("            var structures = ", "toSet());"),
                            ("        var settings = new LevelSettings(WORLD,", "new TitleScreen());"), ("            int top = chunk.getHeight(", "Ground.OTHER;")):
            start = host.index(first)
            self.assertIn(host[start:host.index(last, start) + len(last)], text)

    def test_script_and_gradle(self):
        script = (FOLDER / "arrival-seed.sh").read_text(encoding="utf8")
        pinned = [line for line in (REPO / "tools/alpha3-city-encounter.sh").read_text(encoding="utf8").splitlines() if "https://cdn" in line or "sum -c" in line]
        self.assertEqual(4, len(pinned))
        for line in pinned:
            self.assertIn(line, script)
        order = [script.index(part) for part in ("!= github-hosted", "^[1-4]$", "sha512sum", "{1..10}", "runClient", "arrival_seed_check.py")]
        self.assertEqual(sorted(order), order)
        for part in ("rm -", "upload-artifact"):
            self.assertNotIn(part, script)
        gradle = (FOLDER / "arrival-seed.init.gradle").read_text(encoding="utf8")
        for part in ("renderDistance:8\n", "simulationDistance:8\n", "'3770'"):
            self.assertIn(part, gradle)
        self.assertNotIn("arrivalseed", (REPO / "build.gradle").read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
