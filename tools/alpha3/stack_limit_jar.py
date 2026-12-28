"""Prepare the test JAR of the stack limit observation: candidate_jar.py unchanged, with GunCityCheck and StackLimitWatch."""
import candidate_jar

FIXTURES = ("src/guncity/java", "src/stacklimit/java")


def main(argv=None):
    candidate_jar.FIXTURES = FIXTURES
    return candidate_jar.main(argv)


if __name__ == "__main__":
    raise SystemExit(main())
