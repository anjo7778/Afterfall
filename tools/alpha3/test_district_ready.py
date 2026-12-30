"""Offline checks for the text of src/districtready. OnceReadyCheck.java tests the behavior."""
from pathlib import Path
import unittest

REPO = Path(__file__).resolve().parents[2]
FOLDER = REPO / "src/districtready"


def read(name):
    return (FOLDER / name).read_text(encoding="utf8")


class DistrictReadyTest(unittest.TestCase):
    def test_only_the_existing_adapter_is_asked(self):
        core, ready = read("java/dev/afreach/OnceReady.java"), read("java/dev/afreach/RoadReady.java")
        self.assertNotIn("net.minecraft", core)
        self.assertEqual(1, ready.count("RoadBirths.ready("))
        self.assertEqual(1, ready.count("RoadBirths.take("))
        for part in ("getChunk", "Ticket", "setChunkForced", "SubscribeEvent", "TickTask", ".execute(", ".submit(", "setBlock", "addFreshEntity", "Thread.sleep"):
            self.assertNotIn(part, core + ready)
        births = (REPO / "src/districtroad/java/dev/afreach/RoadBirths.java").read_text(encoding="utf8")
        for part in ("public static boolean ready(ServerLevel level, BlockPos ownerFeet)", "public static Optional<RoadBirths> take(ServerLevel level, BlockPos ownerFeet)"):
            self.assertIn(part, births)

    def test_script_launches_nothing(self):
        script = read("district-ready.sh")
        order = [script.index(part) for part in ("!= github-hosted", "javac", "district_road.py prepare", "compileJava")]
        self.assertEqual(sorted(order), order)
        for part in ("runClient", "runServer", "xvfb", "curl", "rm -", "upload-artifact"):
            self.assertNotIn(part, script)
        self.assertNotIn("districtready", (REPO / "build.gradle").read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
