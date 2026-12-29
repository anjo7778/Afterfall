#!/usr/bin/env bash
# Hosted runners only. Usage: alpha3-reconciled.sh GAME_SCRIPT, for example tools/alpha3-zct-chute-guard.sh
# Runs the original trial with all its checks once and unchanged, then adds the reconciled verdict next to the original one.
# Exit 0 original pass or only provably burned coal, 10 rejected, 11 evidence missing, otherwise the original exit.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ $# != 1 ]]; then echo 'Name the game script'; exit 1; fi
original=0
bash tools/alpha3-fuel-accounting.sh "$1" || original=$?
mkdir -p build
result=0
python3 -B tools/alpha3/reconciled_check.py build/alpha3GunCheck --game-exit "$original" 2>&1 \
    | tee build/alpha3-reconciled.txt || result=$?
echo "Original exit $original, reconciled exit $result" | tee -a build/alpha3-reconciled.txt
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The verdicts and figures only, no world data or files.
    { echo '```text'; grep -E '^(ORIGINAL|RECONCILED|ACCOUNT|EXPLAINED|REJECTED|INCOMPLETE|Original)' build/alpha3-reconciled.txt
        echo '```'; } >> "$GITHUB_STEP_SUMMARY"
fi
exit "$result"
