"""Offline checks for same_save_check.py on small synthetic saves and logs. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import BytesIO, StringIO
from pathlib import Path
import unittest
import zlib

import growth_control
import same_save_check
import save_check
import test_growth_check as growth

REPO = Path(__file__).resolve().parents[2]
SITE = growth.SIGN  # A chunk that is complete in all three copies.
SHOP = (199, -122)
SCULK = {(SITE, 3): "minecraft:sculk"}
FINAL = "saves/zct-same"


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class SameSaveTest(unittest.TestCase):
    def build(self, *, final=None, carts=((1, 7), (2, 8)), later=None, first=None, blocks=SCULK):
        """One world, copied twice. carts holds number and loot seed of each minecart, later those in the final save."""
        builder = growth.GrowthCheckTest()
        builder.setUp()
        self.addCleanup(builder.doCleanups)
        self.root = builder.root
        with (self.root / "logs/part2.log").open("a", encoding="utf8") as log:
            log.write("\nAF_ZCT_GROWTH unloaded part=2 chunks=81\nAF_ZCT_GROWTH ready part=2 chunks=81")
        builder.world("copies/1", **{"statuses": builder.first, "played": 1, "blocks": blocks, **(first or {})})
        builder.world("copies/2", builder.all, 2, blocks=blocks)
        builder.world(FINAL, **{"statuses": builder.all, "played": 3, "blocks": blocks, **(final or {})})
        for place in ("copies/1", "copies/2", FINAL):
            self.carts(place, carts if later is None or place != FINAL else later)

    def carts(self, place, rows, **values):
        from nbtlib import Compound, Double, File, IntArray, List, Long, String

        carts = [Compound({"id": String("minecraft:chest_minecart"), "UUID": IntArray([0, 0, 0, number]),
                           "Pos": List[Double]([Double(16 * SITE[0] + 1.5), Double(20), Double(16 * SITE[1] + 1.5)]),
                           "LootTable": String("minecraft:chests/abandoned_mineshaft"), "LootTableSeed": Long(seed), **values})
                 for number, seed in rows]
        (self.root / place / "entities").mkdir(exist_ok=True)
        self.write(self.root / place / "entities/r.6.-4.mca", {SITE: File({"Entities": List[Compound](carts)})})

    @staticmethod
    def write(path, chunks):
        header, body = bytearray(8192), b""
        for (x, z), chunk in chunks.items():
            out = BytesIO()
            chunk.write(out)
            packed = zlib.compress(out.getvalue())
            record = (len(packed) + 1).to_bytes(4, "big") + b"\x02" + packed
            record += bytes(-len(record) % 4096)
            slot = 4 * (x % 32 + 32 * (z % 32))
            header[slot:slot + 4] = (2 + len(body) // 4096).to_bytes(3, "big") + bytes([len(record) // 4096])
            body += record
        path.write_bytes(bytes(header) + body)

    def edit(self, chunk, change):
        """Change the block entities of one chunk in the final save."""
        folder = self.root / FINAL / "region"
        chunks = {key: save_check.parse(raw) for key, raw in save_check.records(folder)}
        change(chunks[chunk]["block_entities"])
        self.write(folder / "r.6.-4.mca", chunks)

    def assert_result(self, code, *texts, exits=("0", "0", "0")):
        with redirect_stdout(StringIO()) as out:
            found = same_save_check.main(["judge", str(self.root), "--exits", *exits])
        self.assertEqual(code, found, out.getvalue())
        for text in (*texts, "RELEASE: BLOCKED"):  # Also after a pass.
            self.assertIn(text, out.getvalue())

    def test_unchanged_save_passes_but_is_no_release(self):
        self.build()
        self.assert_result(0, "SAME SAVE: PASSED", "Finished site chunks compared 36  changed blocks 0",
                           "Finished site chunks compared 81  changed blocks 0", "visible seams")

    def test_changed_sculk_or_building_fails(self):
        self.build(final={"blocks": {}})
        self.assert_result(1, "FAIL Step 2: 4096 blocks changed in finished chunks, 4096 of them sculk")
        self.build(final={"blocks": {**SCULK, (growth.OFFICE, 5): "minecraft:air"}})
        self.assert_result(1, "FAIL Step 2: Building (3241, 87, -1917")

    def test_lost_new_doubled_or_changed_entity_fails(self):
        for later, text in ((((1, 7),), "Entity lost: minecraft:chest_minecart"),
                            (((1, 7), (2, 8), (3, 9)), "Entity appeared: minecraft:chest_minecart"),
                            (((1, 7), (2, 8), (2, 8)), "Entity saved twice"),
                            (((1, 7), (2, 9)), "Entity changed its kind, loot or contents")):
            with self.subTest(text):
                self.build(later=later)
                self.assert_result(1, f"FAIL Step 2: {text}")

    def test_lost_or_changed_loot_fails(self):
        from nbtlib import Compound, Int, List, Long, String

        def refill(rows):
            del rows[0]["LootTable"], rows[0]["LootTableSeed"]
            rows[0]["Items"] = List[Compound]([Compound({"id": String("minecraft:bread"), "count": Int(2)})])

        for change, text in ((lambda rows: rows.pop(), "Block entity lost: minecraft:barrel"),
                             (lambda rows: rows[0].update(LootTableSeed=Long(8)), "Loot at (3186, 68, -1937) changed"),
                             (refill, "Block entity changed its kind, loot or contents")):
            with self.subTest(text):
                self.build()
                self.edit(SHOP, change)
                self.assert_result(1, text)

    def test_unexplained_field_is_incomplete(self):
        from nbtlib import Int

        self.build()
        self.edit(SITE, lambda rows: rows[0].update(Color=Int(1)))
        self.assert_result(2, "INCOMPLETE Step 2: Block entity minecraft:sign: field Color changed in 1 places")
        self.build()
        self.carts(FINAL, ((1, 7), (2, 8)), Damage=Int(1))
        self.assert_result(2, "INCOMPLETE Step 2: Entity minecraft:chest_minecart: field Damage changed in 2 places")

    def test_missing_evidence_never_passes(self):
        self.build(carts=())
        self.assert_result(2, "INCOMPLETE No entities in the finished site chunks")
        self.build(blocks={})
        self.assert_result(2, "INCOMPLETE No chunks with sculk in the finished site chunks")
        self.build(first={"statuses": dict.fromkeys(growth.growth_check.SITE, growth.FULL)})
        self.assert_result(2, "INCOMPLETE 45 chunks of the new part were already complete")
        self.build()
        self.assert_result(1, "FAIL Process 3: The client exited with 1", exits=("0", "0", "1"))
        (self.root / "logs/part2.log").write_text(growth.log(2, 81), encoding="utf8")
        self.assert_result(1, "FAIL Process 2: no proof of the steps")
        (self.root / "crash-reports").mkdir()
        (self.root / "crash-reports/crash.txt").touch()
        (self.root / FINAL / "level.dat").unlink()
        self.assert_result(1, "FAIL There is a crash report", "FAIL Not all three copies of the world exist")

    def test_another_world_with_the_same_seed_is_refused(self):
        self.build(later=((11, 7), (12, 8)))
        self.assert_result(1, "so these are not copies of one world")
        self.build(final={"played": 2})
        self.assert_result(1, "FAIL The three copies were not saved one after the other")


class SameSaveFilesTest(unittest.TestCase):
    def test_fixture_uses_one_world_and_keeps_the_rest(self):
        frozen = (REPO / growth_control.FROZEN).read_text(encoding="utf8")
        derived = same_save_check.derive(frozen)
        self.assertEqual(derived.count("{"), derived.count("}"))
        self.assertEqual(7, len(set(frozen.splitlines()) - set(derived.splitlines())))
        for text in ('WORLD = "zct-same";', "SEED = 3770L;", "BORDER = 200;", "HOLD_TICKS = 40;", "Stage.UNLOADING : Stage.LEAVE"):
            self.assertEqual(1, derived.count(text), text)
        with self.assertRaises(ValueError):
            same_save_check.derive(derived)

    def test_cross_world_checks_stay_separate(self):
        for name in ("growth_check", "growth_cause", "growth_seam", "growth_pairs", "growth_repeat", "fresh_pair_check"):
            self.assertNotIn("same_save", (REPO / f"tools/alpha3/{name}.py").read_text(encoding="utf8"), name)
        self.assertNotIn("fresh_pair", (REPO / "tools/alpha3/same_save_check.py").read_text(encoding="utf8"))

    def test_run_is_hosted_and_copies_after_the_game(self):
        script, setup, original = ((REPO / f"tools/{name}").read_text(encoding="utf8") for name in (
            "alpha3-same-save.sh", "alpha3-same-save.init.gradle", "alpha3-growth.init.gradle"))
        order = [script.index(text) for text in (
            "!= github-hosted", "same_save_check.py prepare", "--download --zct-only", "gradlew", "cp -r", "same_save_check.py judge",
            'exit "$result"')]
        self.assertEqual(sorted(order), order)
        options = [text[text.index("onboardAccessibility"):text.rindex("'''")].strip() for text in (setup, original)]
        self.assertEqual(*options)


if __name__ == "__main__":
    unittest.main()
