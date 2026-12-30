#!/usr/bin/env bash
# Hosted runners only, from the root of a new checkout with Java 21 and full history. No game, no mods, no world.
#   district-once.sh COMMIT   The commit in which src/districtroad and src/districtready were reviewed and frozen, all 40 digits.
# It stops if one of these two folders differs from that commit, patches copies, counts the sweeps with stand-ins, and compiles.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
if [[ $# != 1 || ! $1 =~ ^[0-9a-f]{40}$ ]]; then echo 'Give the full commit of the frozen inputs'; exit 1; fi
if ! git cat-file -e "$1^{commit}"; then echo 'This commit is not here. Check out with fetch-depth: 0'; exit 1; fi
frozen=(src/districtroad src/districtready)
if ! git cat-file -e "$1:src/districtroad/java/dev/afreach/RoadBirths.java" || ! git cat-file -e "$1:src/districtready/java/dev/afreach/RoadReady.java"; then
    echo 'This commit does not hold the frozen inputs'; exit 1
fi
if ! git diff --quiet "$1" -- "${frozen[@]}" || [[ -n $(git ls-files --others -- "${frozen[@]}") ]]; then echo 'The frozen inputs have changed'; exit 1; fi
copy=build/districtOnce/java
out=build/district-once-check
if [[ -e build/districtOnce || -e $out || -e build/districtRoad ]]; then echo 'Start from a new checkout'; exit 1; fi
mkdir -p "$copy/dev/afreach" "$out"
cp src/districtroad/java/dev/afreach/RoadBirths.java src/districtready/java/dev/afreach/RoadReady.java "$copy/dev/afreach/"
patch --batch --forward --fuzz=0 -p1 -d "$copy" < src/districtonce/take-ready.patch
echo 'Input pins:'
sha256sum src/districtroad/java/dev/afreach/{RoadBirths,RoadRows}.java src/districtready/java/dev/afreach/{RoadReady,OnceReady}.java \
    src/districtonce/take-ready.patch "$copy"/dev/afreach/*.java
timeout --kill-after=10 120 javac --release 21 -Xlint:all -d "$out" "$copy/dev/afreach/RoadReady.java" src/districtready/java/dev/afreach/OnceReady.java \
    src/districtonce/stub/dev/afreach/RoadBirths.java src/districtonce/stub/net/minecraft/core/BlockPos.java \
    src/districtonce/stub/net/minecraft/server/MinecraftServer.java src/districtonce/stub/net/minecraft/server/level/ServerLevel.java \
    src/districtonce/check/dev/afreach/RoadReadyCheck.java
timeout --kill-after=10 60 java -Xmx256m -cp "$out" dev.afreach.RoadReadyCheck
python3 -B tools/alpha3/district_road.py prepare
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # gradle.properties stays at 21.1.235.
timeout --kill-after=30 1200 ./gradlew -I src/districtroad/district-road.init.gradle -I src/districtready/district-ready.init.gradle \
    -I src/districtonce/district-once.init.gradle -PopenDayStub=true compileJava --no-daemon --no-configuration-cache
echo 'DISTRICT ONCE: ONE SWEEP PER CHECK, COMPILES WITH THE STUB'
