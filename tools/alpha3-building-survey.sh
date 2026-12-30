#!/usr/bin/env bash
# Hosted runners only, in a new checkout, with the quarter 0 to 3. One new world, one process, one report about what stands in Calvale.
# Exit 0 the report was made, 1 a failed run or incomplete land. Exit 0 is a measurement, not a verdict. Nothing is uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
export ORG_GRADLE_PROJECT_neo_version=21.1.262
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3Survey
log=build/alpha3-building-survey.log
mkdir -p build
python3 tools/alpha3/vehicle_profile.py build/no-jars "$root" --download --zct-only
code=0
xvfb-run -a ./gradlew -I tools/alpha3-building-survey.init.gradle runClient "-Palpha3SurveyQuarter=$1" \
    --no-daemon --no-configuration-cache > "$log" 2>&1 || code=$?
grep -a -E 'AF_ZCT_SURVEY|buildings fitted' "$log" | cut -c 1-300 || true
if [[ $code != 0 ]]; then tail -n 60 "$log" | cut -c 1-600; exit 1; fi
python3 -B tools/alpha3/building_survey.py "$root/saves/zct-survey" "$1"
