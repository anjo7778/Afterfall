"""Offline checks for gun_state_check.py. The rules themselves are covered by test_state_check.py. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import explore_limit_trial
import gun_state_check
import loot_limit_trial
import state_check

REPO = Path(__file__).resolve().parents[2]


def read(name):
    return (REPO / name).read_text(encoding="utf8")


class GunStateTest(unittest.TestCase):
    def test_fixture_differs_only_in_site_and_profile(self):
        frozen = read(gun_state_check.FROZEN)
        source = gun_state_check.derive(frozen)
        for text in ("SEED = 3770L;", "CENTER = new ChunkPos(201, -122);", "SITE = CENTER;", "start scope=zct", '"zct_cities", "tacz", "lrtactical"',
                     "GameType.SURVIVAL", "Infection.enabled() && !AfterfallConfig.PERSONNEL.get()", "Infection.expose(", 'recordState("loaded"'):
            self.assertEqual(1, source.count(text), text)
        for text in ("no-tacz", "scope=full", "TaCZ is not part"):
            self.assertNotIn(text, source)
        for old, new in gun_state_check.REPLACED:
            source = source.replace(new, old)
        self.assertEqual(frozen, source)
        with self.assertRaises(ValueError):
            gun_state_check.derive("")
        self.assertIn('Integer.getInteger("afterfall.gunPart", 0)', explore_limit_trial.derive(read(loot_limit_trial.FROZEN)))

    def test_the_site_lies_in_one_expected_district(self):
        size = int(read("src/main/java/dev/afterfall/District.java").split("SIZE = ")[1].split(";")[0])
        district = gun_state_check.LEDGER["Districts"][0]
        for chunk, name in ((gun_state_check.X, "X"), (gun_state_check.Z, "Z")):
            self.assertEqual({district[name]}, {(16 * (chunk + d) + 8) // size for d in (-2, 0, 2)})
        self.assertEqual((3, 13), (state_check.LEDGER["Districts"][0]["X"], state_check.LEDGER["Districts"][0]["Z"]))

    def test_judge_uses_the_submitted_rules_for_this_profile(self):
        seen, kept = {}, (state_check.SCOPES, state_check.LEDGER, state_check.check_log)

        def judge(root, code):
            seen.update(loot=state_check.SCOPES["full"]["loot"], ledger=state_check.LEDGER,
                        log=state_check.check_log("AF_ZCT_SAVE start scope=zct screen=title", code)[0])
            return [], list(review)

        for review, profile, crash, code in (([], [], False, 0), (["bulletin"], [], False, 2), ([], ["made without ['tacz']"], False, 1), ([], [], True, 1)):
            with (self.subTest((review, profile, crash)), TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out,
                  mock.patch.object(state_check, "judge", side_effect=judge),
                  mock.patch.object(gun_state_check.same_save_guns, "check_profile", return_value=profile)):
                root = Path(folder)
                for path in ("copies/1", "copies/2", "copies/3", "crash-reports"):
                    (root / path).mkdir(parents=True)
                for number in (1, 2, 3):
                    (root / f"copies/{number}/level.dat").touch()
                if crash:
                    (root / "crash-reports/one.txt").touch()
                self.assertEqual(code, gun_state_check.main(["judge", folder, "--exit", "0"]), out.getvalue())
            self.assertIn("RELEASE: BLOCKED", out.getvalue())
        self.assertEqual({"office": 18, "shop": 2}, seen["loot"])
        self.assertEqual(gun_state_check.LEDGER, seen["ledger"])
        self.assertFalse(any("one start with scope" in problem for problem in seen["log"]))
        self.assertEqual(kept, (state_check.SCOPES, state_check.LEDGER, state_check.check_log))  # The submitted check stays as it is.

    def test_script_and_build(self):
        script, setup = read("tools/alpha3-gun-state.sh"), read("tools/alpha3-gun-state.init.gradle")
        order = [script.index(text) for text in ("!= github-hosted", "neo_version=21.1.262", "gun_state_check.py prepare", "sha256sum", "sha512sum",
                                                 "xvfb-run", "gun_state_check.py judge")]
        self.assertEqual(sorted(order), order)
        for line in read("tools/alpha3-explore-places.sh").splitlines():
            if "https://cdn" in line or "sum -c" in line:
                self.assertIn(line, script)  # The same pinned files.
        for text in ("rm -", "upload-artifact", "no-tacz"):
            self.assertNotIn(text, script + setup)
        for text in ("alpha1Outbreak = true", "infection = true", "emergencyPersonnel = false"):
            self.assertIn(text, setup)
        self.assertNotIn("gun-state", read("build.gradle"))


if __name__ == "__main__":
    unittest.main()
