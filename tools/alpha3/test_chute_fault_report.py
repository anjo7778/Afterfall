"""Offline checks for the smart chute diagnostic on invented logs and saves. No game, Gradle or mod file is used."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import candidate_jar
import chute_fault_report
import chute_watch_jar

POS = (1911, 70, 6925)
STATE = "Block{create:smart_chute}[powered=false]"
WHOLE = ("minecraft:full", "create:smart_chute[powered=false]", "create:smart_chute")
FAULT = ["[09:07:16] [Render thread/ERROR] [some.Logger/]: Reported exception thrown!",
         "net.minecraft.ReportedException: Ticking block entity", "\tat some.Outer.tick(Outer.java:1)",
         "Caused by: java.lang.IllegalStateException: Invalid block entity create:smart_chute // some.SmartChuteBlockEntity "
         "state at BlockPos{x=1911, y=70, z=6925}, got Block{minecraft:void_air}",
         *(f"\tat some.Type.step{i}(Type.java:{i})" for i in range(20)), "\t... 9 more"]


def read(name):
    return (candidate_jar.REPO / name).read_text(encoding="utf8")


def row(cached="same", seen=STATE, visit=3, time=1000, pos=POS):
    return (f"[09:07:15] [Render thread/INFO] [some.Logger/]: AF_CLIENT_CHUTE pass={visit} time={time} "
            f"pos={','.join(map(str, pos))} player=110,432 cached={cached} own={STATE} seen={seen} entity={STATE}")


AWAY = row("none", "Block{minecraft:void_air}", time=1040)


class ChuteTests(unittest.TestCase):
    def run_report(self, *lines, saves=(WHOLE,) * 3, root=True):
        """The saved data of copy 1, copy 2 and the world that the game left behind."""
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            game = Path(folder)
            for name in ("copies/1", "copies/2", chute_fault_report.WORLD):
                (game / name / "region").mkdir(parents=True)
            (game / "game.log").write_text("\n".join(lines), encoding="utf8")
            with patch.object(chute_fault_report, "stored", side_effect=saves):
                code = chute_fault_report.main([str(game / "game.log"), *(["--root", str(game)] if root else [])])
        return code, out.getvalue()

    def test_whole_save_and_chunk_out_of_reach(self):
        code, out = self.run_report(row(), AWAY, *FAULT)
        self.assertEqual(0, code, out)
        for text in ("FAULT create:smart_chute at (1911, 70, 6925), the world returned minecraft:void_air",
                     "OUT OF REACH since tick 1040, player chunk then 110,432", "SAVED DATA IS WHOLE", "step11", "stays a failure"):
            self.assertIn(text, out)
        self.assertNotIn("step12", out)

    def test_the_explanation_can_be_refuted(self):
        code, out = self.run_report(AWAY, row(time=1050), *FAULT)
        self.assertEqual(0, code, out)
        self.assertIn("CLIENT CHUNK WAS AVAILABLE", out)
        self.assertNotIn("OUT OF REACH", out)
        for name, bad in (("block", (WHOLE[0], "minecraft:air", WHOLE[2])), ("entity", (*WHOLE[:2], "none"))):
            with self.subTest(name):
                code, out = self.run_report(AWAY, *FAULT, saves=(WHOLE, WHOLE, bad))
                self.assertEqual(0, code, out)
                self.assertIn("SAVED DATA DIFFERS", out)
                self.assertNotIn("IS WHOLE", out)

    def test_run_without_a_crash(self):
        code, out = self.run_report(row(), AWAY)
        self.assertEqual(0, code, out)
        self.assertIn("EXPOSED WITHOUT A CRASH", out)
        self.assertEqual(2, self.run_report(row())[0])

    def test_missing_evidence_is_incomplete(self):
        for name, lines, options, text in (
                ("no watch", FAULT, {}, "no client record of this chute"),
                ("other chute", [row("none", pos=(1810, 68, 6870)), *FAULT], {}, "no client record of this chute"),
                ("recorded too late", [*FAULT, AWAY], {}, "no client record of this chute"),
                ("odd record", [row("none"), *FAULT], {}, "does not fit"),
                ("no chunk", [AWAY, *FAULT], {"saves": (None,) * 3}, "no save holds the chunk"),
                ("log only", [AWAY, *FAULT], {"root": False}, "no saves were given"), ("empty", [], {}, "nothing was reproduced")):
            with self.subTest(name):
                code, out = self.run_report(*lines, **options)
                self.assertEqual(2, code, out)
                self.assertIn(text, out)

    @unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
    def test_block_and_block_entity_are_read_from_a_save(self):
        import test_world_checks

        with TemporaryDirectory() as folder:
            builder = test_world_checks.WorldCheckTests()
            builder.root = Path(folder)
            place, empty = (1810, 68, 6870), (1811, 68, 6870)
            world = builder.world("copy", [builder.entity(place, chute_fault_report.CHUTE)], stairs={empty: "north"})
            self.assertEqual(("minecraft:full", "minecraft:stone", "create:smart_chute"), chute_fault_report.stored(world, place))
            self.assertEqual(("minecraft:full", "minecraft:oak_stairs[facing=north]", "none"), chute_fault_report.stored(world, empty))
            self.assertIsNone(chute_fault_report.stored(world, POS))

    def test_the_watch_only_reads_and_stays_separate(self):
        source = read("src/chutewatch/java/dev/afterfall/ClientChuteWatch.java")
        for text in ("pass={} time={} pos={},{},{} player={}", '"cached="', '" own="', '" seen="', '" entity="', "ClientTickEvent.Pre"):
            self.assertIn(text, source)
        for text in ("setBlock", "setRemoved", "setCanceled", "catch", "clearAllBlockEntities", ".drop(", "updateView", "send("):
            self.assertNotIn(text, source)
        script, setup = read("tools/alpha3-chute-watch.sh"), read("tools/alpha3-chute-watch.init.gradle")
        for text in ("!= github-hosted", "sha256sum -c", "sha512sum -c", 'gun_city_check.py "$root" --exit "$client"',
                     "if [[ $client != 0 ]]; then exit 1; fi"):
            self.assertIn(text, script)
        for text in ("curl", "wget"):
            self.assertNotIn(text, script)
        self.assertEqual(1, setup.count("srcDir"))
        for name in ("build.gradle", "tools/alpha3-gun.init.gradle", "tools/alpha3-blood-pack.init.gradle",
                     "tools/alpha3-candidate.init.gradle"):
            self.assertNotIn("chutewatch", read(name))
        self.assertEqual({f"dev/afterfall/{name}" for name in ("GunCityCheck", "StackLimitWatch", "BloodPackReload", "ClientChuteWatch")},
                         candidate_jar.sources(candidate_jar.REPO, chute_watch_jar.FIXTURES))
        self.assertIn(f'WORLD = "{chute_fault_report.WORLD.split("/")[1]}"', read("src/guncity/java/dev/afterfall/GunCityCheck.java"))


if __name__ == "__main__":
    unittest.main()
