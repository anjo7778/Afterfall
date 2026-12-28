"""Prepare the test JAR of the gun check: candidate_jar.py with its rules unchanged, but with GunCityCheck as fixture."""
import candidate_jar

FIXTURES = ("src/guncity/java",)


def main(argv=None):
    candidate_jar.FIXTURES = FIXTURES
    return candidate_jar.main(argv)


if __name__ == "__main__":
    raise SystemExit(main())
