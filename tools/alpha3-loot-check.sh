#!/usr/bin/env bash
# Hosted runners only. Usage: alpha3-loot-check.sh [folder with the ZCT JAR already downloaded]
# One fresh disposable world with ZCT Cities 0.58.0 alone. The JAR comes from its pinned link and its hash is checked.
# Exit 0 pass, 1 failure, 2 incomplete evidence. Nothing is retried.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3LootCheck
mkdir -p build
# An earlier Gradle step may have created the empty run folder. A folder with content stays and is refused below.
rmdir "$root" 2>/dev/null || true
python3 tools/alpha3/vehicle_profile.py "${1:-build/no-jars}" "$root" --download --zct-only
client=0
xvfb-run -a ./gradlew -I tools/alpha3-loot.init.gradle runClient --no-daemon --no-configuration-cache \
    > build/alpha3-loot.log 2>&1 || client=$?
grep -a -E 'AF_ZCT_(SAVE|LOOT)' build/alpha3-loot.log || true
if [[ $client != 0 ]]; then tail -n 70 build/alpha3-loot.log; fi
python3 -B tools/alpha3/loot_persist_check.py "$root" --exit "$client" 2>&1 | tee build/alpha3-loot-report.txt
