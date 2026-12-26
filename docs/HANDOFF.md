# Handoff

**Branch:** `phase0/close-20261225`, based on `phase0/foundation` at `02c326d` with `docs/phase0-audit-initial-20261225` at `628c83f` merged in.  
**Updated:** 2026-12-25, by Claude  
**Do not push to `main`.**

## Current fact

The Phase 0 exit criteria are met. Afterfall builds and runs on Minecraft 1.21.1, NeoForge 21.1.235, and Java 21, on a dedicated server and on a Windows client. No gameplay is implemented. Every alpha flag defaults to off.

## This session

- The developer ran `runClient` on Windows and supplied the F3 screenshot. Claude read the client log, config, and options from the same checkout.
- Changed files: `README.md` and `docs/` only. No Java, Gradle, or workflow file differs from `phase0/foundation`.
- The code, roadmap, and audit are now on one branch. The earlier handoff files are merged into this one.
- Stale lines were corrected: the "unpushed migration" text, two answered open questions, and a table in the audit that did not render.

## Evidence

Full results are in [PHASE0.md](PHASE0.md).

- Build: GitHub Actions run 51849069156. Later pushes to `phase0/foundation` also passed.
- Game test: `All 1 required tests passed :)`.
- Dedicated server: `Done (17.890s)!`, and 20.06 TPS idle.
- Windows client: Afterfall in the mod list, a new world created and saved, 117 FPS under a 120 FPS limit.

## Not tested

- Uncapped FPS, reloading a saved client world, and any gameplay scene.
- Any third-party mod on the client. Lost Cities `1.21-8.4.8` has run on the dedicated server only.

## Decisions that still hold

- Do not recreate the migration. It is commit `4ac9dcc`.
- Afterfall uses GPL-3.0-only as recorded in LICENSE. Check source provenance and preserve attribution before reusing third-party code.
- Do not pin a third-party mod until a dedicated server and a client have both launched with that exact file.
- SCP content stays out of the project.
- Do not commit a smaller Vineflower heap. GitHub's runner works with the default.

## Pull requests

This branch contains the commits from pull requests #2 and #3. It covers the metadata and Java 21 changes in #4. #1 edits the retired 1.20.1 roadmap. If this branch is merged, those four can be closed.

## Next step

Alpha 1 is the next phase in the roadmap. Before gameplay code, audit existing 1.21.1 NeoForge mods for zombies, player needs, infection, and scavenging. The current audit has no candidates for them.

## Open decisions for the developer

- Whether Alpha 4 depends on MineColonies.
