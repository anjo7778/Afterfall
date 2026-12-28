#!/usr/bin/env bash
# Hosted runners only, in a separate job and new checkout, right after alpha3-candidate-jar.sh has passed there.
# Usage: alpha3-candidate-262.sh [folder with mod JARs already downloaded]
# Runs the unchanged alpha3-candidate-trial.sh on NeoForge 21.1.262, with the candidate that was built on 21.1.235.
# gradle.properties stays at 21.1.235. Nothing is uploaded, installed or retried.
# Exit 0 pass, 1 to 5 as in alpha3-candidate-trial.sh, 6 no proof that 21.1.262 and the same candidate were used.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
neoforge=21.1.262
# Set for the whole job, the override would also have changed the build of the candidate.
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
jars=(build/libs/*-zct-candidate.jar)
if [[ ${#jars[@]} != 1 || ! -f ${jars[0]} ]] || ! grep -q '^PASS ' build/alpha3-candidate-jar.txt; then
    echo 'Run alpha3-candidate-jar.sh first'; exit 1
fi
before=$(sha256sum "${jars[0]}")

# Gradle's own way to set a project property from outside. It replaces the value from gradle.properties, like -P.
export ORG_GRADLE_PROJECT_neo_version=$neoforge
./gradlew -q properties --property neo_version --no-daemon --no-configuration-cache > build/alpha3-candidate-262-version.txt
if ! grep -qx "neo_version: $neoforge" build/alpha3-candidate-262-version.txt; then
    echo 'Gradle did not take the NeoForge version'; cat build/alpha3-candidate-262-version.txt; exit 1
fi

trial=0
bash tools/alpha3-candidate-trial.sh "$@" || trial=$?
loader=0
python3 -B tools/alpha3/loader_check.py build/alpha3StateCheck --neoforge "$neoforge" 2>&1 \
    | tee build/alpha3-candidate-262-report.txt || loader=$?
if [[ $(sha256sum "${jars[0]}") != "$before" ]]; then echo 'The candidate JAR changed during the trial'; loader=6; fi
echo "NeoForge $neoforge, candidate $before"
echo "Trial exit $trial, loader exit $loader"
if [[ $trial != 0 ]]; then exit "$trial"; fi
exit "$loader"
