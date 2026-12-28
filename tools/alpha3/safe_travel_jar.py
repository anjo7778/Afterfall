"""Derive the gun fixture with safe travel from the frozen one, and prepare its test JAR. Starts no game.

prepare                       Write a copy of GunCityCheck.java in which only the line that teleports the player differs.
trial CANDIDATE CLASSES OUT   As in candidate_jar.py, with the fixtures of the smart chute run, the fuel recorder and SafeTravel.
"""
import sys

import candidate_jar
import fuel_record_jar

FROZEN = "src/guncity/java"
DERIVED = "build/alpha3-safe-travel/java"
NAME = "dev/afterfall/GunCityCheck.java"
FIXTURES = (DERIVED, *(root for root in fuel_record_jar.FIXTURES if root != FROZEN), "src/safetravel/java")
JUMP = "player.teleportTo(level, pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5, 0, 90);"
OLD = f"            case 0 -> {JUMP}\n"
NEW = f"""            case 0 -> {{
                if (SafeTravel.arrived(player, level, pos)) {JUMP}
                else step = 0;
            }}
"""


def derive(source):
    if source.count(OLD) != 1 or source.count("teleportTo(") != 1:
        raise ValueError("GunCityCheck.java no longer has exactly the one known teleport")
    return source.replace(OLD, NEW)


def main(argv=None):
    argv = sys.argv[1:] if argv is None else argv
    if argv == ["prepare"]:
        target = candidate_jar.REPO / DERIVED / NAME
        text = derive((candidate_jar.REPO / FROZEN / NAME).read_text(encoding="utf8"))
        target.parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        target.write_text(text, encoding="utf8")
        print(f"Wrote {DERIVED}/{NAME}, one line replaced")
        return 0
    candidate_jar.FIXTURES = FIXTURES
    return candidate_jar.main(argv)


if __name__ == "__main__":
    raise SystemExit(main())
