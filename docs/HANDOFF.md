# Handoff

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

Phase 0 only: the developer pushes `feature/neoforge-1.21.1`, then an assistant verifies `./gradlew build` and a development-client launch on Java 21 and records the exact command output in this file. No Alpha 1 gameplay before that.

## Blockers

- Migration commit is not on GitHub, so it cannot be verified here.
- No pinned 1.21.1 modpack manifest exists in this repository yet.
- Kingdoms & Crowns has no repository on the connected account.
- Kingdoms-style delegation and Hunters & Gates combat were not line-audited for porting.
