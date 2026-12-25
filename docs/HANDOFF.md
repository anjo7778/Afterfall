# Handoff

**Branch:** `phase0/foundation`  
**Updated:** 2026-12-25  
**Do not push to `main`.**

## Current fact

Phase 0 is not exited. The integration mod builds on Minecraft 1.21.1, NeoForge 21.1.235, and Java 21. Unfinished alphas default off. No outbreak, settlement, or world-generation gameplay is implemented.

## Evidence

- Clean build: GitHub Actions run 51849069156, `BUILD SUCCESSFUL in 3m 3s`.
- Local tests: `AfterfallMetadataTest`, 3 tests, 0 failures.
- Game test: `runGameTestServer` logged `All 1 required tests passed :)`.
- Dedicated server: headless `runServer` logged `Done (17.890s)!` on a new world and wrote `afterfall-common.toml` with every alpha flag false.
- Idle baseline, Lost Cities not loaded, level `lostcities-smoke`: `20.06 ticks per second` over 9.97 seconds, RSS 692732 kB, restart `Done (6.987s)!`.
- Client: `runClient` failed with `glfwInit failed`. No window opened. FPS was not measured.

## Do not redo

- Do not recreate `feature/neoforge-1.21.1`. It is commit `4ac9dcc`.
- Do not commit a smaller Vineflower heap. The GitHub runner can use the default `-Xmx4g`. This sandbox cannot.
- Do not copy Colony Autopilot, ColonyOverhaul, or any other GPL-3.0 source into this All Rights Reserved mod.
- Do not pin Create, Lost Cities, a weapon mod, or a vehicle mod until a dedicated server and a client have launched with that exact file.

## Where the other decisions are

- Roadmap rewrite: `docs/roadmap-1.21.1-rewrite`, pull request stacked under the docs branches. It is not in this branch.
- Reuse audit: pull request #3. Candidate mods stay unpinned. Lost Cities `1.21-8.4.8` loaded and generated buildings on the dedicated server only.
- Metadata filename and Java 21 workflow: also in pull request #4, which is a subset of this branch.

## Next milestone

One Windows development-client launch of this branch, with the log path recorded. `runClient` in this environment died at `glfwInit failed`, so that launch has not happened. Do not start Alpha 1 until it is recorded.
