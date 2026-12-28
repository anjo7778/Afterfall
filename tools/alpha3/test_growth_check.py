"""Offline checks on small synthetic saves and logs. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import BytesIO, StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import zlib

import growth_check

REPO = Path(__file__).resolve().parents[2]
SIGN = (197, -126)  # An old chunk outside the 25 that compare.py samples.
OFFICE = (202, -120)
FULL = "minecraft:full"


def log(part, chunks, started=None):
    return "\n".join(("AF_ZCT_SAVE start scope=zct screen=title",
                      f"AF_ZCT_SAVE process part={part} pid={part} started={started or part}",
                      f"AF_ZCT_GROWTH ready part={part} chunks={chunks}", f"AF_ZCT_SAVE DONE part={part}"))


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class GrowthCheckTest(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        (self.root / "logs").mkdir()
        for part, chunks in ((1, 36), (2, 81), (3, 81)):
            (self.root / f"logs/part{part}.log").write_text(log(part, chunks), encoding="utf8")
        # What a first visit leaves behind: two columns of unfinished terrain, then columns without any block.
        self.unfinished = {(201, z): "minecraft:features" for z in range(-126, -117)}
        self.unfinished |= {(202, z): "minecraft:carvers" for z in range(-126, -117)}
        self.unfinished |= {(203, z): "minecraft:biomes" for z in range(-126, -117)}
        self.first = {**dict.fromkeys(growth_check.OLD, FULL), **self.unfinished}
        self.all = dict.fromkeys(growth_check.SITE, FULL)

    def world(self, place, statuses, played, *, blocks=None, sign=True):
        """The site as one block per section. blocks maps a chunk and section Y to another block."""
        from nbtlib import Compound, File, Int, List, Long, String

        def entity(kind, pos, **values):
            return Compound({"id": String(kind), **{k: Int(v) for k, v in zip("xyz", pos)}, **values})

        def barrel(pos, table):
            return entity("minecraft:barrel", pos, LootTable=String(table), LootTableSeed=Long(7))

        entities = {(199, -122): [barrel((3186 + i, 68, -1937), "zct:tier/common/shop") for i in range(2)],
                    OFFICE: [barrel((3232 + i % 16, 88 + i // 16, -1920), "zct:tier/rare/office") for i in range(18)]}
        if sign:
            entities[SIGN] = [entity("minecraft:sign", (3152, 70, -2016))]
        world = self.root / place
        (world / "region").mkdir(parents=True)
        File({"Data": Compound({
            "WorldGenSettings": Compound({"seed": Long(3770)}), "LastPlayed": Long(played),
            "DataPacks": Compound({"Enabled": List[String]([String("vanilla"), String("file/no-tacz")])}),
            "Player": Compound({"Inventory": List[Compound]([])})}),
            "fml": Compound({"LoadingModList": List[Compound](
                [Compound({"ModId": String("zct_cities"), "ModVersion": String("0.58.0")})])})},
            gzipped=True).save(world / "level.dat")
        header, body = bytearray(8192), b""
        for (x, z), status in statuses.items():
            sections = [Compound({"Y": Int(y), "block_states": Compound({"palette": List[Compound](
                [Compound({"Name": String((blocks or {}).get(((x, z), y), "minecraft:stone"))})])})})
                for y in range(3, 10)]
            out = BytesIO()
            File({"Status": String(status), "xPos": Int(x), "zPos": Int(z), "sections": List[Compound](sections),
                  "block_entities": List[Compound](entities.get((x, z), []) if status == FULL else [])}).write(out)
            packed = zlib.compress(out.getvalue())
            record = (len(packed) + 1).to_bytes(4, "big") + b"\x02" + packed
            record += bytes(-len(record) % 4096)
            slot = 4 * (x % 32 + 32 * (z % 32))
            header[slot:slot + 4] = (2 + len(body) // 4096).to_bytes(3, "big") + bytes([len(record) // 4096])
            body += record
        (world / "region/r.6.-4.mca").write_bytes(bytes(header) + body)

    def worlds(self, first=None, grown=None, whole=None):
        self.world("copies/1", **{"statuses": self.first, "played": 1, **(first or {})})
        self.world("saves/zct-grown", **{"statuses": self.all, "played": 2, **(grown or {})})
        self.world("saves/zct-whole", **{"statuses": self.all, "played": 3, **(whole or {})})

    def run_check(self, exits=("0", "0", "0")):
        out = StringIO()
        with redirect_stdout(out):
            code = growth_check.main([str(self.root), "--exits", *exits])
        return code, out.getvalue()

    def assert_result(self, code, text):
        found, out = self.run_check()
        self.assertEqual(code, found, out)
        self.assertIn(text, out)

    def test_matching_worlds_pass(self):
        self.worlds()
        self.assert_result(0, "PASS chunks generated after a restart")
        self.assertIn("Old chunks compared 36  changed blocks 0", self.run_check()[1])

    def test_changed_old_block_fails(self):
        # Water is natural, but an old chunk may not change at all.
        self.worlds(grown={"blocks": {(SIGN, 4): "minecraft:water"}})
        self.assert_result(1, "FAIL 4096 blocks changed in old chunks, first at (3152, 64, -2016)")

    def test_lost_old_block_entity_fails(self):
        self.worlds(grown={"sign": False})
        self.assert_result(1, "FAIL 1 block entities missing, new or changed in old chunks")

    def test_different_new_building_fails(self):
        self.worlds(grown={"blocks": {(OFFICE, 5): "minecraft:air"}})
        self.assert_result(1, "FAIL Whole against grown:")
        self.assertIn("{(202, -120): 4096}", self.run_check()[1])

    def test_unknown_difference_in_new_chunk_is_incomplete(self):
        self.worlds(grown={"blocks": {((201, -122), 5): "minecraft:bricks"}})
        self.assert_result(2, "INCOMPLETE Whole against grown:")

    def test_missing_new_chunk_fails(self):
        self.worlds(grown={"statuses": {**self.all, (205, -118): "minecraft:features"}})
        self.assert_result(1, "FAIL The grown save lacks 1 complete site chunks, first (205, -118)")

    def test_east_must_be_missing_before_the_restart(self):
        self.worlds(first={"statuses": {**self.first, (205, -118): FULL}})
        self.assert_result(2, "INCOMPLETE 1 chunks of the new part were already complete")

    def test_first_visit_must_leave_chunks_without_terrain(self):
        east = dict.fromkeys(growth_check.NEW, "minecraft:carvers")
        self.worlds(first={"statuses": {**self.first, **east}})
        self.assert_result(2, "INCOMPLETE Every new chunk already had terrain")

    def test_missing_save_crash_and_shared_process_fail(self):
        self.assert_result(1, "FAIL Not all three saves exist")
        self.worlds()
        self.assertEqual(1, self.run_check(("0", "1", "0"))[0])
        (self.root / "logs/part2.log").write_text(log(2, 81, started=1), encoding="utf8")
        self.assert_result(1, "FAIL The logs do not show three separate processes")


class GrowthFilesTest(unittest.TestCase):
    def test_fixture_and_judge_use_the_same_site(self):
        source = (REPO / "src/growth/java/dev/afterfall/GrowthCheck.java").read_text(encoding="utf8")
        for text in (f"BORDER = {growth_check.BORDER};", f"RADIUS = {growth_check.RADIUS};", "SEED = 3770L;",
                     f"CENTER = new ChunkPos({growth_check.CENTER_X}, {growth_check.CENTER_Z});"):
            self.assertIn(text, source)
        self.assertEqual((36, 45), (len(growth_check.OLD), len(growth_check.NEW)))

    def test_fixture_stays_out_of_other_builds(self):
        users = [path.name for path in (REPO / "tools").glob("*") if path.is_file()
                 and "src/growth" in path.read_text(encoding="utf8", errors="replace")]
        self.assertEqual(["alpha3-growth.init.gradle"], users)
        self.assertNotIn("src/growth", (REPO / "build.gradle").read_text(encoding="utf8"))
        script = (REPO / "tools/alpha3-growth-check.sh").read_text(encoding="utf8")
        self.assertLess(script.index("github-hosted ]]"), script.index("gradlew"))


if __name__ == "__main__":
    unittest.main()
