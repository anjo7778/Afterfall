# Handoff

## Update after the migration was pushed

- **When:** 2026-12-25, later the same day.
- **Branch:** `docs/phase0-audit-initial-20261225`.
- **Supersedes:** the "migration is not on GitHub" lines below. Those described this branch at the time they were written.

The NeoForge migration is commit `4ac9dcc` on `feature/neoforge-1.21.1`. Phase 0 code is on `phase0/foundation`. This documentation branch does not contain that code. Phase 0 is not exited.

Verified there, not on this branch: GitHub Actions run 51849069156 (`BUILD SUCCESSFUL in 3m 3s`) and a headless dedicated server log `Done (17.890s)!`. The development client, FPS, TPS, and a memory scene are still unverified.

`docs/REUSE_AUDIT.md` now has a public candidate check for Create 6.0.10, Lost Cities 1.21-8.4.12, Point Blank: Jelly 2.1.0, and Immersive Vehicles 25.0.0. None is pinned. Lost Cities `1.21-8.4.8` was the one file downloaded. Its SHA-256 matched the Hunters lock, its jar requests NeoForge `[21.0,)`, and a headless server on NeoForge 21.1.235 reached `Done` with it loaded. Spawn was not a city. Forceloading highway hub chunk `82, -74` produced building blocks (quartz, terracotta, stained glass, iron bars). The jar was not committed and is not pinned.

## This session

- **When:** 2026-12-25
- **Assistant:** Grok
- **Branch:** `docs/roadmap-1.21.1-rewrite`
- **Base:** `docs/ai-handoff-guidelines-20261225` (open pull request #2, commit `268badaefade3479600e419609edb39c4113cbf8`)
- **Documentation commits on this branch:** `97accbc`, `f3ea78d`, `1c91539`, `a24f3c9`, plus the commit that adds this list
- **Not touched:** local `feature/neoforge-1.21.1`. That branch is not on GitHub. No Gradle, Java, or gameplay files were changed.

## Changed files

- `docs/ROADMAP.md` — rewritten for Minecraft 1.21.1, NeoForge, Java 21. The 1.20.1 Forge plan is retired.
- `docs/REUSE_AUDIT.md` — new. Inspection record and checklist. Nothing is approved for code reuse.
- `docs/HANDOFF.md` — this file.
- `docs/TESTING.md` — marked legacy. Old 1.20.1 text kept.
- `README.md` — roadmap-status section only. The handoff rules from pull request #2 are unchanged.

## Status labels

| Area | State |
| --- | --- |
| 1.21.1 NeoForge migration | Unverified. MDK and wrapper were copied locally and have not been pushed. |
| Gameplay systems in this repository | Not implemented. `src` is still the empty 1.20.1 Forge scaffold. |
| This roadmap | Proposed. Not an implementation permit until the pull request is merged. |
| Builds or game tests this session | None. No Gradle command was run. |

## Decisions

- Target is Minecraft 1.21.1, NeoForge, Java 21, VS Code, a curated pack plus a custom integration mod.
- SCP content is removed from the active roadmap, including post-1.0. Ordinary military bases, hospitals, quarantine and outbreak medical research stay allowed.
- Do not implement gameplay until Phase 0 verifies a pushed NeoForge build and a development client launch.
- Do not copy GPL-3.0 MineColonies or Colony Autopilot code into Afterfall while Afterfall remains All Rights Reserved.
- Pull request #1 should be closed as superseded after this roadmap merges. Do not merge #1 on top of this file.

## Next step

Phase 0 is not exited. `runGameTestServer` passed. An idle dedicated server held 20.06 TPS at 692732 kB RSS. `runClient` failed with `glfwInit failed`, so FPS is not recorded. Do not start Alpha 1 gameplay before a Windows client launch is recorded. Do not copy GPL-3.0 code into Afterfall. Do not pin Lost Cities until that client launch includes it.

## Blockers

- No development-client log exists yet.
- No third-party mod is pinned. The candidate table is a listing, not a test.
- Kingdoms & Crowns has no repository on the connected account.
- Kingdoms-style delegation and Hunters & Gates combat were not approved for porting.
