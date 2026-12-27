"""Negative controls for render-only arrival measurements."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
import re
from tempfile import TemporaryDirectory
import unittest
import zlib

from arrival_render import FIELDS, details, statuses, steady, terrain


def client_log():
    lines = ["ARRIVAL start skyControl=false", "ARRIVAL window=1 over50Ms=1"]
    for i in range(1, 62):
        gap = 33000 if i <= 60 else 61000
        start = (i - 1) * 33000
        if i <= 60:
            lines.append(f"ARRIVAL trace={i} startUs={start} gapUs={gap} "
                         "preUs=100 skyUs=200 solidUs=300 endUs=1000 loads=1")
        lines.append(f"DETAIL frame={i} startUs={start} gapUs={gap} loads=1 cpuUs=21000 "
                     f"tickUs=40 pitch=29 angles={i} yaw=0 sourcePitch=29 sourceYaw=0 "
                     "pre=100 sky=200 solid=300 cutout=400 "
                     "entities=500 blockEntities=600 translucent=700 particles=800 end=1000")
    return "\n".join(lines)


class RenderTests(unittest.TestCase):
    def test_retain_hitch_after_sixtieth_frame(self):
        source = client_log()
        self.assertEqual(details(source, False)[-1]["gapUs"], 61000)
        sky = source.replace(" pitch=29", " pitch=-90").replace("skyControl=false", "skyControl=true")
        self.assertEqual(details(sky, True)[0]["pitch"], -90)
        for bad in (source.rsplit("\n", 1)[0], source.replace(" pitch=29", " pitch=-90"),
                    source.replace("entities=500", "entities=800"), source.replace("skyUs=200", "skyUs=199"),
                    source.replace("frame=61", "frame=60"), source.replace("angles=61", "angles=60"),
                    source.replace("startUs=1980000", "startUs=1000000"), sky):
            with self.assertRaises(ValueError):
                details(bad, False)

    def test_camera_and_player_rotation(self):
        source = client_log()

        def edit(frame, old, new):
            marker = f"DETAIL frame={frame} "
            self.assertTrue(any(marker in line and old in line for line in source.splitlines()))
            return "\n".join(line.replace(old, new) if marker in line else line
                             for line in source.splitlines())

        # A late saved rotation is acceptable while the rendered camera stays pinned.
        self.assertEqual(len(details(edit(1, "sourcePitch=29", "sourcePitch=0"), False)), 61)
        # A loading frame has no camera.
        blank = edit(1, " pitch=29 angles=1 yaw=0 sourcePitch=29 sourceYaw=0",
                     " pitch=-999 angles=0 yaw=-999 sourcePitch=-999 sourceYaw=-999")
        self.assertEqual(details(blank, False)[0]["pitch"], -999)
        for bad in (edit(1, " pitch=29", " pitch=0"), edit(1, " yaw=0", " yaw=90"),
                    edit(60, "sourceYaw=0", "sourceYaw=5"), edit(61, "sourcePitch=29", "sourcePitch=0"),
                    edit(1, " yaw=0", " yaw=-999"), source.replace(" sourceYaw=0", "")):
            with self.assertRaises(ValueError):
                details(bad, False)

    def test_spectator_must_hold_still(self):
        java = Path(__file__).with_name("ArrivalFrames.java").read_text(encoding="utf8")
        template = re.search(r'"(ARRIVAL hold [^"]+)"', java)[1]

        def line(*values):
            self.assertEqual(template.count("{}"), len(values))
            return template.replace("{}", "%s") % values

        with redirect_stdout(StringIO()):
            steady(line(1, 0, 0, -1, 0, 0))
            steady(line(1, 12, 0, -1, 0, 0))  # Input arrived but was blocked.
            for bad in ("", line(0, 0, 0, -1, 0, 0), line(1, 0, 3, 31000, 0, 0),
                        line(1, 40, 200, 31000, 30029, 143), line(1, 0, 1, 500, 0, 4),
                        "\n".join([line(1, 0, 0, -1, 0, 0)] * 2)):
                with self.subTest(bad=bad), self.assertRaises(ValueError):
                    steady(bad)

    def test_observer_format(self):
        """Keep the Java log fields and offline parser in step."""
        java = Path(__file__).with_name("ArrivalFrames.java").read_text(encoding="utf8")
        call = java[java.index('"DETAIL frame='):]
        call = call[:call.index(",\n")]
        self.assertEqual(set(re.findall(r"(\w+)=\{\}", call)), FIELDS)

    def test_status_records(self):
        self.check_status_records(b"")

    @unittest.skipUnless(find_spec("nbtlib"), "nbtlib required for other tag orders")
    def test_status_after_another_tag(self):
        self.check_status_records(b"\x03\x00\x01x\x00\x00\x00\x01")

    def check_status_records(self, second_prefix):
        with TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "region").mkdir()
            path = root / "region/r.-1.2.mca"
            data = bytearray(16384)
            # Slot 0 starts with Status. Slot 33 may have a preceding integer.
            for i, slot in enumerate((0, 33)):
                data[4*slot:4*slot+4] = bytes((0, 0, i + 2, 1))
                start = (i + 2) * 4096
                tag = second_prefix if i else b""
                name = b"minecraft:biomes" if i else b"minecraft:full"
                raw = b"\x0a\x00\x00" + tag + b"\x08\x00\x06Status" + len(name).to_bytes(2) + name + b"\x00"
                chunk = b"\x02" + zlib.compress(raw)
                data[start:start+4+len(chunk)] = len(chunk).to_bytes(4) + chunk
            path.write_bytes(data)
            self.assertEqual(statuses(root), {(-32, 64): "minecraft:full", (-31, 65): "minecraft:biomes"})
            for broken in (data[:12300], data[:8196] + b"\x82" + data[8197:]):
                path.write_bytes(broken)
                with self.assertRaises(ValueError):
                    statuses(root)

    def test_require_unchanged_terrain(self):
        full = {(x, z): "minecraft:full" for x in range(107, 122) for z in range(425, 440)}
        partial = {**full, (107, 425): "minecraft:biomes"}
        log = "ARRIVAL server loadsBefore=81 newBefore=0 loadsDuring=88 newDuring=0"
        with redirect_stdout(StringIO()):
            terrain(full, full, log)
            for a, b, marker in ((full, partial, log), (partial, partial, log), (full, full, ""),
                                 (full, full, log.replace("newDuring=0", "newDuring=1")),
                                 (full, full, log.replace("newBefore=0", "newBefore=1"))):
                with self.assertRaises(ValueError):
                    terrain(a, b, marker)


if __name__ == "__main__":
    unittest.main()
