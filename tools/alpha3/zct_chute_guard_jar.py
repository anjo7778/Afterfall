"""Derive the gun fixture for the chute guard trial in the full ZCT profile, and prepare its test JAR. Starts no game.

prepare                       Write a copy of the frozen GunCityCheck.java that asks LongTravel before each long teleport.
trial CANDIDATE CLASSES OUT   As in candidate_jar.py, with the fixtures of the gun run, the prototype guard and LongTravel.
"""
import sys

import candidate_jar
import safe_travel_jar

DERIVED = "build/alpha3-zct-chute-guard/java"
STAGED = "SafeTravel.arrived(player, level, pos)"
LONG = "LongTravel.ready(player, level)"
FIXTURES = (DERIVED, *(root for root in safe_travel_jar.FIXTURES if root not in (safe_travel_jar.DERIVED, "src/safetravel/java")),
            "src/chuteguard/java", "src/longtravel/java")


def derive(source):
    """Change the same single line as the staged run. The teleport itself stays as it was."""
    text = safe_travel_jar.derive(source)
    if text.count(STAGED) != 1:
        raise ValueError("The staged fixture no longer has exactly the one known call")
    return text.replace(STAGED, LONG)


def main(argv=None):
    argv = sys.argv[1:] if argv is None else argv
    if argv == ["prepare"]:
        frozen = candidate_jar.REPO / safe_travel_jar.FROZEN / safe_travel_jar.NAME
        target = candidate_jar.REPO / DERIVED / safe_travel_jar.NAME
        text = derive(frozen.read_text(encoding="utf8"))
        target.parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        target.write_text(text, encoding="utf8")
        print(f"Wrote {DERIVED}/{safe_travel_jar.NAME}, one line replaced")
        return 0
    candidate_jar.FIXTURES = FIXTURES
    return candidate_jar.main(argv)


if __name__ == "__main__":
    raise SystemExit(main())
