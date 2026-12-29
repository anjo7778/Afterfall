#!/usr/bin/env bash
# Hosted runners only, in a new checkout. Usage: alpha3-city-population.sh [folder with the ZCT JAR already downloaded]
# One new disposable world with ZCT Cities 0.58.0 alone, natural spawning on, at night, reopened once.
# Records zombies and server tick times, and checks one opened barrel. See city_population_check.py.
# Exit 0 complete record and exact loot, 1 failure, 2 incomplete. The numbers have no target. Nothing is retried or uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3CityPopulation
out=build/alpha3-city-population
python3 -B tools/alpha3/city_population_check.py prepare
python3 tools/alpha3/vehicle_profile.py "${1:-build/no-jars}" "$root" --download --zct-only
client=0
xvfb-run -a ./gradlew -I tools/alpha3-city-population.init.gradle runClient --no-daemon --no-configuration-cache \
    > "$out.log" 2>&1 || client=$?
grep -a -E 'AF_ZCT_(SAVE|LOOT)' "$out.log" || true # The population lines are long. The report sums them up.
if [[ $client != 0 ]]; then tail -n 70 "$out.log" | cut -c 1-1000; fi
result=0
python3 -B tools/alpha3/city_population_check.py judge "$root" --exit "$client" 2>&1 | tee "$out-report.txt" || result=$?
echo "Processors on this runner: $(nproc). City population check exit $result" | tee -a "$out-report.txt"
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The report only, no world data or files.
    { echo '```text'; cat "$out-report.txt"; echo '```'; } >> "$GITHUB_STEP_SUMMARY"
fi
exit "$result"
