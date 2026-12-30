"""Offline checks for src/districtonce: the patch fits the frozen files exactly, and changes only what it should. RoadReadyCheck.java counts."""
from pathlib import Path
import re
import unittest

REPO = Path(__file__).resolve().parents[2]
FOLDER = REPO / "src/districtonce"
SOURCES = {"RoadBirths.java": REPO / "src/districtroad/java/dev/afreach/RoadBirths.java", "RoadReady.java": REPO / "src/districtready/java/dev/afreach/RoadReady.java"}


def patched():
    """Name to (old text, new text). Every hunk must fit at its own line, without fuzz."""
    result = {}
    for part in re.split(r"^--- a/dev/afreach/", (FOLDER / "take-ready.patch").read_text(encoding="utf8"), flags=re.M)[1:]:
        name, target, head, *body = part.splitlines()
        if target != f"+++ b/dev/afreach/{name}":
            raise ValueError(target)
        start, old_count, new_start, new_count = map(int, re.fullmatch(r"@@ -(\d+),(\d+) \+(\d+),(\d+) @@", head).groups())
        old = [line[1:] for line in body if line[0] in " -"]
        new = [line[1:] for line in body if line[0] in " +"]
        text = SOURCES[name].read_text(encoding="utf8")
        lines = text.splitlines()
        if (len(old), len(new), new_start) != (old_count, new_count, start) or lines[start - 1:start - 1 + old_count] != old:
            raise ValueError(f"{name} does not fit")
        lines[start - 1:start - 1 + old_count] = new
        result[name] = text, "\n".join(lines) + "\n"
    return result


class DistrictOnceTest(unittest.TestCase):
    def test_patch_fits_and_keeps_the_guarded_entry(self):
        files = patched()
        self.assertEqual(set(SOURCES), set(files))
        births, ready = files["RoadBirths.java"][1], files["RoadReady.java"][1]
        self.assertIn("return ready(level, ownerFeet) ? takeReady(level, ownerFeet) : Optional.empty();", births)
        self.assertIn("\n    static Optional<RoadBirths> takeReady(", births)
        direct = births[births.index("static Optional<RoadBirths> takeReady("):births.index("    @Override\n    public Optional<OpenDay.EdgeRow> row(")]
        self.assertNotIn(" ready(", direct)
        self.assertEqual(1, direct.count("RoadRows.read("))
        self.assertEqual((1, 1, 0), tuple(ready.count(f"RoadBirths.{name}(level, feet)") for name in ("ready", "takeReady", "take")))
        self.assertEqual(files["RoadReady.java"][0], ready.replace("RoadBirths.takeReady(", "RoadBirths.take("))

    def test_script_launches_nothing_and_checks_its_inputs(self):
        script = (FOLDER / "district-once.sh").read_text(encoding="utf8")
        order = [script.index(part) for part in ("!= github-hosted", "git diff --quiet", "patch --batch", "sha256sum", "javac", "RoadReadyCheck\n", "compileJava")]
        self.assertEqual(sorted(order), order)
        for part in ("runClient", "runServer", "xvfb", "curl", "rm -", "upload-artifact"):
            self.assertNotIn(part, script)
        gradle = (FOLDER / "district-once.init.gradle").read_text(encoding="utf8")
        self.assertNotIn("stub", gradle)
        self.assertNotIn("districtonce", (REPO / "build.gradle").read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
