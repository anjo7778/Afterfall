"""Offline checks for the wiring of the fuel recorder. They read source text only, so the recorder itself is not tested."""
import re
import unittest

import candidate_jar
import fuel_record_jar
import reopen_check

SOURCE = "src/fuelrecord/java/dev/afterfall/EngineFuelRecorder.java"


def read(name):
    return (candidate_jar.REPO / name).read_text(encoding="utf8")


class RecorderTests(unittest.TestCase):
    def test_records_fit_the_ledger(self):
        """The ledger's own test allows no other file to import it, so its line format is repeated here."""
        source = read(SOURCE)
        self.assertIn('"AF_FUEL_LEDGER pass={} when={} time={} pos={},{},{} burn={} items={} ticking={}"', source)
        for word in ('"loaded"', '"sample"', '"unloaded"', '"held"', '"absent"', '"none"', f'"{reopen_check.ENGINE}"'):
            self.assertIn(word, source)
        boxes = [tuple(map(int, box.split(","))) for box in re.findall(r"new BoundingBox\(([^)]+)\)", source)]
        self.assertEqual(reopen_check.SCOPES["full"]["boxes"], boxes)

    def test_it_only_reads(self):
        source = read(SOURCE)
        for text in ("setUnsaved", "setChanged", "setBlock", "loadWithComponents", "loadCustomOnly", "getChunkSource", "Ticket",
                     "setCanceled", ".put(\"", "catch"):
            self.assertNotIn(text, source)

    def test_it_joins_a_run_by_two_replacements(self):
        """The commands in the handoff change exactly these two places of the submitted script."""
        script = read("tools/alpha3-chute-watch.sh")
        for text in ("-I tools/alpha3-chute-watch.init.gradle)", "tools/alpha3/chute_watch_jar.py"):
            self.assertEqual(1, script.count(text), text)
        self.assertEqual(1, read("tools/alpha3-fuel-record.init.gradle").count("srcDir"))
        self.assertEqual({f"dev/afterfall/{name}" for name in (
            "GunCityCheck", "StackLimitWatch", "BloodPackReload", "ClientChuteWatch", "EngineFuelRecorder")},
            candidate_jar.sources(candidate_jar.REPO, fuel_record_jar.FIXTURES))
        for name in ("build.gradle", "tools/alpha3-gun.init.gradle", "tools/alpha3-candidate.init.gradle",
                     "tools/alpha3-chute-watch.sh"):
            self.assertNotIn("fuelrecord", read(name))


if __name__ == "__main__":
    unittest.main()
