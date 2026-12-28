"""Prepare the test JAR of the smart chute diagnostic: the fixtures of the blood pack run that crashed, plus the watch."""
import blood_pack_jar
import candidate_jar

FIXTURES = (*blood_pack_jar.FIXTURES, "src/chutewatch/java")


def main(argv=None):
    candidate_jar.FIXTURES = FIXTURES
    return candidate_jar.main(argv)


if __name__ == "__main__":
    raise SystemExit(main())
