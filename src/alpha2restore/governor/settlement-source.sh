#!/usr/bin/env bash
# Only the existing public settlement implementation and its required Java sources.
# No external Gradle files, assets, plugins, player data or startup hooks.
set -euo pipefail
test "$GOV_CHECK" = true
test "$GITHUB_ACTIONS" = true
revision=e59c4b0dff188480bf4e5ab7e56525bcdf03c307
stage="$RUNNER_TEMP/settlement-source"
git init -q "$stage"
git -C "$stage" remote add origin https://github.com/anjo7778/Afterfall.git
git -C "$stage" fetch --no-tags --depth=1 --filter=blob:none origin "$revision"
test "$(git -C "$stage" rev-parse FETCH_HEAD)" = "$revision"
base=src/main/java/dev/afterfall
units=(
  CampArrival CampExpansion CampGrowth CampGuard CampHistory CampJournal CampLayout
  CampLife CampMarket CampOrigins CampRecovery CampSalvage CampStock CampWorkshop
  CivilianDelivery Construction ConstructionCommands DeliveryReceipts Depot Governor
  GovernorAnnex GovernorCommands GovernorLots GovernorReports GovernorSurvey GuardPatrol
  LocalResponders PaidCellResolution Ration RefundJournal Responder SettlementData
  SettlementRoster SquadOrder SupplyWarehouse WarehouseBarrel
)
paths=()
for name in "${units[@]}"; do paths+=("$base/$name.java"); done
git -C "$stage" restore --source="$revision" --worktree -- "${paths[@]}"
for path in "${paths[@]}"; do
  test -f "$stage/$path" && test ! -L "$stage/$path" || exit 1
  test "$(git hash-object --no-filters "$stage/$path")" = "$(git -C "$stage" rev-parse "$revision:$path")"
done
# Overlay only the disposable checkout. Retain the Phase 2 entry point and defaults.
for path in "${paths[@]}"; do cp "$stage/$path" "$path"; done
echo "Verified ${#paths[@]} public Java sources from $revision"
