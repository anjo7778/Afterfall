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

Local evidence in B:\Dev\Evidence\af4-npc and logs in B:\Dev\Logs\af4-npc. High concurrent load deferred local GameTests to the branch push workflow. Check the NeoForge build job for settlementStorageSurvivesReopen, which reopens a disposable DimensionDataStorage with sites 8,000 blocks apart. Reproduce with ./gradlew runGameTestServer -Palpha1GameTestCheck --max-workers=1 in an isolated checkout.

Coordinates alone do not exercise chunk unloading. Next verify config transitions and actual entity reattachment through chunk unload and a dedicated restart in a disposable world. Then test guided work and resource debits before enabling any distant simulation. Wait for stable responder identity, metered utility/warehouse APIs and world placement contracts before linking Phases 1–3. No live saves used.
