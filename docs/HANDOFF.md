# Handoff

**Branch:** `phase0/foundation`  
**Updated:** 2026-12-25  
**Do not push to `main`.**

## Current fact

Phase 0 is not exited. The integration mod builds on Minecraft 1.21.1, NeoForge 21.1.235, and Java 21. Unfinished alphas default off. No outbreak, settlement, or world-generation gameplay is implemented.

## Evidence

- Clean build: GitHub Actions run 51849069156, `BUILD SUCCESSFUL in 3m 3s`.
- Local tests: `AfterfallMetadataTest`, 3 tests, 0 failures.
- Dedicated server: headless `runServer` logged `Done (17.890s)!` and wrote `afterfall-common.toml` with every alpha flag false.
- Not run: development client, `runGameTestServer`, FPS, TPS, and a memory scene.

## Do not redo

- Do not recreate `feature/neoforge-1.21.1`. It is commit `4ac9dcc`.
- Do not commit a smaller Vineflower heap. The GitHub runner can use the default `-Xmx4g`. This sandbox cannot.
- Do not copy Colony Autopilot, ColonyOverhaul, or any other GPL-3.0 source into this All Rights Reserved mod.
- Do not pin Create, Lost Cities, a weapon mod, or a vehicle mod until a dedicated server and a client have launched with that exact file.

## Where the other decisions are

- Roadmap rewrite: `docs/roadmap-1.21.1-rewrite`, pull request stacked under the docs branches. It is not in this branch.
- Reuse audit: pull request #3. It still describes the migration as unpushed. That sentence is stale. The migration is `4ac9dcc`.
- Metadata filename and Java 21 workflow: also in pull request #4, which is a subset of this branch.

## Next milestone

One Windows development-client launch of this branch, with the log path recorded. That is the remaining Phase 0 check that this environment cannot do. Do not start Alpha 1 until that launch is recorded.
