#!/usr/bin/env bash
# Hosted runners only. Builds the opt-in ZCT candidate JAR once and checks its contents. No game and no mod download.
# The JAR stays on the runner. Never upload it. Exit 0 pass, anything else means there is no valid candidate.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
# The reviewed Afterfall sources and loader. A newer Alpha 1 base needs a new review and a new value here.
main=$(git rev-parse HEAD:src/main)
if [[ $main != 8b3b4e3* ]]; then echo "Unexpected src/main tree $main"; exit 1; fi
if [[ -n $(git status --porcelain --untracked-files=all -- src build.gradle gradle.properties LICENSE) ]]; then
    echo 'The sources differ from the commit'; exit 1
fi
grep -qx 'neo_version=21.1.235' gradle.properties || { echo 'Unexpected NeoForge version'; exit 1; }
if compgen -G 'build/libs/*' > /dev/null; then echo 'Start from a new checkout'; exit 1; fi

mkdir -p build
./gradlew -I tools/alpha3-candidate.init.gradle jar --no-daemon --no-configuration-cache
jars=(build/libs/*-zct-candidate.jar)
if [[ ${#jars[@]} != 1 || ! -f ${jars[0]} ]]; then echo 'Expected exactly one candidate JAR'; exit 1; fi
{
    echo "Commit $(git rev-parse HEAD), src/main $main"
    sha256sum "${jars[0]}"
    python3 -B tools/alpha3/candidate_jar.py inspect "${jars[0]}"
} 2>&1 | tee build/alpha3-candidate-jar.txt
