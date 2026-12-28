"""Offline checks for reopen_check.py. The saves are synthetic and no game files are read."""
from contextlib import redirect_stdout
import hashlib
from importlib.util import find_spec
from io import BytesIO, StringIO
from pathlib import Path
import shutil
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import compare
import reopen_check
import vehicle_profile

SOURCE = Path(__file__).resolve().parents[2] / "src/reopen/java/dev/afterfall/ReopenCheck.java"
START = "[Render thread/INFO]: AF_ZCT_SAVE start scope=full screen=net.minecraft.TitleScreen"
ENGINES = ((1830, 68, 6884), (1832, 68, 6884))  # Inside the vehicle box.


def fuel(number, *rows, pos=ENGINES[0]):
    """Log lines of one engine during one visit, from (time, BurnTime) rows."""
    return [f"[Server thread/INFO]: AF_ZCT_SAVE fuel pass={number} when={when} time={time} "
            f"pos={','.join(map(str, pos))} burn={burn}" for when, (time, burn) in zip(("loaded", "ready", "held"), rows)]


LOG = "\n".join([START] + [line for n in (1, 2, 3) for line in (f"[Server thread/INFO]: AF_ZCT_SAVE ready pass={n} chunks=81",
                                                      f"[Render thread/INFO]: AF_ZCT_SAVE copied pass={n}")]
                + [line for n in (1, 2, 3) for pos in ENGINES
                   for line in fuel(n, (1000, 900.0), (1010, 900.0), (1210, 900.0), pos=pos)]
                + ["[Render thread/INFO]: AF_ZCT_SAVE DONE passes=3"])
GLUE = (1830.5, 70.0, 6890.5)


class LogTests(unittest.TestCase):
    def test_complete_run(self):
        self.assertEqual(([], []), reopen_check.check_log(LOG, 0))
        narrator = LOG + "\n[Render thread/ERROR]: Error while loading the narrator"
        self.assertEqual(([], []), reopen_check.check_log(narrator, 0))

    def test_failures(self):
        rollback = "[main/ERROR]: Rolling back to VANILLA state"
        for name, log, code, text in (
                ("exit", LOG, 1, "exited with 1"),
                ("glue", LOG + "\n[Worker/WARN]: Skipping Entity with id simulated:honey_glue", 0, "lost content"),
                ("loot", LOG + "\n[Worker/ERROR]: Couldn't parse element zct:mods/x", 0, "lost content"),
                ("chunks", LOG.replace("pass=2 chunks=81", "pass=2 chunks=80"), 0, "ready pass=2"),
                ("copy", LOG.replace("copied pass=3", ""), 0, "copied pass=3"),
                ("scope", LOG.replace("scope=full", "scope=zct"), 0, "one start with scope full"),
                ("end", LOG.replace("DONE", ""), 0, "did not finish")):
            with self.subTest(name):
                failures, review = reopen_check.check_log(log, code)
                self.assertEqual((1, []), (len(failures), review), failures)
                self.assertIn(text, failures[0])
        self.assertIn("registration failed", " ".join(reopen_check.check_log(rollback, 1)[0]))

    def test_baseline_excuses_only_absent_mods(self):
        log = LOG.replace("scope=full", "scope=zct")
        for line, failed in (("[Worker/WARN]: Skipping Entity with id simulated:honey_glue", False),
                             ("[Worker/ERROR]: Tried to load invalid item: 'Unknown registry key: create:cogwheel'", False),
                             ("[Worker/WARN]: Skipping Entity with id zct_cities:thing", True),
                             ("[Worker/ERROR]: Couldn't parse element zct:mods/create - create:cogwheel", True)):
            with self.subTest(line), redirect_stdout(StringIO()) as out:
                failures, review = reopen_check.check_log(f"{log}\n{line}", 0, "zct")
                self.assertEqual((int(failed), []), (len(failures), review), failures)
                self.assertEqual(not failed, "absent on purpose" in out.getvalue())
                # The full profile never excuses any of them.
                self.assertEqual(1, len(reopen_check.check_log(f"{LOG}\n{line}", 0, "full")[0]))

    def test_unknown_error_is_not_a_pass(self):
        failures, review = reopen_check.check_log(LOG + "\n[Render thread/ERROR]: Something new", 0)
        self.assertEqual([], failures)
        self.assertIn("Something new", review[0])

    def test_unset_graphics_profile_is_reported(self):
        for screen, noted in ((reopen_check.PROFILE_SCREEN, True), ("net.minecraft.TitleScreen", False)):
            with redirect_stdout(StringIO()) as out:
                result = reopen_check.check_log(LOG.replace("net.minecraft.TitleScreen", screen), 0)
            self.assertEqual(([], []), result)
            self.assertEqual(noted, "No graphics profile was chosen" in out.getvalue())

    def test_missing_run_fails(self):
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            self.assertEqual(1, reopen_check.main([folder, "--scope", "zct", "--exit", "1"]))
        self.assertIn("did not start", out.getvalue())
        self.assertIn("none were compared", out.getvalue())

    def test_game_fixture_agrees(self):
        source = SOURCE.read_text(encoding="utf8")
        for text in ('"AF_ZCT_SAVE ready pass={} chunks={}"', '"AF_ZCT_SAVE copied pass={}"',
                     '"AF_ZCT_SAVE DONE passes={}"', f"PASSES = {reopen_check.PASSES};", "RADIUS = 4;",
                     "else recordDataPacks(server);", "data.setDataConfiguration(", '"file/no-tacz"',
                     '"AF_ZCT_SAVE start scope={} screen={}"', f'"{reopen_check.PROFILE_SCREEN}"',
                     '"AF_ZCT_SAVE fuel pass={} when={} time={} pos={},{},{} burn={}"', 'fuel("loaded"',
                     'siteFuel("ready"', 'siteFuel("held"', f'"{reopen_check.ENGINE}"',
                     "SEED = ZCT_ONLY ? {}L : {}L;".format(*(compare.SITES[reopen_check.SCOPES[scope]["site"]][0]
                                                            for scope in ("zct", "full")))):
            self.assertIn(text, source)
        self.assertEqual((2 * 4 + 1) ** 2, reopen_check.CHUNKS)


