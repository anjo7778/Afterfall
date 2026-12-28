"""Offline checks with a small made-up JAR. No third-party file is read."""
from contextlib import redirect_stdout
import hashlib
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
import zipfile

import building_sources as sources

NAMES = [
    "data/zct/structure/city/small_house.nbt",
    "data/zct/structure/city/clinic_a.nbt",
    "data/zct/structure/base/warehouse.nbt",
    "data/zct/worldgen/structure/metro.json",
    "data/zct/tags/worldgen/structure/police_station.json",
    "data/zct/zct_cities/lot/fire_station.json",
    "data/zct/loot_table/tier/epic/police.json",
    "data/zct/tags/item/medical.json",
    "data/zct/readme.txt",
    "data/",
    "data/zct/structure/",
    "assets/zct/hospital.json",
    "mod/HospitalPlan.class",
]


class BuildingSourcesTest(unittest.TestCase):
    def test_words_are_not_matched_inside_other_words(self):
        for name, expected in (("small_house", "home"), ("warehouse", None), ("village_square", None),
                               ("police_station_2", "police"), ("fire_station", "fire"), ("firehouse", "fire"),
                               ("fireplace", None), ("Hospital", "hospital")):
            with self.subTest(name):
                _, found = sources.study([f"data/zct/structure/{name}.nbt"])
                self.assertEqual([(expected, "structure")] if expected else [], list(found))

    def test_registry_counts_and_candidates(self):
        counts, found = sources.study(NAMES)
        self.assertEqual({"structure": 3, "worldgen/structure": 1, "tags/worldgen/structure": 1, "zct_cities/lot": 1,
                          "loot_table": 1, "tags/item": 1, "(no folder)": 1}, dict(counts))
        self.assertEqual({("home", "structure"): ["zct:city/small_house"],
                          ("hospital", "structure"): ["zct:city/clinic_a"],
                          ("police", "tags/worldgen/structure"): ["zct:police_station"],
                          ("fire", "zct_cities/lot"): ["zct:fire_station"]}, found)
        lines = sources.report(counts, found)
        self.assertIn("Structures registered with Minecraft 1, structure files 3", lines)
        self.assertNotIn("class", " ".join(lines))
        self.assertNotIn("zct:tier/epic/police", " ".join(lines))

    def test_long_lists_are_cut_but_the_total_is_shown(self):
        lines = sources.report(*sources.study([f"data/zct/structure/house_{i:02}.nbt" for i in range(30)]))
        self.assertIn("Candidate ids for home 30", lines)
        self.assertIn("  structure 30, first 25", lines)
        self.assertEqual(25, sum("zct:house_" in line for line in lines))
        self.assertIn("Candidate ids for police 0", lines)

    def test_only_the_pinned_jar_is_listed_and_nothing_inside_is_opened(self):
        with TemporaryDirectory() as folder:
            path, out = Path(folder, "zct.jar"), StringIO()
            with zipfile.ZipFile(path, "w") as jar:
                for name in NAMES:
                    jar.writestr(name, "")
            digest = hashlib.sha256(path.read_bytes()).hexdigest()
            with patch.object(zipfile.ZipFile, "open", side_effect=AssertionError("A file in the JAR was opened")), \
                    redirect_stdout(out):
                self.assertEqual(1, sources.main([str(path)]))
                self.assertEqual("FAIL zct.jar is not the pinned zct_cities-0.58.0.jar\n", out.getvalue())
                with patch.dict(sources.BASE, {sources.JAR: digest}):
                    self.assertEqual(0, sources.main([str(path)]))
            self.assertIn("Data files 9 in 7 registries", out.getvalue())


if __name__ == "__main__":
    unittest.main()
