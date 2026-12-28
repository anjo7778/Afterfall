#!/usr/bin/env bash
# Hosted runners only. Usage: alpha3-fuel-accounting.sh GAME_SCRIPT, for example tools/alpha3-safe-travel.sh
# Call this instead of the game script. It runs that script unchanged and once, and then always judges the engine fuel.
# So the fuel verdict cannot be left out, also after a crash. The strict result is kept and never improved.
# Exit: the game script's exit if that is not 0 or 3. Otherwise 8 fuel failed, 9 fuel evidence missing, or the game script's exit.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
script=${1:?Name the game script}
if ! grep -q 'alpha3-fuel-record.init.gradle' "$script"; then echo 'That script does not record engine fuel'; exit 1; fi
game=0
bash "$script" || game=$?
mkdir -p build
python3 -B tools/alpha3/fuel_accounting_check.py build/alpha3GunCheck --game-exit "$game" 2>&1 \
    | tee build/alpha3-fuel-accounting.txt
