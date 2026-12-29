"""Offline checks for explore_change_check.py on small synthetic chunks. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import BytesIO, StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import entity_life
import explore_change_check
import explore_far_check

REPO = Path(__file__).resolve().parents[2]
KEY = 203, -121  # The chunk of the failed run.
PLACE = 3260, 96, -1924
ITEM = entity_life.name((0, 0, 0, 7))


def raw(block="minecraft:stone", held=None, **values):
    """One chunk whose section at Y 96 consists of one block, with a container at PLACE if held lists stacks."""
    from nbtlib import Compound, File, Int, List, String

    entities = [] if held is None else [Compound({"id": String(explore_change_check.HOPPER), **{
        name: Int(value) for name, value in zip("xyz", PLACE)}, "Items": List[Compound]([stack(*row) for row in held])})]
    palette = [Compound({"Name": String(block.partition("[")[0])})]
    if "[" in block:
        palette[0]["Properties"] = Compound({name: String(value) for name, value in (
            pair.split("=") for pair in block.partition("[")[2].rstrip("]").split(","))})
    out = BytesIO()
    File({"xPos": Int(KEY[0]), "zPos": Int(KEY[1]), "yPos": Int(6), "block_entities": List[Compound](entities), "sections": List[Compound](
        [Compound({"Y": Int(6), "block_states": Compound({"palette": List[Compound](palette)})})]), **values}).write(out)
    return out.getvalue()


def stack(name, count):
    from nbtlib import Compound, Int, String

    return Compound({"id": String(name), "count": Int(count)})


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic chunks")
class EvidenceTest(unittest.TestCase):
    def containers(self, after, *, block="minecraft:hopper", source="HopperBlockEntity.addItem>HopperBlockEntity.suckInItems", item=2):
        left = {ITEM: (KEY, {"id": entity_life.ITEM, "Pos": [3260.5, 97.1, -1923.5], "Item": stack("minecraft:wheat", item)})}
        rows = [{"kind": "end", "type": entity_life.ITEM, "uuid": ITEM, "from": source, "left": "0",
                 "x": "3260.5", "y": "97.1", "z": "-1923.5"}]
        with redirect_stdout(StringIO()) as out:
            found = explore_change_check.report_containers({KEY: raw(block, [("minecraft:bread", 1)])}, {KEY: raw(block, after)}, left, {}, rows)
        return found, out.getvalue()

    def test_hopper_that_took_the_vanished_item_is_proven(self):
        found, text = self.containers([("minecraft:bread", 1), ("minecraft:wheat", 2)])
        self.assertEqual({PLACE: True}, found, text)
        for part in ("gained 2x minecraft:wheat", f"item nearby {ITEM}: 2x minecraft:wheat, gone", "PROVEN: this hopper"):
            self.assertIn(part, text)

    def test_anything_less_is_not_proven(self):
        both = [("minecraft:bread", 1), ("minecraft:wheat", 2)]
        for after, options in ((both[1:], {}), ([both[0], ("minecraft:wheat", 3)], {}), (both, {"block": "minecraft:barrel"}),
                               (both, {"source": "ItemEntity.hurt"}), (both, {"item": 1})):
            with self.subTest((after, options)):
                found, text = self.containers(after, **options)
                self.assertEqual({PLACE: False}, found, text)
                self.assertIn("CAUSE NOT PROVEN", text)
        self.assertEqual({}, self.containers(both[:1])[0])

    def test_blocks_are_sorted_by_kind_and_evidence(self):
        from nbtlib import Compound, Int, List, Short, String

        x, z = 16 * KEY[0], 16 * KEY[1]
        ticks = List[Compound]([Compound({"i": String("minecraft:oak_leaves"), "x": Int(x), "y": Int(96), "z": Int(z), "t": Int(1), "p": Int(0)})])
        old = {KEY: raw("minecraft:oak_leaves[distance=7]", block_ticks=ticks,
                        PostProcessing=List[List[Short]]([List[Short]([Short(1 | 2 << 4 | 3 << 8)])]))}
        record = {(x + 5, 96, z): (entity_life.state("minecraft:oak_leaves[distance=6]"), "LeavesBlock.tick"),
                  (x + 6, 96, z): (entity_life.state("minecraft:stone"), "Mod.other")}  # Not the state that was saved.
        with redirect_stdout(StringIO()) as out:
            totals = explore_change_check.report_blocks(old, {KEY: raw("minecraft:oak_leaves[distance=6]")}, {KEY}, record)
            other = explore_change_check.report_blocks({KEY: raw()}, {KEY: raw("minecraft:air")}, {KEY}, {})
        name = "same block, other properties"
        self.assertEqual({(name, "recorded"): 1, (name, "waiting"): 1, (name, "unfinished"): 1, (name, "none"): 4093}, dict(totals))
        self.assertEqual({("OTHER BLOCK", "none"): 4096}, dict(other))
        self.assertIn("1x from LeavesBlock.tick", out.getvalue())
        self.assertEqual({(x + 1, 98, z + 3)}, explore_change_check.waiting(explore_change_check.save_check.parse(old[KEY]))[1])

    def test_kinds(self):
        self.assertEqual("fluid or air", explore_change_check.kind_of("minecraft:air", "minecraft:water[level=7]"))
        self.assertEqual("OTHER BLOCK", explore_change_check.kind_of("minecraft:bricks", "minecraft:air"))


class EvidenceFilesTest(unittest.TestCase):
    def test_evidence_never_changes_the_result(self):
        for code in (0, 1, 2, 3):
            for effect in (None, ValueError("unreadable")):
                with (redirect_stdout(StringIO()) as out, mock.patch.object(explore_far_check, "main", return_value=code),
                      mock.patch.object(explore_change_check, "report", side_effect=effect)):
                    self.assertEqual(code, explore_change_check.main(["judge", "nowhere", "--exits", "0", "0", "0"]))
                self.assertIn(f"Result of the check: exit {code}", out.getvalue())

    def test_block_record_must_be_complete(self):
        with TemporaryDirectory() as folder:
            root = Path(folder)
            self.assertEqual(({}, "missing"), explore_change_check.read_blocks(root, 2))
            (root / "live").mkdir()
            for places, problem in ((1, False), (2, True)):
                (root / "live/blocks-part2.tsv").write_text(
                    f"closed\t2\t{places}\tfalse\n1\t2\t-3\t4\t500\tBlock{{minecraft:oak_leaves}}[distance=6]\tLeavesBlock.tick\n", encoding="utf8")
                record, found = explore_change_check.read_blocks(root, 2)
                self.assertEqual({(1, 2, -3): (("minecraft:oak_leaves", ("distance=6",)), "LeavesBlock.tick")}, record)
                self.assertEqual(problem, found is not None)

    def test_watcher_only_reads_and_covers_all_stops(self):
        source = (REPO / "src/blockchange/java/dev/afterfall/BlockChangeWatch.java").read_text(encoding="utf8")
        for text in ("setCanceled", "setBlock", "setItem", "discard(", "RegionTicket", "getChunk("):
            self.assertNotIn(text, source)
        far = explore_far_check.FAR + explore_far_check.VIEW
        for text in (f"WEST = 201 - {far};", f"EAST = 201 + {far};", "NORTH = -122 - 4;", "SOUTH = -122 + 4;"):
            self.assertIn(text, source)
        self.assertNotIn("blockchange", (REPO / "build.gradle").read_text(encoding="utf8"))

    def test_run_is_the_same_check_plus_the_watcher(self):
        old, new = ((REPO / f"tools/{name}").read_text(encoding="utf8") for name in ("alpha3-explore-far.sh", "alpha3-explore-change.sh"))
        old = (old.replace("explore_far_check.py", "explore_change_check.py").replace("alpha3-explore-far", "alpha3-explore-change")
               .replace("-I tools/alpha3-explore.init.gradle", "-I tools/alpha3-explore.init.gradle -I tools/alpha3-explore-change.init.gradle")
               .replace("|PROGRESS)", "|PROGRESS|BLOCKS)"))
        self.assertEqual(*[[row for row in text.splitlines() if not row.startswith("#")] for text in (old, new)])


if __name__ == "__main__":
    unittest.main()
