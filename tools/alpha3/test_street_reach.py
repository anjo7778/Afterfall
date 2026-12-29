"""Offline checks for street_reach_check.py on synthetic logs. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import city_street_check
import street_reach_check

REPO = Path(__file__).resolve().parents[2]


def reach(*, missing=0, follow=35, near=2, far=0, street=15, asked=30, ends=1, zombies="1f2e3d4c:0:true:true;2f2e3d4c:-9:false:false",
          stops=city_street_check.STOPS):
    """Each group has twice as many places as asked. The numbers say how many places reach the player."""
    groups = {"near": (5, near), "far": (5, far), "street": (asked, street), "indoors": (0, 0), "below": (10, 1), "above": (10, 0)}
    lines = []
    for stop in stops:
        lines += [f"AF_ZCT_NIGHT stop={stop} x=3182 y=77 z=-1944 on=Block{{zct:road}}",
                  f"AF_ZCT_REACH begin x=3182 y=77 z=-1944 missing={missing} follow={follow} "
                  + " ".join(f"{key}={2 * count},{count}" for key, (count, _) in groups.items())]
        for key, (count, good) in groups.items():
            for i in range(count):
                lines.append(f"AF_ZCT_REACH at={key} x={3200 + i} y=77 z=-1944 reach={str(i < good).lower()} steps=28 end=3190,77,-1944")
        lines += [f"AF_ZCT_REACH end asked={sum(count for count, _ in groups.values())}"] * ends
        lines.append(f"AF_ZCT_REACH zombies={zombies}")
    return "\n".join([*lines, "AF_ZCT_NIGHT end stops=2", "AF_ZCT_REACH zombies=9f2e3d4c:0:true:true"])


class ReachTest(unittest.TestCase):
    def judge(self, log, street=0):
        with TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "logs").mkdir()
            (root / "logs/part2.log").write_text(log, encoding="utf8")
            with mock.patch.object(city_street_check, "main", return_value=street) as frozen, redirect_stdout(StringIO()) as out:
                code = street_reach_check.main(["judge", str(root), "--exits", "0", "3"])
        self.assertEqual(["judge", str(root), "--exits", "0", "3"], frozen.call_args.args[0])
        return code, out.getvalue()

    def test_shares_and_real_zombies(self):
        code, out = self.judge(reach())
        self.assertEqual(0, code, out)
        for text in ("under open sky at street height: 60 places, 30 asked, 15 reach the player, 50%, 28 steps", "street 30 (94%)", "below 2 (6%)",
                     "(3190, 77, -1944) 15x", "on the street: 1 different ones, 1 with a way", "elsewhere: 1 different ones, 0 with a way",
                     "RELEASE: BLOCKED"):
            self.assertIn(text, out)
        code, out = self.judge(reach(zombies="-"))  # No zombie nearby is a result, not a gap.
        self.assertEqual(0, code, out)
        self.assertIn("on the street: 0 different ones", out)

    def test_controls_and_gaps_are_incomplete(self):
        for text, log in (("method is not proven", reach(near=0)), ("1 of 5 far places", reach(far=1)), ("3 chunks around", reach(missing=3)),
                          ("walks 40 blocks", reach(follow=40)), ("needs 20", reach(asked=19)), ("no way along the street", reach(street=0)),
                          ("not asked exactly once", reach(ends=0)), ("but the start says", reach().replace("at=below x=3200", "at=belo x=3200")),
                          ("found ('street1',)", reach(stops=("street1",))), ("found ()", ""),
                          ("no records of real zombies", reach().replace("REACH zombies", "REACH other"))):
            with self.subTest(text):
                code, out = self.judge(log)
                self.assertEqual(2, code, out)
                self.assertIn(text, out)
                self.assertIn("STREET REACH: INCOMPLETE", out)

    def test_exit_of_the_street_check_is_kept(self):
        for street in (1, 2):
            for log, own in ((reach(), 0), (reach(near=0), 2)):
                code, out = self.judge(log, street)
                self.assertEqual(street, code)
                self.assertIn(f"EXITS: city streets {street}, street reach {own}.", out)


class ReachFilesTest(unittest.TestCase):
    def read(self, name):
        return (REPO / name).read_text(encoding="utf8")

    def test_watcher_only_asks(self):
        source = self.read("src/streetreach/java/dev/afterfall/StreetReach.java")
        for text in ("addFreshEntity", "setBlock", "discard(", "teleportTo", "level.getChunk(", "RegionTicket", "moveTo(", "setTarget", "zombie.getNavigation",
                     "zombie.set", "player.set"):
            self.assertNotIn(text, source)
        self.assertEqual(1, source.count("createPath("))
        self.assertIn(f"int STREET = {city_street_check.LEVEL};", source)
        for name in street_reach_check.GROUPS:
            self.assertIn(f"{name.upper()}(", source)
        self.assertNotIn("streetreach", self.read("build.gradle"))

    def test_script(self):
        script, kept = self.read("tools/alpha3-street-reach.sh"), self.read("tools/alpha3-city-street.sh")
        order = [script.index(text) for text in ("!= github-hosted", "neo_version=21.1.262", "city_street_check.py prepare", "sha256sum", "sha512sum",
                                                 "alpha3ExplorePart=1", "play 2 -I tools/alpha3-city-street.init.gradle -I tools/alpha3-street-reach.init.gradle",
                                                 "street_reach_check.py judge", "tile_owner.py saves")]
        self.assertEqual(sorted(order), order)
        pinned = [line for line in kept.splitlines() if "https://cdn" in line or "sum -c" in line or "vehicle_profile.py" in line]
        self.assertEqual(5, len(pinned))
        for line in pinned:
            self.assertIn(line, script)
        for text in ("rm -", "upload-artifact"):
            self.assertNotIn(text, script)


if __name__ == "__main__":
    unittest.main()
