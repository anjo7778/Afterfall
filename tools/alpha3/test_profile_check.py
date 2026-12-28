"""Offline checks for unexpected generator or mod changes, on invented saves, JARs and settings. No game runs."""
from contextlib import redirect_stdout
import hashlib
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import profile_check
import save_check
import test_save_check

GOOD = '# comment\n[worldgen]\n\tgenerateCities = true\n\twarmupRadius = 2500\n\tgenerateVehicles = true\n\tother = 1\n'
PINS = {"zct.jar": hashlib.sha256(b"zct").hexdigest(), "sable.jar": hashlib.sha512(b"sable").hexdigest()}


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class SavedProfileTests(unittest.TestCase):
    """Cases of the existing rule in save_check.py that had no test: the same seed and mod names, but another profile."""

    def test_generator_and_mod_changes_across_a_reopen_fail(self):
        import nbtlib
        from nbtlib import Compound, String

        saves = test_save_check.SaveCheckTest()
        saves.setUp()
        self.addCleanup(saves.doCleanups)

        def level(name, generator="minecraft:noise", versions=(("zct_cities", "0.58.0"), ("create", "6.0.10"))):
            world = saves.world(name, mods=[mod for mod, _ in versions])
            data = nbtlib.load(world / "level.dat")
            data["Data"]["WorldGenSettings"]["dimensions"] = Compound({"minecraft:overworld": Compound({
                "generator": Compound({"type": String(generator)})})})
            for entry, (_, version) in zip(data["fml"]["LoadingModList"], versions):
                entry["ModVersion"] = String(version)
            data.save(world / "level.dat", gzipped=True)
            return world

        def problems(world):
            with redirect_stdout(StringIO()):
                return save_check.check_level(first, world)

        first = level("first")
        self.assertEqual([], problems(level("same")))
        for name, changed, text in (
                ("generator", {"generator": "example:other"}, "World generation settings changed"),
                ("version", {"versions": (("zct_cities", "0.58.1"), ("create", "6.0.10"))}, "Mod list changed: ['zct_cities']"),
                ("removed", {"versions": (("zct_cities", "0.58.0"),)}, "Mod list changed: ['create']")):
            with self.subTest(name):
                self.assertEqual([text], problems(level(name, **changed)))


class ProfileTests(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.base = Path(folder.name)

    def folder(self, name, config=GOOD, **jars):
        root = self.base / name
        (root / "mods").mkdir(parents=True)
        for jar, data in {"zct": b"zct", "sable": b"sable", **jars}.items():
            if data is not None:
                (root / "mods" / f"{jar}.jar").write_bytes(data)
        if config is not None:
            (root / "config").mkdir()
            (root / profile_check.CONFIG).write_text(config, encoding="utf8")
        return root

    def run_check(self, *arguments):
        with mock.patch.object(profile_check, "pins", return_value=PINS), redirect_stdout(StringIO()) as out:
            return profile_check.main([str(argument) for argument in arguments]), out.getvalue()

    def test_one_folder(self):
        for name, folder, code, text in (
                ("exact", {}, 0, "PASS"),
                ("same name, other content", {"zct": b"new"}, 1, "zct.jar does not match its pinned hash"),
                ("mod missing", {"sable": None}, 1, "sable.jar is missing"),
                ("mod added", {"more": b"x"}, 1, "more.jar is not part of the profile"),
                ("vehicles off", {"config": GOOD.replace("Vehicles = true", "Vehicles = false")}, 1, "generateVehicles is [False]"),
                ("setting gone", {"config": GOOD.replace("warmupRadius", "radius")}, 2, "warmupRadius was not found"),
                ("no settings", {"config": None}, 2, "settings are unknown"),
                ("broken settings", {"config": "a ="}, 1, "could not be read")):
            with self.subTest(name):
                result, out = self.run_check(self.folder(name, **folder))
                self.assertEqual(code, result, out)
                self.assertIn(text, out)

    def test_extra_and_own_files(self):
        root = self.folder("guns", tacz=b"tacz", own=b"test copy")
        digest = hashlib.sha256(b"tacz").hexdigest()
        self.assertEqual(0, self.run_check(root, "--extra", f"tacz.jar={digest}", "--own", "own.jar")[0])
        self.assertEqual(1, self.run_check(root, "--extra", f"tacz.jar={digest}")[0])
        self.assertEqual(1, self.run_check(root, "--extra", f"tacz.jar={'0' * 64}", "--own", "own.jar")[0])
        (root / "mods/own.jar").unlink()
        self.assertEqual(1, self.run_check(root, "--extra", f"tacz.jar={digest}", "--own", "own.jar")[0])

    def test_two_folders(self):
        """Order and comments may differ. Any other setting must be equal, also one without a known value."""
        first = self.folder("first")
        lines = GOOD.splitlines()
        same = self.folder("same", "\n".join([lines[1], *reversed(lines[2:])]))
        self.assertEqual(0, self.run_check(first, same)[0])
        for name, config in (("changed", GOOD.replace("other = 1", "other = 2")), ("absent", GOOD.replace("\tother = 1\n", ""))):
            with self.subTest(name):
                code, out = self.run_check(first, self.folder(name, config))
                self.assertEqual(1, code, out)
                self.assertIn("ZCT setting worldgen.other differs", out)

    def test_real_pins_are_the_seven_profile_files(self):
        found = profile_check.pins()
        self.assertEqual(7, len(found))
        self.assertIn("Steam_Rails-1.8.1+neoforge-mc1.21.1.jar", found)
        self.assertEqual({64, 128}, {len(digest) for digest in found.values()})


if __name__ == "__main__":
    unittest.main()
