import hashlib
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

from diagnose import PROFILES, boot, classify, download


BASE = "NeoForge 21.1.235 (neoforge)\nLaunching target 'forgeserver'\n"
LIBRARY = BASE + "CoroUtil 1.21.0-1.3.9 (coroutil)\n"
PAIR = LIBRARY + "Zombie Awareness 1.21.0-1.13.2 (zombieawareness)\n"
INVALID = ("[main/ERROR] Attempted to load class net/minecraft/client/server/IntegratedServer "
           "for invalid dist DEDICATED_SERVER\n")
MISSING = ("[main/WARN] @Mixin target net.minecraft.client.server.IntegratedServer was not found "
           "zombieawareness.mixins.json:MixinIntegratedServer from mod zombieawareness\n")


class StartupChecks(unittest.TestCase):
    def observe(self, log, profile="pair"):
        return classify(log, PROFILES[profile], "21.1.235")

    def test_both_controls(self):
        self.assertEqual("no-signature-observed", self.observe(BASE, "loader"))
        self.assertEqual("no-signature-observed", self.observe(LIBRARY, "library"))

    def test_dist_cleaner_and_missing_target_are_distinct(self):
        self.assertEqual("invalid-distribution", self.observe(PAIR + INVALID + MISSING))
        self.assertEqual("missing-client-target", self.observe(PAIR + MISSING))
        self.assertEqual("missing-client-target", self.observe(
            PAIR + "Error loading class: net/minecraft/client/server/IntegratedServer"))
        self.assertEqual("no-signature-observed", self.observe(PAIR))

    def test_reject_incomplete_or_contaminated_profiles(self):
        for log in [LIBRARY, PAIR + "(afterfall)", PAIR.replace("forgeserver", "forgeserverdev"),
                    PAIR.replace("21.1.235", "21.1.262"), PAIR.replace("(coroutil)", ""),
                    PAIR + "[main/ERROR] unexpected", PAIR + INVALID.replace("IntegratedServer", "Other")]:
            with self.subTest(log=log), self.assertRaises(ValueError):
                self.observe(log)
        with self.assertRaises(ValueError):
            self.observe(LIBRARY + MISSING, "library")

    def test_download_must_match_and_not_replace_evidence(self):
        with TemporaryDirectory() as tmp:
            source = Path(tmp) / "source"
            source.write_bytes(b"fixture")
            dest = source.with_name("dest")
            checksum = hashlib.sha256(b"fixture").hexdigest()
            self.assertEqual(dest, download(source.as_uri(), dest, checksum))
            with self.assertRaises(FileExistsError):
                download(source.as_uri(), dest, checksum)
            with self.assertRaises(ValueError):
                download(source.as_uri(), source.with_name("wrong"), "0" * 64)

    def test_independent_directories_and_settings_only(self):
        with TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "install/libraries").mkdir(parents=True)
            jars = {}
            for name in PROFILES["pair"]:
                jars[name] = root / f"{name}.jar"
                jars[name].write_bytes(b"fixture")
            logs = {"loader": BASE, "library": LIBRARY, "pair": PAIR + MISSING}

            def init(cwd, args, output, timeout):
                self.assertIn("--initSettings", args)
                self.assertFalse((cwd / "eula.txt").exists())
                self.assertEqual(set(PROFILES[cwd.name]), {p.stem for p in (cwd / "mods").iterdir()})
                (cwd / "server.properties").write_text("level-name=world\n")
                (cwd / "eula.txt").write_text("eula=false\n")
                output.write_text(logs[cwd.name])

            with patch("diagnose.run_java", init):
                for profile in PROFILES:
                    boot(root, "21.1.235", profile, jars)
                with self.assertRaises(FileExistsError):
                    boot(root, "21.1.235", "loader", jars)


if __name__ == "__main__":
    unittest.main()
