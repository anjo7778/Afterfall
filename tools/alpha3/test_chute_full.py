"""Offline check of the wiring of the chute guard trial with the whole ZCT mod list. No game, Gradle or download is used."""
from pathlib import Path
import re
import unittest

import chute_pack_jar
import profile_check

TOOLS = Path(__file__).parents[1]


class FullProfileTests(unittest.TestCase):
    def test_it_reuses_the_submitted_trial_and_only_adds_mods(self):
        script, setup = ((TOOLS / name).read_text(encoding="utf8") for name in ("alpha3-chute-full.sh", "alpha3-chute-full.init.gradle"))
        self.assertIn("!= github-hosted", script)
        # In the other order the packaged trial would find foreign mods and stop.
        self.assertIn("-I tools/alpha3-chute-full.init.gradle -I tools/alpha3-chute-pack.init.gradle", script)
        for text in ('chute_pack_check.py "$log" "$client"', 'chute_pack_jar.py origin "$root/logs/latest.log"', "profile_check.py"):
            self.assertIn(text, script)
        for text in ("srcDir", "options.txt", "MOD_CLASSES", "archiveClassifier"):
            self.assertNotIn(text, setup)
        # Seven pinned files with Create, plus the two gun mods, minus Create itself.
        self.assertIn(f"others.size() != {len(profile_check.pins()) + 2 - 1} ", setup)
        for text in (script, setup):
            self.assertIn(chute_pack_jar.TRIAL, text)
        # The two gun mods have the same hashes as in the accepted gun trial.
        accepted = (TOOLS / "alpha3-zct-chute-guard.sh").read_text(encoding="utf8")
        hashes = re.findall(r"^(?:tacz|lrtactical)=([0-9a-f]+)$", script, re.MULTILINE)
        self.assertEqual([64, 128], [len(value) for value in hashes])
        for value in hashes:
            self.assertIn(f"<<< '{value}  build-inputs/", accepted)


if __name__ == "__main__":
    unittest.main()
