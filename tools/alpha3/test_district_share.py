"""Offline checks for src/districtshare: the patch fits after take-ready.patch and leaves the strict index alone. SharedSnapshotCheck.java counts."""
import re
import unittest

import test_district_once

REPO = test_district_once.REPO
FOLDER = REPO / "src/districtshare"


def patched():
    """Name to (text before, text after). Every hunk must fit at its own line."""
    before = {"RoadBirths.java": test_district_once.patched()["RoadBirths.java"][1],
              "RoadRows.java": (REPO / "src/districtroad/java/dev/afreach/RoadRows.java").read_text(encoding="utf8")}
    result = {}
    for part in re.split(r"^--- a/dev/afreach/", (FOLDER / "shared-snapshot.patch").read_text(encoding="utf8"), flags=re.M)[1:]:
        name, target, rest = part.split("\n", 2)
        if target != f"+++ b/dev/afreach/{name}":
            raise ValueError(target)
        lines, moved = before[name].splitlines(), 0
        for hunk in re.split(r"^@@ ", rest, flags=re.M)[1:]:
            head, *body = hunk.splitlines()
            start, old_count, new_start, new_count = map(int, re.fullmatch(r"-(\d+),(\d+) \+(\d+),(\d+) @@", head).groups())
            old, new = [line[1:] for line in body if line[0] == "-"], [line[1:] for line in body if line[0] == "+"]
            if (len(old), len(new), new_start) != (old_count, new_count, start + moved) or lines[new_start - 1:new_start - 1 + old_count] != old:
                raise ValueError(f"{name}, line {start} does not fit")
            lines[new_start - 1:new_start - 1 + old_count] = new
            moved += new_count - old_count
        result[name] = before[name], "\n".join(lines) + "\n"
    return result


def between(text, first, last):
    start = text.index(first)
    return text[start:text.index(last, start)]


class DistrictShareTest(unittest.TestCase):
    def test_strict_index_and_freshness_stay(self):
        files = patched()
        old, new = files["RoadRows.java"]
        self.assertEqual(old[old.index("    /** The row of the road on which"):], new[new.index("    /** The row of the road on which"):])
        self.assertEqual(old.count("land.column("), new.count("land.column("))
        for part in ("edges.explain(cities, atX, atY, atZ);", "if (piece.guess() == RoadEdges.Guess.ROAD)"):
            self.assertEqual((1, 1), (old.count(part), new.count(part)))
        old, new = files["RoadBirths.java"]
        for first, last in (("    public static boolean ready(", "    /**"), ("    public Optional<OpenDay.EdgeRow> row(", "\n    }\n"),
                            ("    private static OpenDay.Across across(", "\n    }\n"), ("    private static final class Towns", "\n    }\n}")):
            self.assertEqual(between(old, first, last), between(new, first, last))
        for part in ("RoadRows.read(", "new RoadLand(level)", "new Towns(level)"):
            self.assertEqual(1, new.count(part))

    def test_diagnosis_reads_nothing_and_names_nothing(self):
        heights = (FOLDER / "java/dev/afreach/RoadHeights.java").read_text(encoding="utf8")
        for part in ("net.minecraft", "RoadRows.read", ".column(", ".block()", "new RoadShape(", "OpenDay", "describe"):
            self.assertNotIn(part, heights)
        births = patched()["RoadBirths.java"][1]
        added = between(births, "    /** Diagnostic only. Once, in the call", "    private static OpenDay.Across across(")
        self.assertIn("    void countHeight(BlockPos ownerFeet, BlockPos birthFeet) {", added)
        for part in ("bindEdges", "take", "ready(", "getChunk", "block()"):
            self.assertNotIn(part, added)

    def test_script_launches_nothing_and_checks_its_inputs(self):
        script = (FOLDER / "district-share.sh").read_text(encoding="utf8")
        order = [script.index(part) for part in ("!= github-hosted", "git diff --quiet", "< src/districtonce/take-ready.patch", "< src/districtshare/shared-snapshot.patch",
                                                 "sha256sum", "javac", "for check in", "compileJava")]
        self.assertEqual(sorted(order), order)
        for part in ("runClient", "runServer", "xvfb", "curl", "rm -", "upload-artifact"):
            self.assertNotIn(part, script)
        self.assertNotIn("stub", (FOLDER / "district-share.init.gradle").read_text(encoding="utf8"))
        self.assertNotIn("districtshare", (REPO / "build.gradle").read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
