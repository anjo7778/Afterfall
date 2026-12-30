"""Offline checks for district_road.py and the text of src/districtroad. RoadRowsCheck.java tests the rows themselves."""
import re
import unittest

import arrival_edge
import arrival_why
import district_road

FOLDER = arrival_why.REPO / "src/districtroad"


def read(name):
    return (FOLDER / name).read_text(encoding="utf8")


class DistrictRoadTest(unittest.TestCase):
    def test_copies_differ_only_in_access(self):
        copies = district_road.copies()
        for name, source, members in (("RoadShape.java", arrival_edge.derived(arrival_edge.SHAPE.read_text(encoding="utf8")), district_road.CONSTRUCTOR),
                                      ("RoadEdges.java", district_road.EDGES.read_text(encoding="utf8"), district_road.OPENED)):
            old, new = source.splitlines(), copies[name].splitlines()
            changed = [(a, b) for a, b in zip(old, new, strict=True) if a != b]
            self.assertEqual(len(members), len(changed))
            for a, b in changed:
                self.assertEqual(a.replace("    private ", "    ", 1), b)
        with self.assertRaises(ValueError):
            district_road.opened("", district_road.OPENED)

    def test_adapter_only_reads_what_is_there(self):
        rows, births = read("java/dev/afreach/RoadRows.java"), read("java/dev/afreach/RoadBirths.java")
        self.assertNotIn("net.minecraft", rows)
        self.assertIn("implements OpenDay.EdgeIndex", births)
        for part in ("getChunk(", "structureManager", "getAllStarts", "getStartForStructure", "addRegionTicket", "setChunkForced", "setBlock", "addFreshEntity",
                     "SpawnPlacements", "finalizeSpawn", "discard(", "teleportTo", "SubscribeEvent"):
            self.assertNotIn(part, rows + births)

    def test_ways_and_contract(self):
        ways = re.search(r"WAYS = \{\{(.+)\}\};", arrival_edge.SHAPE.read_text(encoding="utf8"))[1].split("}, {")
        self.assertEqual(["1, 0", "0, 1", "1, 1", "1, -1"], ways)
        named = re.findall(r"case (\d) -> OpenDay\.Across\.(\w+);", read("java/dev/afreach/RoadBirths.java"))
        self.assertEqual([("0", "X"), ("1", "Z"), ("2", "XZ"), ("3", "X_NEG_Z")], named)
        stub = read("stub/dev/afreach/OpenDay.java")
        for part in ("enum Across { X, Z, XZ, X_NEG_Z }", "record EdgeCell(int feet, String block)", "record EdgeRow(BlockPos first, Across across, List<EdgeCell> cells)",
                     "Optional<EdgeRow> row(BlockPos ownerFeet, BlockPos birthFeet);"):
            self.assertIn(part, stub)

    def test_script_launches_nothing(self):
        script, gradle = read("district-road.sh"), read("district-road.init.gradle")
        order = [script.index(part) for part in ("!= github-hosted", "district_road.py prepare", "javac", "compileJava")]
        self.assertEqual(sorted(order), order)
        for part in ("runClient", "runServer", "xvfb", "curl", "rm -", "upload-artifact"):
            self.assertNotIn(part, script)
        self.assertIn("if (stub) folders << 'src/districtroad/stub'", gradle)
        self.assertNotIn("districtroad", (arrival_why.REPO / "build.gradle").read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
