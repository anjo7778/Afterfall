"""Offline controls for compare.py and verify_vehicles.py on synthetic saves. No game files are read.

Both tools report "nothing changed" for every accepted visit, so these tests check that they notice a change.
"""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import BytesIO, StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import zlib

import compare
import save_check
import verify_vehicles

CENTER = {(x, z) for x in range(112, 117) for z in range(428, 433)}  # The 25 chunks of the military site.
FACINGS = ("north", "south")
IN_VEHICLES, OUTSIDE = (1830, 70, 6890), (1800, 159, 6860)
LOG = "\n".join(("Dev joined the game", "All dimensions are saved", "- 1.8.1 (railways)", "- 5.11.7 (createbigcannons)",
                 "- 2.1.2 (ritchiesprojectilelib)"))
LINKS = {(1867, 68, 6790): ("FrequencyFirst", "throttle_lever"), (1868, 69, 6788): ("FrequencyFirst", "throttle_lever"),
         (1865, 70, 6789): ("FrequencyFirst", "directional_gearshift"),
         (1703, 69, 6898): ("FrequencyFirst", "white_symmetric_sail"),
         (1703, 69, 6900): ("FrequencyFirst", "white_symmetric_sail"),
         (1701, 71, 6898): ("FrequencyLast", "white_symmetric_sail"),
         (1701, 71, 6900): ("FrequencyLast", "white_symmetric_sail")}


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class WorldCheckTests(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)

    @staticmethod
    def entity(pos, kind, **values):
        from nbtlib import Compound, Int, String

        return Compound({"id": String(kind), **{k: Int(v) for k, v in zip("xyz", pos)}, **values})

    def barrel(self, pos, table="zct:tier/rare/vehicle", seed=42):
        from nbtlib import Long, String

        return self.entity(pos, "minecraft:barrel", LootTable=String(table), LootTableSeed=Long(seed))

    @staticmethod
    def stack(item, count=1, **components):
        from nbtlib import Compound, Int, String

        return Compound({"id": String(item), "count": Int(count), "components": Compound(components)})

    @staticmethod
    def section(y, stairs):
        """Stone, with stairs at the given cell indexes."""
        from nbtlib import Compound, Int, List, LongArray, String

        palette = [Compound({"Name": String("minecraft:stone")})]
        states = Compound({"palette": List[Compound](palette)})
        if stairs:
            palette += [Compound({"Name": String("minecraft:oak_stairs"),
                                  "Properties": Compound({"facing": String(facing)})}) for facing in FACINGS]
            longs = [0] * 256  # Four bits per block, 16 blocks per long. The values never reach the sign bit.
            for index, facing in stairs.items():
                longs[index // 16] |= (1 + FACINGS.index(facing)) << (index % 16 * 4)
            states = Compound({"palette": List[Compound](palette), "data": LongArray(longs)})
        return Compound({"Y": Int(y), "block_states": states})

    def world(self, name, entities, *, stairs=None, seed=7211, missing=(), status="minecraft:full",
              border="minecraft:initialize_light"):
        """The 25 chunks of the site, plus any other chunk that holds one of the block entities."""
        from nbtlib import Compound, File, Int, List, Long, String

        world = self.root / name
        (world / "region").mkdir(parents=True)
        settings = Compound({"WorldGenSettings": Compound({"seed": Long(seed)})})
        File({"Data": settings}, gzipped=True).save(world / "level.dat")
        held, cells = {}, {}
        for entity in entities:
            held.setdefault((int(entity["x"]) // 16, int(entity["z"]) // 16), []).append(entity)
        for (x, y, z), facing in (stairs or {}).items():
            cells.setdefault((x // 16, y // 16, z // 16), {})[y % 16 * 256 + z % 16 * 16 + x % 16] = facing
        region = bytearray(8192)
        for x, z in sorted((CENTER | held.keys()) - set(missing)):
            self.assertEqual((3, 13), (x // 32, z // 32))  # Everything fits in one region file.
            inside = (x, z) in CENTER
            sections = [self.section(y, cells.get((x, y, z), {})) for y in range(3, 10)] if inside else []
            chunk = File({"Status": String(status if inside else border), "xPos": Int(x), "zPos": Int(z),
                          "sections": List[Compound](sections), "block_entities": List[Compound](held.get((x, z), [])),
                          "LastUpdate": Long(1000)})
            out = BytesIO()
            chunk.write(out)
            packed = b"\x02" + zlib.compress(out.getvalue())
            slot = 4 * (x % 32 + 32 * (z % 32))
            region[slot:slot + 4] = (len(region) // 4096).to_bytes(3, "big") + b"\x01"
            region += len(packed).to_bytes(4, "big") + packed
            region += bytes(-len(region) % 4096)
        (world / "region/r.3.13.mca").write_bytes(region)
        return world

    def compare(self, first, second, states=True):
        out = StringIO()
        with redirect_stdout(out):
            code = compare.main(first, second, "military", states)
        return code, out.getvalue()

    def test_compare_notices_block_changes(self):
        barrel, north = self.barrel((1800, 66, 6850)), {IN_VEHICLES: "north", OUTSIDE: "north"}
        first = self.world("first", [barrel], stairs=north)
        code, out = self.compare(first, self.world("same", [barrel], stairs=north))
        self.assertEqual(0, code)
        self.assertIn("by block state at Y 48..159: 25 / 25", out)
        self.assertIn("Changed blocks: 0", out)
        # Only a property changes, so the block IDs alone show nothing.
        turned = self.world("turned", [barrel], stairs={**north, IN_VEHICLES: "south"})
        code, out = self.compare(first, turned)
        self.assertEqual(1, code)
        for text in ("24 / 25", "Changed blocks: 1 ", "base west 3861 block states equal: True",
                     "base vehicles 13248 block states equal: False"):
            self.assertIn(text, out)
        self.assertEqual(0, self.compare(first, turned, states=False)[0])
        # A change outside both rooms still fails the comparison.
        code, out = self.compare(first, self.world("outside", [barrel], stairs={**north, OUTSIDE: "south"}))
        self.assertEqual(1, code)
        self.assertNotIn("equal: False", out)

    def test_compare_notices_loot_changes(self):
        kept, place = self.barrel((1800, 66, 6850)), (1802, 66, 6850)
        first = self.world("first", [kept, self.barrel(place)])
        changes = {"seed": [self.barrel(place, seed=43)], "table": [self.barrel(place, "zct:tier/common/vehicle")],
                   "moved": [self.barrel((1804, 66, 6850))], "opened": [self.entity(place, "minecraft:barrel")], "gone": []}
        for name, changed in changes.items():
            with self.subTest(name):
                code, out = self.compare(first, self.world(name, [kept, *changed]))
                self.assertEqual(1, code)
                self.assertIn("Matching positions, table IDs and seeds: 1 of 2", out)
                self.assertIn("Changed blocks: 0", out)

    def test_compare_refuses_incomplete_saves(self):
        barrel = self.barrel((1800, 66, 6850))
        first = self.world("first", [barrel])
        for name, entities, options, text in (
                ("seed", [barrel], {"seed": 1}, "Unexpected seed"),
                ("missing", [barrel], {"missing": [(116, 432)]}, "Missing or non-zlib chunk 116,432"),
                ("partial", [barrel], {"status": "minecraft:features"}, "Incomplete chunk"),
                ("empty", [], {}, "no unopened loot")):
            with self.subTest(name), self.assertRaisesRegex(ValueError, text):
                self.compare(first, self.world(name, entities, **options))

    def vehicles(self):
        """The 29 loot barrels and all vehicle parts that verify() expects, by a short name."""
        from nbtlib import Compound, Int, String

        plated = "railways:plated_locometal"
        cartridge = lambda: self.stack("createbigcannons:big_cartridge", **{"createbigcannons:power": Int(2)})
        tables = ["vehicle"] * 14 + ["medical"] * 7 + ["industrial"] * 8
        found = {f"loot{i}": self.barrel((1792 + 2 * i, 66, 6850), "zct:tier/rare/" + kind, i)
                 for i, kind in enumerate(tables)}
        found |= {f"plate{i}": self.entity((1792 + i, 67, 6860), "create:copycat", Item=self.stack(plated),
                                           Material=Compound({"Name": String(plated)})) for i in range(68)}
        found |= {f"depot{i}": self.entity((1800 + i, 68, 6870), "create:depot",
                                           HeldItem=Compound({"Item": cartridge()})) for i in range(2)}
        found["chute"] = self.entity((1810, 68, 6870), "create:smart_chute", Filter=cartridge())
        return found | {f"mount{i}": self.entity((1820 + i, 68, 6870), "createbigcannons:cannon_mount") for i in range(6)}

    def trial(self, name, parts, log=LOG):
        self.world(name + "/world", parts.values())
        (self.root / name / "logs").mkdir()
        (self.root / name / "logs/latest.log").write_text(log, encoding="utf8")
        return self.root / name

    def verify(self, reference, trial):
        out = StringIO()
        with redirect_stdout(out):
            verify_vehicles.verify(reference, trial, visit=True)
        return out.getvalue()

    def test_vehicle_check_notices_lost_data(self):
        from nbtlib import Compound, String

        reference = self.world("reference", self.vehicles().values())
        self.assertIn("PASS", self.verify(reference, self.trial("good", self.vehicles())))

        def without(name):
            return lambda parts: parts.pop(name)

        def no_power(parts):
            del parts["depot0"]["HeldItem"]["Item"]["components"]["createbigcannons:power"]

        def new_seed(parts):
            parts["loot3"] = self.barrel((1798, 66, 6850), seed=99)

        def other_plate(parts):
            parts["plate5"]["Material"] = Compound({"Name": String("minecraft:stone")})

        for name, change, text in (("barrel", without("loot0"), "all 29 original loot"), ("seed", new_seed, "all 29 original loot"),
                                   ("plate", other_plate, "'plated': 67"), ("depot", no_power, "'create:depot': 1"),
                                   ("chute", without("chute"), "Unexpected vehicle data"), ("mount", without("mount0"), "'mounts': 5")):
            parts = self.vehicles()
            change(parts)
            with self.subTest(name), self.assertRaisesRegex(ValueError, text):
                self.verify(reference, self.trial(name, parts))

    def test_altered_cartridge_needs_the_save_check(self):
        """compare.py and verify_vehicles.py both pass, because neither compares stored values with the old save."""
        from nbtlib import Int

        reference, parts = self.world("reference", self.vehicles().values()), self.vehicles()
        parts["depot0"]["HeldItem"]["Item"]["components"]["createbigcannons:power"] = Int(1)
        trial = self.trial("weaker", parts)
        self.assertIn("PASS", self.verify(reference, trial))
        self.assertEqual(0, self.compare(reference, trial / "world")[0])
        with redirect_stdout(StringIO()):
            problems = save_check.check_building(*map(save_check.full_chunks, (reference, trial / "world")),
                                                 (1792, 67, 6864, 1807, 69, 6879))
        self.assertEqual(1, len(problems), problems)
        self.assertIn("create:depot at (1800, 68, 6870) lost or altered stored", problems[0])

    def test_vehicle_check_reads_the_server_log(self):
        reference = self.world("reference", self.vehicles().values())
        for number, (log, text) in enumerate((
                (LOG.replace("All dimensions are saved", ""), "clean shutdown"), (LOG.replace("(railways)", ""), "mod list"),
                (LOG + "\n[Server thread/ERROR]: broken", "Unexpected server errors"),
                (LOG + "\n[Server thread/WARN]: Tried to load invalid item", "Unexpected server errors"))):
            with self.subTest(text), self.assertRaisesRegex(ValueError, text):
                self.verify(reference, self.trial(f"log{number}", self.vehicles(), log))

    def links(self, name, **options):
        parts = {pos: self.entity(pos, "create:redstone_link", **{field: self.stack("simulated:" + item)})
                 for pos, (field, item) in LINKS.items()}
        return parts, lambda: self.world(name, parts.values(), **options)

    def check_links(self, world):
        with redirect_stdout(StringIO()):
            verify_vehicles.verify_links(world)

    def test_links_must_keep_their_items(self):
        _, good = self.links("good")
        self.check_links(good())
        first = next(iter(LINKS))
        for name, item in (("other", self.stack("minecraft:stone")), ("two", self.stack("simulated:throttle_lever", 2))):
            parts, build = self.links(name)
            parts[first]["FrequencyFirst"] = item
            with self.subTest(name), self.assertRaisesRegex(ValueError, "Missing Simulated link items.*1867, 68, 6790"):
                self.check_links(build())
        parts, build = self.links("gone")
        del parts[first]
        with self.assertRaisesRegex(ValueError, "Missing Simulated link items"):
            self.check_links(build())
        _, build = self.links("early", border="minecraft:features")
        with self.assertRaisesRegex(ValueError, "Incomplete chunk"):
            self.check_links(build())


if __name__ == "__main__":
    unittest.main()
