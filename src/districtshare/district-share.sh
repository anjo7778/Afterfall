#!/usr/bin/env bash
# Hosted runners only, from the root of a new checkout with Java 21 and full history. No game, no mods, no world.
#   district-share.sh COMMIT   The commit in which src/districtroad, src/districtready and src/districtonce were frozen, all 40 digits.
# It stops if one of these folders differs from that commit, patches copies, counts all reads with stand-ins, and compiles.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
if [[ $# != 1 || ! $1 =~ ^[0-9a-f]{40}$ ]]; then echo 'Give the full commit of the frozen inputs'; exit 1; fi
if ! git cat-file -e "$1^{commit}"; then echo 'This commit is not here. Check out with fetch-depth: 0'; exit 1; fi
frozen=(src/districtroad src/districtready src/districtonce)
for folder in "${frozen[@]}"; do
    if ! git cat-file -e "$1:$folder"; then echo "This commit does not hold $folder"; exit 1; fi
done
if ! git diff --quiet "$1" -- "${frozen[@]}" || [[ -n $(git ls-files --others -- "${frozen[@]}") ]]; then echo 'The frozen inputs have changed'; exit 1; fi
copy=build/districtOnce/java
out=build/district-share-check
if [[ -e build/districtOnce || -e $out || -e build/districtRoad ]]; then echo 'Start from a new checkout'; exit 1; fi
mkdir -p "$copy/dev/afreach" "$out"
cp src/districtroad/java/dev/afreach/{RoadBirths,RoadRows}.java src/districtready/java/dev/afreach/RoadReady.java "$copy/dev/afreach/"
patch --batch --forward --fuzz=0 -p1 -d "$copy" < src/districtonce/take-ready.patch
patch --batch --forward --fuzz=0 -p1 -d "$copy" < src/districtshare/shared-snapshot.patch
echo 'Input pins:'
sha256sum src/districtroad/java/dev/afreach/{RoadBirths,RoadRows}.java src/districtready/java/dev/afreach/{RoadReady,OnceReady}.java \
    src/districtonce/take-ready.patch src/districtshare/shared-snapshot.patch src/districtshare/java/dev/afreach/RoadHeights.java "$copy"/dev/afreach/*.java
python3 -B tools/alpha3/district_road.py prepare
stub=src/districtshare/stub
timeout --kill-after=10 120 javac --release 21 -Xlint:all -d "$out" src/arrivalcity/java/dev/afreach/ResidentStreet.java \
    build/districtRoad/java/dev/afreach/{RoadShape,RoadEdges}.java "$copy"/dev/afreach/{RoadBirths,RoadReady,RoadRows}.java \
    src/districtready/java/dev/afreach/OnceReady.java src/districtshare/java/dev/afreach/RoadHeights.java src/districtroad/stub/dev/afreach/OpenDay.java \
    "$stub"/dev/afreach/RoadLand.java "$stub"/net/minecraft/core/BlockPos.java "$stub"/net/minecraft/core/registries/Registries.java \
    "$stub"/net/minecraft/server/MinecraftServer.java "$stub"/net/minecraft/server/level/ServerLevel.java "$stub"/net/minecraft/world/level/ChunkPos.java \
    src/districtroad/check/dev/afreach/RoadRowsCheck.java src/districtshare/check/dev/afreach/SharedSnapshotCheck.java
for check in RoadRowsCheck SharedSnapshotCheck; do
    timeout --kill-after=10 120 java -Xmx256m -cp "$out" "dev.afreach.$check"
done
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # gradle.properties stays at 21.1.235.
timeout --kill-after=30 1200 ./gradlew -I src/districtroad/district-road.init.gradle -I src/districtready/district-ready.init.gradle \
    -I src/districtonce/district-once.init.gradle -I src/districtshare/district-share.init.gradle -PopenDayStub=true compileJava \
    --no-daemon --no-configuration-cache
echo 'DISTRICT SHARE: ONE SNAPSHOT, COMPILES WITH THE STUB'
