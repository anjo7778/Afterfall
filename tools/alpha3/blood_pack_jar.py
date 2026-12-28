"""Prepare the test JAR of the blood pack trial: candidate_jar.py unchanged, with the visits, the observer and the trial."""
import candidate_jar

FIXTURES = ("src/guncity/java", "src/stacklimit/java", "src/bloodpack/java")


def main(argv=None):
    candidate_jar.FIXTURES = FIXTURES
    return candidate_jar.main(argv)


if __name__ == "__main__":
    raise SystemExit(main())
