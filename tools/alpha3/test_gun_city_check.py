"""Offline checks for the gun check on invented saves, logs and JARs. No game, Gradle or mod file is used."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import candidate_jar
import compare
import gun_city_check
import gun_jar
import loot_persist_check
import test_candidate_jar
import test_loot_persist_check
import test_save_check

REPO = Path(__file__).resolve().parents[2]
WARNING = "[WARN]: Found loot table element validation problem in {zct:a}.pools[0]: "


def read(name):
    return (REPO / name).read_text(encoding="utf8")


class SourceTests(unittest.TestCase):
    def test_fixture_and_judge_agree(self):
        source = read("src/guncity/java/dev/afterfall/GunCityCheck.java")
        seed, x, z = compare.SITES["military"]
        for text in (f"SEED = {seed}L;", f"SITE = new ChunkPos({x}, {z})", f"PASSES = {gun_city_check.PASSES};",
                     '"AF_ZCT_SAVE start scope=full screen={}"', '"AF_ZCT_SAVE ready pass={} chunks={}"',
                     '"AF_ZCT_SAVE copied pass={}"', '"AF_ZCT_SAVE DONE passes={}"', '"fresh" : "loaded"',
                     'record("opened"', 'record("left"', gun_city_check.GUN, gun_city_check.AMMO, 'endsWith("/military")'):
            self.assertIn(text, source)
        # Containers are only opened and shift-clicked. No item, block or loot table is supplied.
        for text in ("setBlock", "setLootTable", "unpackLootTable", "setItem", "loadWithComponents", "setUnsaved",
                     "new ItemStack"):
            self.assertNotIn(text, source)

    def test_scripts_stay_separate_and_hosted(self):
        script, setup = read("tools/alpha3-gun-check.sh"), read("tools/alpha3-gun.init.gradle")
        for text in ("!= github-hosted", "sha256sum -c", "sha512sum -c", "neoforge=21.1.262", "--simulated",
                     'gun_city_check.py "$root" --exit "$client"', "--log", "origin", "loader_check.py"):
            self.assertIn(text, script)
        for text in ("curl", "wget", "upload", "--pack"):
            self.assertNotIn(text, script.replace("Nothing is uploaded", ""))
        self.assertIn(candidate_jar.TRIAL, setup)
        self.assertEqual(1, setup.count("srcDir"))
        self.assertNotIn("datapacks", setup)
        self.assertNotIn("guncity", read("build.gradle"))
        self.assertNotIn("guncity", read("tools/alpha3-candidate.init.gradle"))

    def test_only_the_gun_fixture_joins_the_test_jar(self):
        jars = test_candidate_jar.CandidateTests()
        jars.setUp()
        self.addCleanup(jars.doCleanups)
        source = jars.repo / "src/guncity/java/dev/afterfall/GunCityCheck.java"
        source.parent.mkdir(parents=True)
        source.touch()
        candidate, target = jars.jar(jars.good.items()), jars.repo / "trial.jar"
        classes = jars.classes("Afterfall", "GunCityCheck", "GunCityCheck$Stage")
        with mock.patch.object(candidate_jar, "FIXTURES", gun_jar.FIXTURES):
            added = candidate_jar.make_trial(candidate, classes, target, jars.repo)
            self.assertEqual({f"dev/afterfall/{name}.class" for name in ("GunCityCheck", "GunCityCheck$Stage")}, set(added))
            jars.classes("CityStateCheck")
            with self.assertRaisesRegex(ValueError, "Unknown compiled class"):
                candidate_jar.make_trial(candidate, classes, jars.repo / "other.jar", jars.repo)
        self.assertEqual({"dev/afterfall/GunCityCheck"}, candidate_jar.sources(REPO, gun_jar.FIXTURES))

    def test_loot_faults_in_the_log(self):
        for line, expected in (("", (0, 0)), (WARNING + "Unknown loot table called zct:b", (1, 0)),
                               (WARNING + "Missing loot table used for container: zct:b", (1, 0)),
                               (WARNING + "Unreachable entry!", (0, 1)),
                               ("Couldn't read global loot modifier list neoforge:x in data pack y", (1, 0))):
            with self.subTest(line):
                failures, review = gun_city_check.check_tables(f"{line}\n{line}")
                self.assertEqual(expected, (len(failures), len(review)))
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            self.assertEqual(1, gun_city_check.main([folder, "--exit", "1"]))
        self.assertIn("none were compared", out.getvalue())


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class GunTests(unittest.TestCase):
    """The four containers of test_loot_persist_check.py as military ones. Emeralds become guns and bread ammunition."""

    ITEMS = {"minecraft:emerald": (gun_city_check.GUN, {"GunId": "tacz:ak47", "GunCurrentAmmoCount": "0"}),
             "minecraft:diamond": (gun_city_check.GUN, {"GunId": "tacz:ak47", "GunCurrentAmmoCount": "9"}),
             "minecraft:bread": (gun_city_check.AMMO, {"AmmoId": "tacz:762x39"})}

    def judge(self, change=lambda story: None, items=ITEMS):
        from nbtlib import Compound, Int, String

        def stack(name, count):
            kind, data = items.get(name, (name, {}))
            return Compound({"id": String(kind), "count": Int(count), "components": Compound({
                "minecraft:custom_data": Compound({key: String(value) for key, value in data.items()})})})

        world = test_loot_persist_check.LootTests()
        # The saves need the changed stacks from the start, so they replace the method while the story is set up.
        with mock.patch.object(test_save_check.SaveCheckTest, "stack", staticmethod(stack)):
            world.setUp()
            self.addCleanup(world.doCleanups)
            for values in world.unrolled.values():
                values["LootTable"] = String("zct:tier/rare/military")
            with mock.patch.object(loot_persist_check, "check") as write_only:
                world.judge(change)
        root, out = write_only.call_args.args[0], StringIO()
        scopes = {"full": {"loot": {}, "boxes": [test_save_check.BOX]}}
        with (mock.patch.multiple(gun_city_check, SCOPES=scopes, check_log=lambda log, code: ([], []),
                                  check_random_ticks=lambda root: ([], [])), redirect_stdout(out)):
            return *gun_city_check.judge(root, 0), out.getvalue()

    def test_exact_run_passes(self):
        failures, review, out = self.judge()
        self.assertEqual(([], []), (failures, review))
        self.assertIn("3x tacz:modern_kinetic_gun GunId tacz:ak47", out)
        self.assertNotIn("  gone:", out)

    def test_changed_gun_data_fails_and_is_shown(self):
        """The gun keeps its name and number. Only its stored ammunition differs in the second save."""
        def change(story):
            story[2][1] = [("minecraft:bread", 2), ("minecraft:diamond", 3)]

        failures, _, out = self.judge(change)
        self.assertTrue(any("Visit 2, save: player inventory" in failure for failure in failures), failures)
        self.assertIn("Gun mod items, visit 2, saved: 6\n  gone: 3x tacz:modern_kinetic_gun", out)

    def test_loot_without_guns_is_incomplete(self):
        failures, review, _ = self.judge(items={})
        self.assertEqual(([], 3), (failures, len(review)), review)
        self.assertIn("No opened military container held tacz:modern_kinetic_gun", review)

    def test_unknown_gun_ids_are_incomplete(self):
        failures, review, _ = self.judge(items={**self.ITEMS, "minecraft:emerald": (gun_city_check.GUN, {"Other": "x"})})
        self.assertEqual(([], 1), (failures, len(review)), review)
        self.assertIn("no readable GunId", review[0])


if __name__ == "__main__":
    unittest.main()
