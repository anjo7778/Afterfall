#!/usr/bin/env bash
# Hosted runners only, from the root of a new checkout, without arguments. Tests the proposed ResidentStreet with plain Java 21:
# first all old checks of src/arrivalhost, unchanged, then the city of the player. No Gradle, no Minecraft, no mods, no network.
# At most about four minutes. Exit 0 only if both ran and passed.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
out=build/city-check
if [[ -e $out ]]; then echo "Refusing to reuse $out"; exit 1; fi
mkdir -p "$out"
timeout --kill-after=10 120 javac --release 21 -Xlint:all -d "$out" \
    src/arrivalcity/java/dev/afreach/ResidentStreet.java src/arrivalhost/check/dev/afreach/StreetCheck.java \
    src/arrivalcity/check/dev/afreach/OwnerCityCheck.java
timeout --kill-after=10 60 java -Xmx256m -cp "$out" dev.afreach.StreetCheck | tee "$out/street.txt"
timeout --kill-after=10 60 java -Xmx256m -cp "$out" dev.afreach.OwnerCityCheck | tee "$out/city.txt"
grep -q -x -E 'STREET CHECK: PASSED, [1-9][0-9]* checks' "$out/street.txt"
grep -q -x -E 'OWNER CITY CHECK: PASSED, [1-9][0-9]* checks' "$out/city.txt"
