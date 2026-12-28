"""Offline checks for loot_persist_check.py. The saves and live data are synthetic and no game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import compare
import loot_persist_check
import test_save_check

REPO = Path(__file__).resolve().parents[2]
SOURCE = REPO / "src/loot/java/dev/afterfall/LootCheck.java"
EMPTIED, KEPT, CLOSED, OTHER = ((x, 65, 3) for x in (-14, -13, -12, -10))


class SourceTests(unittest.TestCase):
    def test_fixture_and_judge_agree(self):
        source = SOURCE.read_text(encoding="utf8")
        seed, x, z = compare.SITES["calvale"]
        for text in (f"SEED = {seed}L;", f"new ChunkPos({x}, {z})", f"PASSES = {loot_persist_check.PASSES};",
                     "RADIUS = 4;", '"AF_ZCT_SAVE start scope=zct screen={}"', '"AF_ZCT_SAVE ready pass={} chunks={}"',
                     '"AF_ZCT_SAVE copied pass={}"', '"AF_ZCT_SAVE DONE passes={}"', '"fresh" : "loaded"',
                     'record("opened"', 'record("left"'):
            self.assertIn(text, source)
        # Containers are only opened and shift-clicked. Nothing is written into a block, a container or a loot table.
        for text in ("setBlock", "setLootTable", "unpackLootTable", "setItem", "loadWithComponents", "setUnsaved"):
            self.assertNotIn(text, source)

    def test_submitted_build_stays_separate(self):
        self.assertNotIn("src/loot", (REPO / "build.gradle").read_text(encoding="utf8"))
        script = (REPO / "tools/alpha3-loot-check.sh").read_text(encoding="utf8")
        for text in ("github-hosted", "-I tools/alpha3-loot.init.gradle", "--zct-only", "loot_persist_check.py"):
            self.assertIn(text, script)

    def test_missing_run_fails(self):
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            self.assertEqual(1, loot_persist_check.main([folder, "--exit", "1"]))
        self.assertIn("none were compared", out.getvalue())


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class LootTests(unittest.TestCase):
    """Four shop barrels. The player empties one, only looks into the second, and leaves two closed."""

    def setUp(self):
        from nbtlib import Long, String

        self.saves = test_save_check.SaveCheckTest()
        self.unrolled = {pos: {"LootTable": String("zct:loot/shop"), "LootTableSeed": Long(40 + i)}
                         for i, pos in enumerate((EMPTIED, KEPT, CLOSED, OTHER))}
        self.emeralds, self.bread = self.saves.items(("minecraft:emerald", 3)), self.saves.items(("minecraft:bread", 1))
        self.nothing = self.saves.items()

    def story(self):
        """What a correct run holds at each moment, as containers and inventory. Numbers are the saves."""
        closed = {pos: self.unrolled[pos] for pos in (CLOSED, OTHER)}
        start, bag = [("minecraft:bread", 2)], [("minecraft:bread", 2), ("minecraft:emerald", 3)]
        end = {EMPTIED: self.nothing, KEPT: self.bread, **closed}
        looked = {EMPTIED: self.nothing, KEPT: self.bread}
        story = {"1-fresh": [dict(self.unrolled), start], "1-opened": [{EMPTIED: self.emeralds, KEPT: self.bread}, None],
                 "1-left": [dict(end), bag], 1: [dict(end), bag]}
        for number in (2, 3):
            story |= {f"{number}-loaded": [dict(end), bag], f"{number}-opened": [dict(looked), None],
                      f"{number}-left": [dict(end), bag], number: [dict(end), bag]}
        return story

    def judge(self, change=lambda story: None):
        import nbtlib

        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        root = self.saves.root = Path(folder.name)
        story = self.story()
        change(story)
        for moment, (containers, items) in story.items():
            entities = {pos: self.saves.entity(pos, values) for pos, values in containers.items()}
            inventory = self.saves.items(*items)["Items"] if items is not None else None
            if isinstance(moment, int):
                world = self.saves.world(f"copies/{moment}", shop=False, crate=False, extra=entities.values())
                level = nbtlib.load(world / "level.dat")
                level["Data"]["Player"]["Inventory"] = inventory
                level.save(world / "level.dat", gzipped=True)
                continue
            target = root / "live" / moment
            target.mkdir(parents=True)
            for pos, entity in entities.items():
                nbtlib.File(entity, gzipped=True).save(target / ("_".join(map(str, pos)) + ".nbt"))
            if inventory is not None:
                nbtlib.File({"Inventory": inventory}, gzipped=True).save(target / "player.nbt")
        with redirect_stdout(StringIO()):
            return loot_persist_check.check(root, {"shop": 4}, [test_save_check.BOX])

    def test_exact_run_passes(self):
        self.assertEqual(([], []), self.judge())

    def test_every_kind_of_change_fails(self):
        def put(moment, pos, values):
            return lambda story: story[moment][0].__setitem__(pos, values)

        def bag(moment, *items):
            return lambda story: story[moment].__setitem__(1, list(items))

        stolen = bag("1-left", ("minecraft:bread", 2))
        for name, change, text in (
                ("loot back when opened again", put("2-opened", EMPTIED, self.emeralds), "Visit 2, opening again"),
                ("loot table back on disk", put(1, EMPTIED, self.unrolled[EMPTIED]), "Visit 1, save"),
                ("loot back when loaded", put("3-loaded", EMPTIED, self.emeralds), "Visit 3, loading"),
                ("stored loot changed", put(3, KEPT, self.nothing), "Visit 3, save"),
                ("copied items", put("1-left", EMPTIED, self.emeralds), "gained [('minecraft:emerald', 3)]"),
                ("vanished items", stolen, "lost [('minecraft:emerald', 3)]"),
                ("inventory not saved", bag(2, ("minecraft:bread", 2)), "Visit 2, save: player inventory"),
                ("not rolled", put("1-opened", KEPT, self.unrolled[KEPT]), "still has ('zct:loot/shop', 41)"),
                ("closed one opened", put("1-left", CLOSED, self.bread), "Not opened in the first visit"),
                ("container gone", lambda story: story[2][0].pop(OTHER), "is missing")):
            with self.subTest(name):
                failures, _ = self.judge(change)
                self.assertTrue(any(text in failure for failure in failures), failures)

    def test_weak_evidence_is_incomplete(self):
        def nothing_taken(story):
            for moment, (containers, _) in story.items():
                if moment != "1-fresh":
                    containers[EMPTIED] = self.emeralds
                    if story[moment][1] is not None:
                        story[moment][1] = [("minecraft:bread", 2)]

        failures, review = self.judge(nothing_taken)
        self.assertEqual(([], 1), (failures, len(review)), review)
        self.assertIn("No container with items was emptied", review[0])


if __name__ == "__main__":
    unittest.main()
