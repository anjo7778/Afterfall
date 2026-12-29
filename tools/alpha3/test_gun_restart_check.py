"""Offline checks for gun_restart_check.py on the small synthetic saves of the loot tests. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
import unittest
from unittest import mock

import gun_city_check
import gun_restart_check
import loot_persist_check
import test_loot_persist_check as loot
import test_save_check

REPO = Path(__file__).resolve().parents[2]
MODS = {"neoforge": "21.1.262", "zct_cities": "0.58.0", "tacz": "1.2.0", "lrtactical": "0.4.4", "afterfall": "0.1.0"}
FRESH, RELOADED = "minecraft:apple", "minecraft:golden_apple"
BLOOD = "lrtactical:consumable", {"Id": "lrtactical:blood_pack"}
# Names of the loot tests, with what they stand for here.
ITEMS = {"minecraft:emerald": (gun_city_check.GUN, {"GunId": "tacz:ak47"}),
         "minecraft:bread": (gun_city_check.AMMO, {"AmmoId": "tacz:762x39"}), FRESH: BLOOD, RELOADED: BLOOD}


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class GunRestartTest(unittest.TestCase):
    """The player takes three guns from one container and only looks into another, which may hold a blood pack."""

    def build(self, packs=(None, None, None), change=lambda story: None, mods=MODS):
        import nbtlib
        from nbtlib import Compound, Int, List, String

        def stack(name, count):
            kind, data = ITEMS.get(name, (name, {}))
            parts = {"minecraft:custom_data": Compound({key: String(value) for key, value in data.items()})}
            if name == RELOADED:
                parts["minecraft:max_stack_size"] = Int(2)
            return Compound({"id": String(kind), "count": Int(count), "components": Compound(parts)})

        def edit(story):
            for moment, (containers, _) in story.items():
                if (pack := packs[int(str(moment)[0]) - 1]) and moment != "1-fresh":
                    containers[loot.KEPT] = world.saves.items(("minecraft:bread", 1), (pack, 1))
            change(story)

        world = loot.LootTests()
        with mock.patch.object(test_save_check.SaveCheckTest, "stack", staticmethod(stack)):
            world.setUp()
            self.addCleanup(world.doCleanups)
            for values in world.unrolled.values():
                values["LootTable"] = String("zct:tier/rare/military")
            with mock.patch.object(loot_persist_check, "check", return_value=([], [])) as written:
                world.judge(edit)
        self.root = written.call_args.args[0]
        (self.root / "logs").mkdir()
        for number in (1, 2, 3):
            path = self.root / f"copies/{number}/level.dat"
            level = nbtlib.load(path)
            level["fml"]["LoadingModList"] = List[Compound](
                [Compound({"ModId": String(name), "ModVersion": String(version)}) for name, version in mods.items()])
            level["Data"]["DataPacks"]["Enabled"] = List[String]([String("vanilla")])
            level["Data"]["GameRules"] = Compound({"randomTickSpeed": String("0")})
            level.save(path, gzipped=True)
            (self.root / f"logs/part{number}.log").write_text("\n".join(f"AF_ZCT_SAVE {text}" for text in (
                "start scope=zct screen=x", f"ready pass={number} chunks=81", f"copied pass={number}",
                f"DONE pass={number}")), encoding="utf8")

    def assert_result(self, expected, *texts, exits=("0", "0", "0")):
        with (redirect_stdout(StringIO()) as out,
              mock.patch.multiple(gun_restart_check, SITE={}, BOXES=[test_save_check.BOX])):
            found = gun_restart_check.main(["judge", str(self.root), "--exits", *exits])
        self.assertEqual(expected, found, out.getvalue())
        for text in (*texts, "RELEASE: BLOCKED"):
            self.assertIn(text, out.getvalue())

    def test_exact_run_passes_but_is_no_release(self):
        self.build()
        self.assert_result(0, "GUN LOOT ACROSS RESTARTS: PASSED", "3x tacz:modern_kinetic_gun GunId tacz:ak47")

    def test_known_blood_pack_change_is_not_a_pass(self):
        self.build((FRESH, RELOADED, RELOADED))
        self.assert_result(3, "STRICT FAIL, known blood pack change Visit 2, loading", "NOT PASSED")

    def test_other_blood_pack_changes_fail(self):
        for packs in ((FRESH, RELOADED, FRESH), (FRESH, FRESH, RELOADED), (FRESH, None, None), (FRESH, RELOADED, None)):
            with self.subTest(packs):
                self.build(packs)
                self.assert_result(1, "GUN LOOT ACROSS RESTARTS: FAILED")

    def test_known_change_hides_no_loss(self):
        def lose_guns(story):
            story["2-loaded"][1] = [("minecraft:bread", 2)]

        self.build((FRESH, RELOADED, RELOADED), lose_guns)
        self.assert_result(1, "FAIL Visit 2, loading: player inventory changed")

    def test_wrong_profile_and_missing_process_fail(self):
        self.build(mods={**MODS, "create": "6.0.10"})
        self.assert_result(1, "FAIL Save 1: made with ['create']")
        self.build()
        (self.root / "logs/part2.log").unlink()
        self.assert_result(1, "FAIL Process 2: The log does not show one start", exits=("0", "1", "0"))


class GunRestartFilesTest(unittest.TestCase):
    def test_fixture_keeps_the_frozen_visits(self):
        frozen = (REPO / gun_restart_check.FROZEN).read_text(encoding="utf8")
        derived = gun_restart_check.derive(frozen)
        for pair in ("{}", "()"):
            self.assertEqual(derived.count(pair[0]), derived.count(pair[1]))
        for text in ("SEED = 7211L", f"PASSES = {gun_restart_check.PASSES};", '"AF_ZCT_SAVE start scope=zct screen={}"',
                     '"AF_ZCT_SAVE ready pass={} chunks={}"', '"AF_ZCT_SAVE copied pass={}"', '"AF_ZCT_SAVE DONE pass={}"',
                     'List.of("create", "sable",'):
            self.assertIn(text, derived)
        # As in the frozen file, no item, block or loot table is supplied.
        for text in ("setBlock", "setLootTable", "unpackLootTable", "setItem", "new ItemStack", "pass++"):
            self.assertNotIn(text, derived)
        with self.assertRaisesRegex(ValueError, "exactly once"):
            gun_restart_check.derive(derived)

    def test_run_is_hosted_pinned_and_has_no_data_pack(self):
        def read(name):
            return (REPO / f"tools/{name}").read_text(encoding="utf8")

        script, setup, gun = read("alpha3-gun-restart.sh"), read("alpha3-gun-restart.init.gradle"), read("alpha3-gun-check.sh")
        order = [script.index(text) for text in (
            "!= github-hosted", "neo_version=21.1.262", "gun_restart_check.py prepare", "--download --zct-only", "sha256sum -c",
            "sha512sum -c", "gradlew", "gun_restart_check.py judge", 'exit "$result"')]
        self.assertEqual(sorted(order), order)
        for kind in ("sha256sum", "sha512sum"):  # The same hashes as in the gun check.
            digest = script.split(f'{kind} -c - <<< "')[1].split()[0]
            self.assertIn(f"{kind} -c - <<< '{digest}", gun)
        self.assertNotIn("datapacks", script + setup)
        self.assertEqual(1, setup.count("srcDir"))


if __name__ == "__main__":
    unittest.main()
