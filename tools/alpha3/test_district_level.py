"""Offline checks for the text of src/districtlevel. RoadLevelsCheck.java tests the answers."""
from pathlib import Path
import unittest

REPO = Path(__file__).resolve().parents[2]
FOLDER = REPO / "src/districtlevel"


def read(name):
    return (FOLDER / name).read_text(encoding="utf8")


class DistrictLevelTest(unittest.TestCase):
    def test_it_only_reads_and_cannot_be_the_strict_index(self):
        levels, elevation = read("java/dev/afreach/RoadLevels.java"), read("java/dev/afreach/RoadElevation.java")
        self.assertNotIn("net.minecraft", levels)
        self.assertNotIn("implements OpenDay", levels + elevation)
        for part in ("getChunk(", "structureManager", "Ticket", "setChunkForced", "setBlock", "addFreshEntity", "SpawnPlacements", "teleportTo", "SubscribeEvent"):
            self.assertNotIn(part, levels + elevation)

    def test_same_rules_as_the_strict_index(self):
        edges = (REPO / "src/arrivaledge/java/dev/afreach/RoadEdges.java").read_text(encoding="utf8")
        self.assertIn("int LEVEL = 2;", edges)
        self.assertEqual(1, edges.count("atY) > LEVEL"))
        self.assertIn("int BAND = 2;", read("java/dev/afreach/RoadLevels.java"))
        births = (REPO / "src/districtroad/java/dev/afreach/RoadBirths.java").read_text(encoding="utf8")
        start = births.index("            return known.computeIfAbsent(")
        self.assertIn(births[start:births.index("toSet());", start)], read("java/dev/afreach/RoadElevation.java"))

    def test_script_launches_nothing(self):
        script = read("district-level.sh")
        order = [script.index(part) for part in ("!= github-hosted", "district_road.py prepare", "javac", "compileJava")]
        self.assertEqual(sorted(order), order)
        for part in ("runClient", "runServer", "xvfb", "curl", "rm -", "upload-artifact"):
            self.assertNotIn(part, script)
        self.assertNotIn("districtlevel", (REPO / "build.gradle").read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
