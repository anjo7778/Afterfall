"""Prepare the test JAR of the smart chute run with the read-only fuel recorder added. It starts no game."""
import candidate_jar
import chute_watch_jar

FIXTURES = (*chute_watch_jar.FIXTURES, "src/fuelrecord/java")


def main(argv=None):
    candidate_jar.FIXTURES = FIXTURES
    return candidate_jar.main(argv)


if __name__ == "__main__":
    raise SystemExit(main())
