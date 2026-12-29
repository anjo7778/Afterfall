"""Offline check of the wiring of the chute guard trial with the whole ZCT mod list. No game, Gradle or download is used."""
from pathlib import Path
import re
import unittest

import chute_full_fixture as fixture
import chute_pack_check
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


class FixtureTests(unittest.TestCase):
    def test_only_the_start_changes(self):
        frozen = (TOOLS.parent / chute_pack_jar.CHECK / fixture.NAME).read_text(encoding="utf8")
        derived = fixture.derive(frozen)
        # Taking the three changes back gives the frozen file, so every later step, limit and record is the same.
        restored = derived
        for old, new in fixture.REPLACED:
            self.assertEqual(1, restored.count(new))
            restored = restored.replace(new, old)
        self.assertEqual(frozen, restored)
        with self.assertRaises(ValueError):
            fixture.derive(derived)
        # The same screen as in the accepted gun trial, and no other one.
        accepted = (TOOLS.parent / "src/guncity/java/dev/afterfall/GunCityCheck.java").read_text(encoding="utf8")
        line = f'private static final String PROFILE_SCREEN = "{fixture.PROFILE_SCREEN}";'
        for source in (accepted, derived):
            self.assertIn(line, source)
            self.assertIn("client.screen instanceof TitleScreen || screenName(client).equals(PROFILE_SCREEN)", source)
        for text in ("catch", "setScreen(", "mouseClicked", "keyPressed", "import com.jamjoy"):
            self.assertNotIn(text, derived)

    def test_the_copy_replaces_the_frozen_check_only_in_this_trial(self):
        script, setup = ((TOOLS / name).read_text(encoding="utf8")
                         for name in ("alpha3-chute-full.sh", "alpha3-chute-full-fixture.init.gradle"))
        order = [script.index(text) for text in ("alpha3/chute_full_fixture.py\n", "-I tools/alpha3-chute-pack.init.gradle",
                                                 "-I tools/alpha3-chute-full-fixture.init.gradle", "./gradlew")]
        self.assertEqual(sorted(order), order)
        self.assertIn(f"'{fixture.DERIVED}'", setup)
        self.assertIn(f"'{fixture.NAME}'", setup)
        create_only = (TOOLS / "alpha3-chute-pack.sh").read_text(encoding="utf8")
        self.assertNotIn("chute-full", create_only)
        # The added line is no record that the judge counts.
        self.assertEqual([], chute_pack_check.EVENT.findall(f"AF_CHUTE_PACK start screen={fixture.PROFILE_SCREEN} distance=8"))


if __name__ == "__main__":
    unittest.main()
