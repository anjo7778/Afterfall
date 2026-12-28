"""Offline checks for loader_check.py and the separate 21.1.262 trial. The saves are invented and no game runs."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import loader_check

REPO = Path(__file__).resolve().parents[2]


class LoaderTests(unittest.TestCase):
    @unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
    def test_every_save_must_name_the_version(self):
        from nbtlib import Compound, File, List, String

        new, old = ({"neoforge": version, "afterfall": "1"} for version in ("21.1.262", "21.1.235"))
        for name, saves, code, text in (
                ("right loader", [new, new, new], 0, "PASS all saves"),
                ("override ignored", [old, old, old], 6, "Save 1 was made with NeoForge 21.1.235, expected 21.1.262"),
                ("changed between visits", [new, new, old], 6, "Save 3 was made with NeoForge 21.1.235"),
                ("no mod list", [new, {}, new], 6, "Save 2 was made with NeoForge None"),
                ("no Afterfall", [new, {"neoforge": "21.1.262"}, new], 6, "Save 2 was made without Afterfall"),
                ("missing save", [new, new], 6, "Save 3 is missing")):
            with self.subTest(name), TemporaryDirectory() as folder:
                for number, mods in enumerate(saves, 1):
                    copy = Path(folder) / "copies" / str(number)
                    copy.mkdir(parents=True)
                    listed = [Compound({"ModId": String(mod), "ModVersion": String(version)}) for mod, version in mods.items()]
                    File({"fml": Compound({"LoadingModList": List[Compound](listed)})}, gzipped=True).save(copy / "level.dat")
                with redirect_stdout(StringIO()) as out:
                    self.assertEqual(code, loader_check.main([folder, "--neoforge", "21.1.262"]), out.getvalue())
                self.assertIn(text, out.getvalue())
                self.assertEqual(code == 0, "PASS" in out.getvalue())

    def test_trial_is_separate_and_keeps_the_baseline(self):
        def read(name):
            return (REPO / name).read_text(encoding="utf8")

        self.assertIn("\nneo_version=21.1.235\n", read("gradle.properties"))
        script = read("tools/alpha3-candidate-262.sh")
        for text in ("!= github-hosted", "neoforge=21.1.262", "export ORG_GRADLE_PROJECT_neo_version=$neoforge",
                     'bash tools/alpha3-candidate-trial.sh "$@" || trial=$?', "loader_check.py build/alpha3StateCheck"):
            self.assertIn(text, script)
        self.assertNotIn("bash tools/alpha3-candidate-jar.sh", script)  # The candidate is built on the baseline only.
        for name in ("tools/alpha3-candidate-jar.sh", "tools/alpha3-candidate-trial.sh", "tools/alpha3-candidate.init.gradle",
                     "tools/alpha3-candidate-trial.init.gradle"):
            self.assertNotIn("21.1.262", read(name))


if __name__ == "__main__":
    unittest.main()