class FuelTests(unittest.TestCase):
    """One engine and one reopen. The first save holds BurnTime 900 at tick 1000."""

    def judge(self, rows, after, least=1):
        pos = ENGINES[0]
        with redirect_stdout(StringIO()):
            return reopen_check.check_fuel("\n".join(fuel(2, *rows)), [{pos: (1000, 900.0)}, {pos: after}], least)

    def test_fuel_used_while_running_passes(self):
        burning = (1005, 900.0), (1150, 755.0), (1350, 555.0)
        for name, rows, after in (
                ("running", burning, (1400, 505.0)),
                ("idle", ((1005, 900.0), (1150, 900.0), (1350, 900.0)), (1400, 900.0)),
                ("chunk saved early", burning, (1100, 805.0)),
                ("chunk not saved again", burning, (1000, 900.0)),
                ("saved in the middle of a tick", burning, (1350, 556.0)),
                ("loaded in the middle of a tick", ((1005, 900.0), (1005, 899.0), (1205, 699.0)), (1206, 698.0))):
            with self.subTest(name):
                self.assertEqual(([], []), self.judge(rows, after))

    def test_reset_and_lost_fuel_fail(self):
        for name, rows, after, text in (
                ("reset by the reopen", ((1005, 1000.0), (1150, 855.0), (1350, 655.0)), (1400, 605.0), "loaded with 1000.0"),
                ("lost by the reopen", ((1005, 0.0), (1150, 0.0), (1350, 0.0)), (1400, 0.0), "loaded with 0.0"),
                ("small loss by the reopen", ((1005, 899.0), (1150, 754.0), (1350, 554.0)), (1400, 504.0), "loaded with 899.0"),
                ("reset while running", ((1005, 900.0), (1150, 755.0), (1350, 1600.0)), (1400, 1550.0), "rose from 755.0 to 1600.0"),
                ("lost while running", ((1005, 900.0), (1150, 755.0), (1350, 100.0)), (1400, 50.0), "lost 655.0 BurnTime in 200 ticks"),
                ("lost by the save", ((1005, 900.0), (1150, 755.0), (1350, 555.0)), (1350, 0.0), "lost 555.0 BurnTime in 0 ticks")):
            with self.subTest(name):
                failures, review = self.judge(rows, after)
                self.assertEqual((1, []), (len(failures), review), failures)
                self.assertIn(text, failures[0])

    def test_missing_fuel_evidence_is_incomplete(self):
        rows = (1005, 900.0), (1150, 755.0), (1350, 555.0)
        for name, seen, after, least, count in (("no last sample", rows[:2], (1400, 505.0), 1, 2),
                                                ("no value", (*rows[:2], (1350, "absent")), (1400, 505.0), 1, 2),
                                                ("not in the save", rows, (1400, None), 1, 2),
                                                ("too few engines", rows, (1400, 505.0), 2, 1)):
            with self.subTest(name):
                failures, review = self.judge(seen, after, least)
                self.assertEqual(([], count), (failures, len(review)), review)


