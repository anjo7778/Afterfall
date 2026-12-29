"""Offline checks for same_save_guns.py on the small synthetic saves of the same-save tests. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
import unittest

import growth_control
import same_save_check
import same_save_guns
import test_same_save_check as same

REPO = Path(__file__).resolve().parents[2]
MODS = {"neoforge": "21.1.262", "zct_cities": "0.58.0", "tacz": "1.2.0", "lrtactical": "0.4.4", "afterfall": "0.1.0"}


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class SameSaveGunsTest(unittest.TestCase):
    def build(self, mods=MODS, packs=("vanilla", "mod_data"), **options):
        import nbtlib
        from nbtlib import Compound, List, String

        builder = same.SameSaveTest()
        self.addCleanup(builder.doCleanups)
        builder.build(**options)
        self.root = builder.root
        for place in ("copies/1", "copies/2", same.FINAL):
            level = nbtlib.load(self.root / place / "level.dat")
            level["fml"]["LoadingModList"] = List[Compound](
                [Compound({"ModId": String(name), "ModVersion": String(version)}) for name, version in mods.items()])
            level["Data"]["DataPacks"]["Enabled"] = List[String]([String(pack) for pack in packs])
            level.save(self.root / place / "level.dat", gzipped=True)

    def assert_result(self, expected, *texts):
        with redirect_stdout(StringIO()) as out:
            found = same_save_guns.main(["judge", str(self.root), "--exits", "0", "0", "0"])
        self.assertEqual(expected, found, out.getvalue())
        for text in (*texts, "RELEASE: BLOCKED", "guns in use"):
            self.assertIn(text, out.getvalue())

    def test_exact_save_passes_but_is_no_release(self):
        self.build()
        self.assert_result(0, "SAME SAVE WITH GUN MODS: PASSED", "Finished site chunks compared 81  changed blocks 0")

    def test_accepted_rules_still_apply(self):
        self.build(final={"blocks": {}})
        self.assert_result(1, "FAIL Step 2: 4096 blocks changed in finished chunks")
        self.build(carts=())
        self.assert_result(2, "INCOMPLETE No entities in the finished site chunks")

    def test_other_profile_or_missing_table_fails(self):
        for mods, packs, text in (({**MODS, "neoforge": "21.1.235"}, ("vanilla",), "FAIL Save 1: made with NeoForge 21.1.235"),
                                  ({**MODS, "create": "6.0.10"}, ("vanilla",), "FAIL Save 1: made with ['create']"),
                                  ({"neoforge": "21.1.262", "zct_cities": "0.58.0"}, ("vanilla",), "FAIL Save 1: made without ['tacz'"),
                                  (MODS, ("vanilla", "file/no-tacz"), "FAIL Save 1: has the data packs ['file/no-tacz']")):
            with self.subTest(text):
                self.build(mods, packs)
                self.assert_result(1, text)
        self.build()
        with (self.root / "logs/part2.log").open("a", encoding="utf8") as log:
            log.write("\nFound loot table element validation problem in {x}: Unknown loot table called zct:mods/tacz/epic_police")
        self.assert_result(1, "FAIL 1 loot tables lead to a missing table")


class SameSaveGunsFilesTest(unittest.TestCase):
    def test_fixture_changes_only_the_two_profile_conditions(self):
        frozen = (REPO / growth_control.FROZEN).read_text(encoding="utf8")
        accepted, derived = same_save_check.derive(frozen), same_save_guns.derive(frozen)
        self.assertEqual(2, len(set(accepted.splitlines()) - set(derived.splitlines())))
        self.assertEqual(derived.count("{"), derived.count("}"))
        for text in ("file/no-tacz", "zct-whole"):
            self.assertNotIn(text, derived)

    def test_run_is_hosted_pinned_and_has_no_data_pack(self):
        def read(name):
            return (REPO / f"tools/{name}").read_text(encoding="utf8")

        script, setup, gun = read("alpha3-same-save-guns.sh"), read("alpha3-same-save-guns.init.gradle"), read("alpha3-gun-check.sh")
        order = [script.index(text) for text in (
            "!= github-hosted", "neo_version=21.1.262", "same_save_guns.py prepare", "--download --zct-only", "sha256sum -c",
            "sha512sum -c", "gradlew", "cp -r", "same_save_guns.py judge", 'exit "$result"')]
        self.assertEqual(sorted(order), order)
        for kind in ("sha256sum", "sha512sum"):  # The same hashes as in the gun check.
            digest = script.split(f'{kind} -c - <<< "')[1].split()[0]
            self.assertIn(f"{kind} -c - <<< '{digest}", gun)
        self.assertNotIn("no-tacz", script + setup)
        options = [text[text.index("onboardAccessibility"):text.rindex("'''")] for text in (setup, read("alpha3-same-save.init.gradle"))]
        self.assertEqual(*options)


if __name__ == "__main__":
    unittest.main()
