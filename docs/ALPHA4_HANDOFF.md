# Alpha 4 settlement persistence

2026-12-26 · Independent foundation on codex/alpha4-survivors from draft #6 at ebf4c2d.
Earlier phases and every roadmap exit gate remain open. No integration into main.

## Scope

- Server callers use SettlementData.get(server) for each operation on the server thread. The existing alpha4Settlements switch defaults off and skips even opening storage. Do not retain a handle across configuration changes. No automatic registration, commands, spawns or world ticks yet.
- Supply a stable survivor UUID once, including on entity reattachment. Register first, then recruit by ID after the caller checks authority and consent. One optional home per survivor prevents duplicate membership across player and faction sites. Profiles store independent skills (0–10), unmet needs (0–100), role and personality. Starting skills are provisional.
- Overworld data/afterfall_settlements.dat uses Version 1 and stable enum names. Existing saves and district data are untouched. Unknown versions, duplicate IDs, dangling membership and invalid profiles disable access to the decoded ledger. Keep a backup before any experiments.
- Each site has an owner kind and UUID, Overworld X/Z and an optional active project. Supply one project on founding. Checkpoints use absolute completed units tied to that site and project. Duplicate, stale and excessive updates fail. There is no executor, material accounting, queue or simulation yet.
- Reviewed ROADMAP, HANDOFF, Alpha 2 utility handoff, PR #6 and REUSE_AUDIT. Original code only. No MineColonies dependency. Before adapting Colony Autopilot, verify revision, files, dependencies and GPL compatibility, record provenance and dated changes, preserve notices and distribute corresponding source as required by the audit.

## Evidence and next steps

Java 21, Minecraft 1.21.1, NeoForge 21.1.235. Three direct roster checks passed first. Offline Gradle build with --max-workers=1 --no-parallel --no-daemon --no-configuration-cache passed 25/25 JUnit tests including five settlement tests. Compressed NBT reopened two sites 5,000 blocks apart at 4/12 and 8/12. Both resumed to 5/12 and 9/12 through a second codec round trip. Tests also cover duplicate registration, cross-site recruitment, unsupported versions and orphan records.

Local evidence in B:\Dev\Evidence\af4-npc and logs in B:\Dev\Logs\af4-npc.

## Live identity and dedicated restart

The [f766c50 branch run](https://github.com/anjo7778/Afterfall/actions/runs/51933170570) passed all 35 required GameTests, including DimensionDataStorage reopening. PRs #5 and #6 remain open. This branch stays independent of the Phase 2, 3 and 5 trials.

Use SettlementData.register(villager, ...), recruit(villager, home) and resolve(villager) for live villagers. These server-thread entry points check the currently indexed instance and config on every call. The saved vanilla UUID is the survivor ID. Resolution performs one map lookup, never spawns an entity and never retains the old object. Losing a loaded reference leaves the membership intact. A caller still has to check authority and consent. No save format change.

Run the dedicated fixture separately from the normal build with Java 21 and NeoForge 21.1.235.

```sh
./gradlew alpha4RestartCheck -Palpha4RestartCheck --no-daemon --no-parallel --max-workers=1 --no-configuration-cache
```

Only that profile includes src/alpha4Check. It creates a fresh build/alpha4-world-* directory, selects loopback ports, and runs three sequential server JVMs against one disposable flat world. The normal push workflow runs the ordinary build and GameTests. It does not launch this profile.

| Server | Phase 4 | Observed result |
| --- | --- | --- |
| 1 | On | Registered two villagers and recruited one per site. Projects resumed from 4/12 and 5/12 to 5/12 and 6/12. |
| 2 | Off | Both entities survived. Registration, recruitment and profile access were unavailable. The ledger matched the first save byte for byte. |
| 3 | On | Restored both owners, memberships, profiles and projects at 5/12 and 6/12. Work advanced to 6/12 and 7/12. |

Every pass removed both chunk tickets, observed both chunks absent and both entities removed with UNLOADED_TO_CHUNK, then reloaded distinct objects with the same UUIDs. Each site had one villager in the test area. The enabled ledger held exactly two citizens and two sites. Duplicate registration, cross-recruitment, stale references and repeated checkpoints failed.

These are scripted, stationary vanilla villagers at X 4008 and 12008, Z 4008. Player and faction owners are fixture IDs. No client joined. Work units are scripted and no blueprint blocks were placed. This verifies the persistence path on a development server. Keep phase gates open pending playable recruitment, death and conversion rules, guided construction with material debits, distant simulation and production-server checks. Wait for stable responder identity, utility, warehouse and placement contracts before linking other phases.

The final local run used loopback ports 56066, 51206 and 51246. Unload ticks were 61, 62 and 62. Reload checks passed at ticks 101, 105 and 102. Logs are in B:\Dev\Evidence\af4-npc\restart-8044751668696045333. The initial script failed before launch on Groovy filename interpolation. The first complete run used the default flat preset fallback. The verified rerun supplies explicit terrain layers and logged no server errors.
