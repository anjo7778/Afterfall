"""Offline checks for arrival_edge.py and the text of src/arrivaledge. RoadEdgesCheck.java tests the pieces themselves."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import arrival_edge
import arrival_why
from test_arrival_road import road
from test_arrival_seed import log, measured

FOLDER = arrival_why.REPO / "src/arrivaledge"


def edges(guess="road", kept=70, **changed):
    """A complete record. The new lines stand before the last one, as in the derived RoadShape."""
    piece = {"guess": guess, "slant": "false", "columns": kept, "rows": 60, "gaps": 2, "width": "8..9", "hollow": 0, "ends": "open,wider", "sides": "land*90,wall*10",
             "surface": "x:tar*55,x:soot*45", "edge1": "x:curb*88,x:tar*12", "edge2": "x:tar*70,x:soot*30", "edge3": "x:tar*60", "middle": "x:line*100"} | changed
    lines = [f"edges kept={kept} pieces=1", f"guess name={guess} pieces=1 columns={kept}", "piece " + " ".join(f"{name}={value}" for name, value in piece.items())]
    first, last = road(ring=140).replace("ring_shared=0", "ring_shared=116").rsplit("\n", 1)
    return first + "".join(f"\n[Server thread/INFO] AF_ROAD {line}" for line in lines) + "\n" + last


class EdgeTest(unittest.TestCase):
    def report(self, *runs):
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            (Path(folder) / "logs").mkdir()
            for seed, text, _ in runs:
                (Path(folder) / f"logs/seed-{seed}.log").write_text(log(seed, measured(0)) + text, encoding="utf8")
            found = arrival_edge.main(["report", folder, *(f"{seed}:{code}" for seed, _, code in runs)])
        return found, out.getvalue()

    def test_repeated_signatures_are_named_and_nothing_is_approved(self):
        code, out = self.report((5001, edges(), 0), (5002, edges(), 0))
        self.assertEqual(0, code, out)
        for text in ("strict verdict NONE", "70 columns meet all of this at once", "road columns of x:tar", "No street is approved",
                     "2 pieces at 2 arrivals: surface x:tar, edge1 x:curb, edge2 x:tar"):
            self.assertIn(text, out)
        for changed in ({"edge1": "x:curb*59,x:tar*41"}, {"guess": "court"}, {"guess": "raised"}):
            with self.subTest(changed):
                self.assertIn("No road piece has a steady edge", self.report((5001, edges(**changed), 0))[1])

    def test_missing_records_and_failed_runs(self):
        good = edges()
        for expected, text, code in ((2, road(), 0), (2, "\nAF_ROAD unloaded", 0), (2, good * 2, 0), (2, good.replace("edges kept=70", "edges kept=71"), 0),
                                     (2, edges(kept=117), 0), (2, good.replace("pieces=1\n", "pieces=2\n", 1), 0), (1, good, 1)):
            with self.subTest((expected, code, len(text))):
                self.assertEqual(expected, self.report((5001, text, code))[0])


class EdgeFilesTest(unittest.TestCase):
    def test_shape_rules_stay_and_the_new_class_only_reads_arrays(self):
        source = arrival_edge.SHAPE.read_text(encoding="utf8")
        copy = arrival_edge.derived(source)
        for member in arrival_edge.OPENED:
            copy = copy.replace("\n    " + member, "\n    private " + member)
        self.assertEqual(source, copy.replace(arrival_edge.CALL, ""))
        with self.assertRaises(ValueError):
            arrival_edge.derived("")
        text = (FOLDER / "java/dev/afreach/RoadEdges.java").read_text(encoding="utf8")
        for part in ("net.minecraft", "ServerLevel", ".surface(", ".open("):
            self.assertNotIn(part, text)

    def test_script(self):
        script = (FOLDER / "arrival-edge.sh").read_text(encoding="utf8")
        pinned = [line for line in (arrival_why.REPO / "src/arrivalseed/arrival-seed.sh").read_text(encoding="utf8").splitlines()
                  if "https://cdn" in line or "sum -c" in line]
        self.assertEqual(4, len(pinned))
        for line in pinned:
            self.assertIn(line, script)
        order = [script.index(part) for part in ("!= github-hosted", "belongs to an earlier run", "arrival_edge.py prepare", "javac", "== check ]]; then exit 0",
                                                 "sha512sum", "gradlew", "Markers", "arrival_edge.py report")]
        self.assertEqual(sorted(order), order)
        for part in ("rm -", "upload-artifact"):
            self.assertNotIn(part, script)
        self.assertNotIn("arrivaledge", (arrival_why.REPO / "build.gradle").read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
