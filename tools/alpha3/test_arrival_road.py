"""Offline checks for arrival_road.py and the text of src/arrivalroad. RoadShapeCheck.java tests the shapes themselves."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import re
from tempfile import TemporaryDirectory
import unittest

import arrival_road
import arrival_why
from test_arrival_seed import log, measured

FOLDER = arrival_why.REPO / "src/arrivalroad"
SECTION = "curb^1*1,tar^0*7,curb^1*1"


def counts(**changed):
    return " ".join(f"{name}={value}" for name, value in (dict.fromkeys(arrival_road.KINDS, 0) | changed).items())


def road(bands=SECTION, ring=300, done=True, **changed):
    shapes = {"land": 5000, "road": 600, "wide": 400} | changed
    tar = {name: value for name, value in shapes.items() if name != "land"}
    lines = [f"sums columns={sum(shapes.values())} {counts(**shapes)} ring_road={ring} ring_level={ring} ring_shared=0 player_on=wide player_block=x:tar",
             "structure name=zct_cities:town chunks=9", f"material name=x:grass columns={shapes['land']} {counts(land=shapes['land'])}",
             f"material name=x:tar columns={sum(tar.values())} {counts(**tar)}", "total kind=road runs=67 different=1",
             f"section kind=road runs=67 slant=false bands={bands}"] + ["done"] * done
    return "".join(f"\n[Server thread/INFO] AF_ROAD {line}" for line in lines)


class RoadTest(unittest.TestCase):
    def report(self, *runs):
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            (Path(folder) / "logs").mkdir()
            for seed, text, _ in runs:
                (Path(folder) / f"logs/seed-{seed}.log").write_text(text, encoding="utf8")
            found = arrival_road.main(["report", folder, *(f"{seed}:{code}" for seed, _, code in runs)])
        return found, out.getvalue()

    def test_measurement_is_printed_and_approves_nothing(self):
        code, out = self.report((5001, log(5001, measured(0)) + road(), 0), (5002, log(5002, measured(0)) + road(), 0))
        self.assertEqual(0, code, out)
        for text in ("5001 strict verdict NONE", "300 columns 28 to 45", "stands on x:tar, shape wide", "67 x " + SECTION, "zct_cities:town in 9 chunks",
                     f"every measured arrival: ['{SECTION}']", "No street is approved"):
            self.assertIn(text, out)
        out = self.report((5001, log(5001, measured(0)) + road(), 0), (5002, log(5002, measured(0)) + road("tar^0*9"), 0))[1]
        self.assertIn("every measured arrival: none", out)
        for wanted, changed in (("only closer", {"ring": 0}), ("No road shape", {"ring": 0, "road": 0}), ("open country", {"ring": 0, "road": 0, "wide": 0})):
            with self.subTest(wanted):
                self.assertIn(wanted, self.report((5001, log(5001, measured(0)) + road(**changed), 0))[1])

    def test_missing_records_and_failed_runs(self):
        good = log(5001, measured(0))
        for expected, text, code in ((2, log(5001, "no_city"), 0), (2, good + "\nAF_ROAD unloaded", 0), (2, good + road(done=False), 0), (2, good + road() * 2, 0),
                                     (2, good + road().replace("columns=6000", "columns=6001"), 0), (2, good + road().replace("wide=400", "wide=401", 1), 0),
                                     (1, good + road(), 1)):
            with self.subTest((expected, text[-60:])):
                self.assertEqual(expected, self.report((5001, text, code))[0])


class RoadFilesTest(unittest.TestCase):
    def test_sources_only_read_and_the_strict_search_stays(self):
        shape = (FOLDER / "java/dev/afreach/RoadShape.java").read_text(encoding="utf8")
        self.assertNotIn("net.minecraft", shape)
        kinds = re.search(r"enum Kind \{ (.+) \}", shape)[1].lower().split(", ")
        self.assertEqual(list(arrival_road.KINDS), kinds)
        land = (FOLDER / "java/dev/afreach/RoadLand.java").read_text(encoding="utf8")
        self.assertIn("getChunkNow(", land)
        for part in ("setBlock", "getChunk(", "addRegionTicket", "setChunkForced", "structureManager", "SpawnPlacements", "teleportTo"):
            self.assertNotIn(part, shape + land + arrival_road.AFTER)
        source = arrival_why.SOURCE.read_text(encoding="utf8")
        self.assertEqual(source, arrival_road.derived(source).replace(arrival_road.AFTER, arrival_why.BEFORE))
        with self.assertRaises(ValueError):
            arrival_road.derived("")

    def test_script(self):
        script = (FOLDER / "arrival-road.sh").read_text(encoding="utf8")
        pinned = [line for line in (arrival_why.REPO / "src/arrivalseed/arrival-seed.sh").read_text(encoding="utf8").splitlines()
                  if "https://cdn" in line or "sum -c" in line]
        self.assertEqual(4, len(pinned))
        for line in pinned:
            self.assertIn(line, script)
        order = [script.index(part) for part in ("!= github-hosted", "belongs to an earlier run", "javac", "== check ]]; then exit 0", "arrival_road.py prepare",
                                                 "sha512sum", "runClient", "arrival_road.py report")]
        self.assertEqual(sorted(order), order)
        for part in ("rm -", "upload-artifact"):
            self.assertNotIn(part, script)
        self.assertNotIn("arrivalroad", (arrival_why.REPO / "build.gradle").read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
