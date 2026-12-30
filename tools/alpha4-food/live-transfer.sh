#!/usr/bin/env bash
# Launched only by the hosted test profile inside a clean public checkout.
set -euo pipefail
[[ "$HOST" == github-hosted && "$GITHUB_ACTIONS" == true && ! -e run && ! -e eula.txt ]]
root="$FOOD_TOOLS"
checkpoint=$(mktemp -d "$RUNNER_TEMP/food-proof-XXXXXXXX")
step=0
for phase in reserve away deliver verify; do
  step=$((step+1))
  output="$root/$phase.log"
  status=0
  echo "Opening $step ($phase)"
  env -i HOME="$root/home" TMPDIR="$root/tmp" LANG=C.UTF-8 PATH="$root/jdk/bin:/usr/bin:/bin" \
    JAVA_HOME="$root/jdk" GRADLE_USER_HOME="$root/gradle-home" GITHUB_ACTIONS=true \
    RUNNER_ENVIRONMENT="$HOST" RUNNER_TEMP="$RUNNER_TEMP" FOOD_STAGE="$phase" FOOD_DIR="$checkpoint" FOOD_RUN="$PWD/run" \
    timeout --kill-after=15s 20m "$root/gradle-9.2.1/bin/gradle" \
    --no-daemon --no-parallel --no-configuration-cache --no-build-cache --no-scan --max-workers=1 --console=plain \
    -Porg.gradle.java.installations.auto-detect=false -Porg.gradle.java.installations.auto-download=false \
    "-Porg.gradle.java.installations.paths=$root/jdk" -Palpha1GameTestCheck runGameTestServer > "$output" 2>&1 || status=$?
  if grep -qE 'AF_TRANSFER_FAIL|: error:|Compilation failed' "$output" || [[ ! -f "$checkpoint/$phase" ]]; then
    echo "Transfer check failed at $phase, process status $status"
    grep -Eo 'AF_TRANSFER_FAIL [A-Za-z-]+|[A-Za-z]+\.java:[0-9]+: error: [A-Za-z ]+|[A-Za-z]+Exception:|LiveFoodTransfer.java:[0-9]+|FridgeBlock.java:[0-9]+|Could not resolve|Could not download|[A-Za-z]+Error:' "$output" | sort -u | head -20 || true
    exit 1
  fi
  [[ ! -e "$checkpoint/graceful" && ! -e eula.txt && ! -e run/gameTestServer/eula.txt ]]
  [[ "$(find "$checkpoint" -maxdepth 1 -name 'process-*' | wc -l)" == "$step" ]]
  mapfile -t ledgers < <(find run -type f -name afterfall_settlements.dat)
  [[ "${#ledgers[@]}" == 1 && -s "${ledgers[0]}" ]]
  data=$(dirname "${ledgers[0]}")
  [[ -s "$data/../region/r.-188.-188.mca" ]]
  if [[ "$step" -gt 1 ]]; then
    sha256sum --check --status "$root/witnesses"
  fi
  [[ "$status" == 0 && -f "$checkpoint/$phase" ]]
  if compgen -G "$checkpoint/*-armed" > /dev/null; then exit 1; fi
  grep -qF 'BUILD SUCCESSFUL' "$output"
  case "$phase" in
    reserve) line="Fridge 4 plus 3 reserved, empty destination in a different chunk" ;;
    away) line="Destination absent at sampled boundaries only, two attempts deferred, reservation and governor preserved" ;;
    deliver) line="Returned and delivered once, 4 plus 3, spent 20 FE, unchanged serialized state after each refusal" ;;
    verify) line="Reload preserved both histories, one receipt and one bread, serialized images unchanged after each retry" ;;
  esac
  if [[ "$phase" != verify ]]; then
    sha256sum "$checkpoint/$phase.dat" >> "$root/witnesses"
    # Archive the entire disposable world's ticket file. No inference about tickets after the probes.
    if [[ -e "$data/chunks.dat" ]]; then
      [[ -f "$data/chunks.dat" && ! -L "$data/chunks.dat" ]]
      mv -- "$data/chunks.dat" "$checkpoint/tickets-$phase.dat"
    fi
  fi
  echo "$line" | tee -a "$GITHUB_STEP_SUMMARY"
done
