"""Offline checks for state_check.py. The saves, records and logs are synthetic and no game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import compare
import state_check
import test_fresh_pair_check
import test_world_checks

REPO = Path(__file__).resolve().parents[2]
SOURCE = REPO / "src/citystate/java/dev/afterfall/CityStateCheck.java"
LOG = "\n".join(["[Render thread/INFO]: AF_ZCT_SAVE start scope=full screen=Title",
                 "[Render thread/INFO]: [System] [CHAT] [Emergency Radio • Day 1 • District 0, 2] Open.",
                 *(f"[Server thread/INFO]: AF_ZCT_SAVE {text}" for number in (1, 2, 3)
                   for text in (f"ready pass={number} chunks=81", f"copied pass={number}")),
                 "[Render thread/INFO]: AF_ZCT_SAVE DONE passes=3"])
EMPTIED, KEPT, MEDICAL, INDUSTRIAL = ((1792 + 2 * i, 66, 6850) for i in (0, 1, 14, 21))
DYING, GROWING = (1793, 66, 6905), (1805, 66, 6907)  # Changed between the saves of hosted run 52237549533.


class SourceTests(unittest.TestCase):
    def test_fixture_and_judge_agree(self):
        source = SOURCE.read_text(encoding="utf8")
        seed, x, z = compare.SITES["military"]
        for text in (f"SEED = {seed}L;", f"SITE = new ChunkPos({x}, {z});", '"AF_ZCT_SAVE start scope=full screen={}"',
                     'recordState("given"', 'recordState("loaded"', 'recordState("left"', "GameType.SURVIVAL",
                     "RULE_RANDOMTICKING).set(0, null)", "getInt(GameRules.RULE_RANDOMTICKING) == 0"):
            self.assertIn(text, source)
        main = REPO / "src/main/java/dev/afterfall"
        infection = (main / "Infection.java").read_text(encoding="utf8")
        for text in (f"ONSET = {state_check.ONSET};", f"DOSE = {state_check.DOSE};",
                     f'"{state_check.ACTIVE}"', f'"{state_check.RESERVE}"'):
            self.assertIn(text, infection)
        size = int((main / "District.java").read_text(encoding="utf8").split("SIZE = ")[1].split(";")[0])
        district = state_check.LEDGER["Districts"][0]
        for chunk, name in ((x, "X"), (z, "Z")):  # The whole site is in one district.
            self.assertEqual({district[name]}, {16 * (chunk + d) // size for d in (-2, 2)})
        for text in ("setBlock", "setLootTable", "unpackLootTable", "loadWithComponents", "setUnsaved"):
            self.assertNotIn(text, source)

    def test_submitted_build_stays_separate(self):
        self.assertNotIn("citystate", (REPO / "build.gradle").read_text(encoding="utf8"))
        script = (REPO / "tools/alpha3-state-check.sh").read_text(encoding="utf8")
        for text in ("github-hosted", "-I tools/alpha3-state.init.gradle", "--simulated", "state_check.py"):
            self.assertIn(text, script)
        setup = (REPO / "tools/alpha3-state.init.gradle").read_text(encoding="utf8")
        for text in ("alpha1Outbreak = true", "infection = true", "emergencyPersonnel = false"):
            self.assertIn(text, setup)


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class StateTests(unittest.TestCase):
    """The 29 barrels and vehicle parts of the base. Four barrels are opened, one of them emptied, one given bandages."""

    def story(self):
        rolled = {EMPTIED: [("minecraft:emerald", 3)], KEPT: [("minecraft:iron_ingot", 2)],
                  MEDICAL: [("minecraft:paper", 1)], INDUSTRIAL: [("minecraft:redstone", 4)]}
        end = {**rolled, EMPTIED: [], KEPT: [*rolled[KEPT], ("afterfall:bandage", 3)]}
        bag = [("afterfall:suppressant", 1), ("minecraft:emerald", 3)]
        story = {"live": {"1-fresh": ({}, [("afterfall:suppressant", 1), ("afterfall:bandage", 3)]),
                          "1-opened": (dict(rolled), None), "1-left": (dict(end), bag)},
                 "copies": {number: dict(end) for number in (1, 2, 3)}, "log": LOG,
                 # The ground is dirt, with grass at these places. Random ticks are off.
                 "grass": {number: [DYING] for number in (1, 2, 3)}, "ticks": {number: "0" for number in (1, 2, 3)},
                 # Time and remaining suppression at each record.
                 "state": {(1, "given"): (1000, 1800), (1, "left"): (1400, 1780), (1, "saved"): (1410, 1780)}}
        for number, (time, reserve) in ((2, (1500, 1780)), (3, (1900, 1760))):
            story["live"] |= {f"{number}-loaded": (dict(end), bag), f"{number}-opened": (dict(end), None),
                              f"{number}-left": (dict(end), bag)}
            story["state"] |= {(number, "loaded"): (time, reserve), (number, "left"): (time + 300, reserve - 15),
                               (number, "saved"): (time + 400, reserve - 20)}
        return story

    @staticmethod
    def state(time, reserve, active=3600, used=1, day=1):
        from nbtlib import Compound, Int, List, Long

        calls = Compound({"police": Int(0), "hospital": Int(1), "military": Int(0)})
        entry = Compound({"X": Int(3), "Z": Int(13), "Losses": Int(0), "Used": Int(used), "DispatchV1": calls})
        return {"Time": Long(time), "Ledger": Compound({"Version": Int(1), "Day": Long(1), "Districts": List[Compound]([entry])}),
                "Player": Compound({state_check.ACTIVE: Int(active), state_check.RESERVE: Int(reserve),
                                    "PlayerPersisted": Compound({state_check.MARKER: Long(day)})})}

    @staticmethod
    def turf(y, places):
        """The usual test section with dirt instead of stone, and grass instead of the stairs that face north."""
        from nbtlib import Compound, String

        section = test_world_checks.WorldCheckTests.section(y, places)
        palette = section["block_states"]["palette"]
        palette[0]["Name"] = String("minecraft:dirt")
        if places:
            palette[1] |= {"Name": String("minecraft:grass_block"), "Properties": Compound({"snowy": String("false")})}
        return section

    def judge(self, change=lambda story: None):
        import nbtlib
        from nbtlib import Compound, File, List, String

        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        root = Path(folder.name)
        worlds = test_fresh_pair_check.FreshPairTests()
        builder = worlds.builder = test_world_checks.WorldCheckTests()
        builder.root, builder.section = root, self.turf
        story = self.story()
        change(story)

        def items(rows):
            return List[Compound]([builder.stack(*row) for row in rows])

        def parts(contents):
            """The base with the given barrels opened."""
            found = {tuple(int(entity[k]) for k in "xyz"): entity for entity in builder.vehicles().values()}
            return found | {pos: builder.entity(pos, "minecraft:barrel", Items=items(rows)) for pos, rows in contents.items()}

        for moment, (contents, bag) in story["live"].items():
            target = root / "live" / moment
            target.mkdir(parents=True)
            for pos, entity in parts(contents).items():
                if pos in contents or "LootTable" in entity and not moment.endswith("opened"):
                    File(entity, gzipped=True).save(target / ("_".join(map(str, pos)) + ".nbt"))
            if bag is not None:
                File({"Inventory": items(bag)}, gzipped=True).save(target / "player.nbt")
        (root / "state").mkdir()
        glue = [worlds.entity(place, 7) for place in test_fresh_pair_check.GLUE]
        for number, contents in story["copies"].items():
            grass = {place: "north" for place in story["grass"][number]}
            world = worlds.world(f"copies/{number}", number, parts(contents), glue, stairs=grass)
            level, saved = nbtlib.load(world / "level.dat"), self.state(*story["state"][number, "saved"])
            level["Data"]["Time"] = saved["Time"]
            level["Data"]["GameRules"] = Compound({"randomTickSpeed": String(story["ticks"][number])})
            level["Data"]["Player"] = Compound({"Inventory": items(story["live"][f"{number}-left"][1]),
                                                "NeoForgeData": saved["Player"]})
            level.save(world / "level.dat", gzipped=True)
            (world / "data").mkdir()
            File({"data": saved["Ledger"]}, gzipped=True).save(world / "data/afterfall_outbreak.dat")
        for (number, moment), values in story["state"].items():
            if moment != "saved":
                File(self.state(*values), gzipped=True).save(root / "state" / f"{number}-{moment}.nbt")
        (root / "logs").mkdir()
        (root / "logs/latest.log").write_text(story["log"], encoding="utf8")
        with redirect_stdout(StringIO()) as out:
            code = state_check.main([str(root), "--exit", "0"])
        return code, out.getvalue()

    def test_intact_run_passes(self):
        code, out = self.judge()
        self.assertEqual(0, code, out)
        for text in ("Rolled loot, medical: {'minecraft:paper': 1}", "Bandages stored in ZCT containers 3  doses carried 1",
                     "Daily bulletins shown 1", "PASS Afterfall's state"):
            self.assertIn(text, out)

    def test_lost_or_reset_state_fails(self):
        def state(number, moment, *values):
            return lambda story: story["state"].__setitem__((number, moment), values)

        def no_bandages(story):
            story["copies"][2][KEPT] = [("minecraft:iron_ingot", 2)]

        def bandage_in_loot(story):
            story["live"]["1-opened"][0][MEDICAL] = [("afterfall:bandage", 1)]

        for name, change, text in (
                ("cured by reopening", state(2, "loaded", 1500, 1780, 0), "Visit 2, loaded: infection has 0 seconds"),
                ("dose renewed", state(2, "loaded", 1500, 1800), "Visit 2, loaded: suppression went from 1780 to 1800"),
                ("dose lost", state(2, "loaded", 1500, 0), "suppression went from 1780 to 0"),
                ("clock stopped", state(3, "left", 2200, 1760), "only fell by 0 in 15 seconds"),
                ("aid restored", state(1, "saved", 1410, 1780, 3600, 0), "Visit 1, saved: unexpected district ledger"),
                ("marker lost", state(3, "loaded", 1900, 1760, 3600, 1, 0), "last bulletin day is 0"),
                ("bandages lost", no_bandages, "Visit 2, save: container at (1794, 66, 6850) changed"),
                ("loot changed", bandage_in_loot, "Afterfall items appeared in rolled medical loot"),
                ("bulletin repeated", lambda story: story.update(log=LOG + "\n[CHAT] [Emergency Radio • Day 1"),
                 "shown 2 times")):
            with self.subTest(name):
                code, out = self.judge(change)
                self.assertEqual(1, code, out)
                self.assertIn(text, out)

    def test_grass_changes_still_fail_with_random_ticks_off(self):
        """The two changes of hosted run 52237549533. Turning random ticks off must not excuse any changed block."""
        code, out = self.judge(lambda story: story.update(grass={1: [DYING], 2: [], 3: [GROWING]}))
        self.assertEqual(1, code, out)
        grass, dirt = "minecraft:grass_block[snowy=false]", "minecraft:dirt"
        for number, place, change in ((1, DYING, (grass, dirt)), (2, GROWING, (dirt, grass))):
            line = next(line for line in out.splitlines() if line.startswith(f"FAIL Reopen {number}: Building"))
            self.assertIn(f"has 1 changed blocks, first at {place}: [({change}, 1)]", line)
        self.assertEqual(2, out.count("FAIL"), out)

        code, out = self.judge(lambda story: story["ticks"].update({2: "3"}))
        self.assertEqual(1, code, out)
        self.assertIn("FAIL Copy 2: random tick speed is 3, expected 0", out)

    def test_untested_category_is_incomplete(self):
        def empty(story):
            for contents in [*(row[0] for row in story["live"].values()), *story["copies"].values()]:
                if INDUSTRIAL in contents:
                    contents[INDUSTRIAL] = []

        code, out = self.judge(empty)
        self.assertEqual(2, code, out)
        self.assertIn("INCOMPLETE No opened industrial container held any item", out)


if __name__ == "__main__":
    unittest.main()