class DownloadTests(unittest.TestCase):
    """No network. The download is replaced by local bytes."""

    def test_baseline_stages_only_zct_and_checks_the_hash(self):
        name, data = "zct_cities-0.58.0.jar", b"not a real jar"
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()), \
                patch.object(vehicle_profile, "urlopen", side_effect=lambda *_, **__: BytesIO(data)) as fetch:
            root = Path(folder)
            with self.assertRaisesRegex(ValueError, "Unexpected base JAR"):
                vehicle_profile.stage(root, root / "bad", True, zct_only=True)
            self.assertFalse((root / "bad").exists())
            with patch.dict(vehicle_profile.BASE, {name: hashlib.sha256(data).hexdigest()}):
                vehicle_profile.stage(root, root / "good", True, zct_only=True)
                with self.assertRaises(FileNotFoundError):
                    vehicle_profile.stage(root, root / "offline", zct_only=True)
            self.assertEqual([name], [path.name for path in (root / "good/mods").iterdir()])
            self.assertEqual({vehicle_profile.CURSEFORGE[name]}, {call.args[0].full_url for call in fetch.mock_calls})
        with self.assertRaisesRegex(ValueError, "no add-ons"):
            vehicle_profile.verified_jars(Path("none"), simulated=True, zct_only=True)
        for file, url in vehicle_profile.CURSEFORGE.items():
            self.assertTrue(url.startswith("https://mediafilez.forgecdn.net/files/") and url.endswith("/" + file))


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class SaveTests(unittest.TestCase):
    def setUp(self):
        import test_world_checks

        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.builder = test_world_checks.WorldCheckTests()
        self.builder.root = self.root
        (self.root / "logs").mkdir()
        (self.root / "logs/latest.log").write_text(LOG, encoding="utf8")

    def copy(self, number, *, change=None, glue=(GLUE,), stairs=None, without=None, burn=900):
        """One copy of the base with its 29 loot barrels, vehicle parts, two engines and glue."""
        from nbtlib import Compound, Double, File, Int, IntArray, List, Long, String
        import test_save_check

        parts = self.builder.vehicles()
        parts |= {f"engine{i}": self.builder.entity(pos, reopen_check.ENGINE, BurnTime=Int(burn))
                  for i, pos in enumerate(ENGINES)}
        if change:
            change(parts)
        world = self.builder.world(f"copies/{number}", parts.values(), stairs=stairs)
        mods = [Compound({"ModId": String(name), "ModVersion": String("1")})
                for name in reopen_check.SCOPES["full"]["mods"] if name != without]
        File({"Data": Compound({
            "WorldGenSettings": Compound({"seed": Long(7211)}), "Player": Compound({"Inventory": List[Compound]([])}),
            "DataPacks": Compound({"Enabled": List[String]([String("vanilla")])})}),
            "fml": Compound({"LoadingModList": List[Compound](mods)})}, gzipped=True).save(world / "level.dat")
        entities = [Compound({"id": String("simulated:honey_glue"), "Pos": List[Double](map(Double, place))})
                    for place in glue]
        (world / "entities").mkdir()
        test_save_check.SaveCheckTest.write_region(
            world / "entities/r.-1.0.mca",
            File({"Position": IntArray([-1, 0]), "Entities": List[Compound](entities)}))
        return world

    def repeat(self, source, *numbers):
        for number in numbers:
            shutil.copytree(self.root / "copies" / str(source), self.root / "copies" / str(number))

    def judge(self, scope="full"):
        out = StringIO()
        with redirect_stdout(out):
            code = reopen_check.main([str(self.root), "--scope", scope, "--exit", "0"])
        return code, out.getvalue()

    def test_baseline_does_not_need_or_claim_glue(self):
        """The synthetic builder only knows the military site, so the baseline rules are tried on that one."""
        self.assertEqual((False, True), tuple(reopen_check.SCOPES[scope]["glue"] for scope in ("zct", "full")))
        (self.root / "logs/latest.log").write_text(LOG.replace("scope=full", "scope=zct"), encoding="utf8")
        self.copy(1, glue=())
        self.repeat(1, 2, 3)
        with patch.dict(reopen_check.SCOPES, {"zct": {**reopen_check.SCOPES["full"], "glue": False}}):
            code, out = self.judge("zct")
        self.assertEqual(0, code, out)
        self.assertIn("vehicle glue are NOT covered", out)
        self.assertIn("PASS scope zct", out)
        # The real baseline looks at another seed, so this world must not pass as Calvale.
        code, out = self.judge("zct")
        self.assertEqual(1, code)
        self.assertIn("Unexpected seed", out)

    def test_unchanged_saves_pass(self):
        self.copy(1)
        self.repeat(1, 2, 3)
        code, out = self.judge()
        self.assertEqual(0, code, out)
        self.assertIn("Glue entities 1 to 1", out)

    def test_fuel_lost_between_saves_fails(self):
        """The building check alone only lists this as REVIEW, as in hosted run 52208521786."""
        self.copy(1)
        self.repeat(1, 2)
        self.copy(3, burn=0)
        code, out = self.judge()
        self.assertEqual(1, code)
        self.assertIn("REVIEW simulated:portable_engine BurnTime changed in 2 places", out)
        for pos in ENGINES:
            self.assertIn(f"FAIL Reopen 2: engine at {pos} lost 900.0 BurnTime in 0 ticks", out)
        self.assertNotIn("FAIL Reopen 1", out)

    def test_fresh_save_without_data_packs_fails(self):
        """Hosted run 52201283278: only a reopened world listed its packs. The judge must keep refusing that."""
        import nbtlib

        world = self.copy(1)
        self.repeat(1, 2, 3)
        level = nbtlib.load(world / "level.dat")
        del level["Data"]["DataPacks"]
        level.save(world / "level.dat", gzipped=True)
        code, out = self.judge()
        self.assertEqual(1, code)
        self.assertIn("Missing enabled data pack list", out)
        self.assertIn("level.dat.Data.DataPacks: absent", out)

    def test_damage_on_the_second_reopen_fails(self):
        self.copy(1)
        self.repeat(1, 2)
        self.copy(3, glue=(), change=lambda parts: parts.pop("loot0"), stairs={(1830, 70, 6890): "north"})
        code, out = self.judge()
        self.assertEqual(1, code)
        for text in ("Reopen 2: 1 glue entities lost", "Reopen 2: Container", "Reopen 2: Building"):
            self.assertIn("FAIL " + text, out)
        self.assertNotIn("FAIL Reopen 1", out)

    def test_wrong_base_fails_even_if_stable(self):
        self.copy(1, change=lambda parts: parts.pop("loot0"))
        self.repeat(1, 2, 3)
        code, out = self.judge()
        self.assertEqual(1, code)
        self.assertIn("FAIL The fresh site differs", out)

    def test_full_profile_needs_every_vehicle_part_and_mod(self):
        """All three saves are equal, but the fresh world never had the complete vehicles."""
        self.copy(1, change=lambda parts: parts.pop("mount0"), without="sable")
        self.repeat(1, 2, 3)
        code, out = self.judge()
        self.assertEqual(1, code)
        self.assertIn("FAIL Vehicle parts differ", out)
        self.assertIn("FAIL Mods missing from the fresh save: ['sable']", out)
        self.assertNotIn("FAIL Reopen", out)
        self.assertEqual((None, ()), tuple(reopen_check.SCOPES["zct"][key] for key in ("parts", "mods")))

    def test_absent_glue_is_incomplete(self):
        self.copy(1, glue=())
        self.repeat(1, 2, 3)
        code, out = self.judge()
        self.assertEqual(2, code, out)
        self.assertIn("INCOMPLETE No vehicle glue", out)

    def test_unreadable_save_fails(self):
        self.copy(1)
        self.repeat(1, 2, 3)
        (self.root / "copies/2/region/r.3.13.mca").write_bytes(bytes(8192))
        code, out = self.judge()
        self.assertEqual(1, code)
        self.assertIn("could not be compared", out)


if __name__ == "__main__":
    unittest.main()
