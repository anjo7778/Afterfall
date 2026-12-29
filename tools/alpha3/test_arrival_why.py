"""Offline checks for arrival_why.py and the text of src/arrivalwhy. StreetReasonsCheck.java tests the sums themselves."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import re
from tempfile import TemporaryDirectory
import unittest

import arrival_why
from test_arrival_seed import log, measured

FOLDER = arrival_why.REPO / "src/arrivalwhy"


def why(**changed):
    row = {"lanes": 9000, "not_gray": 8900, "not_level": 60, "level": 40, **dict.fromkeys(arrival_why.RULES, 0), "fits": 0, "turned": 0,
           "closest": 30, "same_elevation": "true"} | changed
    return "\n[Server thread/INFO] AF_SEED_WHY " + " ".join(f"{name}={value}" for name, value in row.items())


class ReasonsTest(unittest.TestCase):
    def report(self, text, code=0):
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            (Path(folder) / "logs").mkdir()
            (Path(folder) / "logs/seed-2001.log").write_text(text, encoding="utf8")
            found = arrival_why.main(["report", folder, f"2001:{code}"])
        return found, out.getvalue()

    def test_each_reason_is_named(self):
        strict = log(2001, measured(0))
        for wanted, changed in (("another material", {"not_gray": 9000, "not_level": 0, "level": 0, "closest": -1}), ("never six level", {"not_level": 100, "level": 0}),
                                ("30 of 166 cells wrong. Broken by every lane: ['light_plus_8', 'andesite_far']", {"light_plus_8": 40, "andesite_far": 40, "not_open": 7}),
                                ("no single rule", {"light_plus_8": 39}), ("mirrored", {"turned": 2}), ("A street fits", {"fits": 1})):
            with self.subTest(wanted):
                code, out = self.report(strict + why(**changed))
                self.assertEqual(0, code, out)
                self.assertIn(wanted, out)
                self.assertIn("strict verdict NONE", out)

    def test_missing_sums_and_failed_runs(self):
        for expected, text, code in ((2, log(2001, "no_city"), 0), (2, log(2001, measured(0)) + "\nAF_SEED_WHY unloaded", 0), (1, log(2001, measured(0)) + why(), 1),
                                     (2, log(2001, measured(0)) + why(level=41), 0), (2, log(2001, measured(0)) + why() * 2, 0)):
            with self.subTest((expected, text[-40:])):
                self.assertEqual(expected, self.report(text, code)[0])


class ReasonsFilesTest(unittest.TestCase):
    def test_same_rules_and_only_one_line_more(self):
        text = (FOLDER / "java/dev/afreach/StreetReasons.java").read_text(encoding="utf8")
        street = (arrival_why.REPO / "src/arrivalcity/java/dev/afreach/ResidentStreet.java").read_text(encoding="utf8")
        known = re.findall(r"new Strip\(Ground\.(\w+), (-?\d+), (-?\d+), (-?\d+)\)", street)
        self.assertEqual(7, len(known))
        self.assertEqual(known, re.findall(r"\{ResidentStreet\.Ground\.(\w+), (-?\d+), (-?\d+), (-?\d+)\}", text))
        self.assertEqual(list(arrival_why.RULES), re.findall(r'"(\w+)"', text[text.index("RULES = {"):text.index("/** Step along")]))
        self.assertNotIn("net.minecraft", text)
        source = arrival_why.SOURCE.read_text(encoding="utf8")
        self.assertEqual(source.replace(arrival_why.BEFORE, arrival_why.AFTER), arrival_why.derived(source))
        with self.assertRaises(ValueError):
            arrival_why.derived("")

    def test_script(self):
        script = (FOLDER / "arrival-why.sh").read_text(encoding="utf8")
        pinned = [line for line in (arrival_why.REPO / "src/arrivalseed/arrival-seed.sh").read_text(encoding="utf8").splitlines()
                  if "https://cdn" in line or "sum -c" in line]
        self.assertEqual(4, len(pinned))
        for line in pinned:
            self.assertIn(line, script)
        self.assertIn("for seed in 2001 2002 2003; do", script)
        order = [script.index(part) for part in ("!= github-hosted", "javac", "arrival_why.py prepare", "sha512sum", "runClient", "arrival_why.py report")]
        self.assertEqual(sorted(order), order)
        for part in ("rm -", "upload-artifact", "3770"):
            self.assertNotIn(part, script)


if __name__ == "__main__":
    unittest.main()
