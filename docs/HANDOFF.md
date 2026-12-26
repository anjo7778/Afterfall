# Alpha 1 handoff

Branch `codex/alpha1-outbreak-clock` in [draft PR #6](https://github.com/anjo7778/Afterfall/pull/6) builds on Claude's `alpha1/ci-gametest` at e3f0d44 and Phase 0 in #5. Keep Alpha 1 disabled by default. No third-party gameplay mods are pinned. See REUSE_AUDIT.md for the four candidate decisions.

## Current Alpha 1 work

- Roadmap reviewed at blob `cf66930d888ad43b6ed4cb42b35bda71fe50204c` before adding the civilian alert progress note. Continue from PR #6. Do not integrate trial PR #7. See the evidence in REUSE_AUDIT.md for candidate file hashes, dedicated-side warning and remaining tests.
- c164282 adds event-driven local warnings for surviving villagers hit directly by a zombie. In the Overworld, a caller can notify up to 12 idle, unthreatened neighbors within 16 blocks, using the vanilla bell memory for up to 300 ticks. Nearby players get a role-specific action-bar message. A caller and each player have separate 200-tick cooldowns. Clerics refuse emergency treatment while threatened before stock is touched. No world scan or recurring NPC tick was added.
- 595b637 adds Wounds, BandageItem, MedicalLoot, ClothSalvage, registration, cleric care integration, /afterfall status wound reporting, item resources and SurvivalGameTest. The feature is behind `alpha1Outbreak`. Registry ids stay present for saves even when disabled.
- Direct zombie hits of at least two post-mitigation points start one non-stacking 60-second wound. The in-game timer is per character, pauses while the flag is off and does not use the persistent-on-death tag. Every ten seconds it requests up to one point of damage while leaving at least one point before other mods' modifiers. No infection is simulated.
- A field bandage stops bleeding and heals up to two points after 40 ticks of uninterrupted use. A successful use incurs a 100-tick cooldown. The preview adds a 35% roll for one bandage in village house, shipwreck supply and abandoned mineshaft chest tables. Loot is generated once by vanilla. White carpet with shears is the renewable fallback. Shears cost one durability per craft, independent of Unbreaking.
- Verify in-game item presentation, client input, respawn, real chunk unloading and performance per TESTING.md. Additional needs, infection, civilian behavior and services remain open.

## Implemented on this branch

- 157724c introduced the calendar and daily player tag. acde209 added regional reports, saved service decline, /afterfall status and limited aid. The follow-up adds storage, casualty and report checks plus clearer depleted-stock messaging.
- `District` assigns Overworld blocks to 512×512 areas using floor division. All start open on Day 1. The seed and coordinates give 0–3 days of additional service. Without casualties the earliest district strains on Day 2, becomes isolated on Day 4 and closes on Day 6. All close by Day 9. These are provisional values.
- `RegionalOutbreak` stores the highest observed day and only changed districts in `data/afterfall_outbreak.dat` (version 1). Each qualifying zombie kill of a villager adds one local day of pressure, capped at eight. Advancing time never iterates across the map. Unknown versions or malformed district entries disable the regional feature and log an error.
- `EmergencyCare` uses adult clerics as temporary providers. Sneak-interact with both hands empty. Successful healing restores up to four health points. A district begins with four treatments, loses one each day of isolation and loses access to all remaining aid on closure. The provider's position determines which district pays. Moving or creating a cleric cannot replenish that district.
- `OutbreakBroadcasts` reads the player's current district. Daily delivery checks once per second in the Overworld and preserves the v1 player tag. Outside the Overworld reports wait until return. A status query never consumes the daily bulletin.
- README, ROADMAP and TESTING cover setup and acceptance. No hospital buildings, custom civilian roles, infection or police/military services yet. Numeric stock represents potential aid, not a guarantee that a cleric has spawned.

## Evidence and remaining checks

- GitHub Actions 51862100147 passed build and the initial mod-load GameTest for 157724c.
- [Actions 51863355214](https://github.com/anjo7778/Afterfall/actions/runs/51863355214) passed `./gradlew build --no-daemon` and `./gradlew runGameTestServer --no-daemon` at acde209 on Java 21. All three required tests passed (load, NBT round trip and finite cleric aid). The additional checks are in the follow-up.
- Local Java 21 source-mode simulation with assertions checked 100,000 seeded locations for boundaries, depletion, monotonic progression and closure. Districts closing on Days 6–9 without losses numbered 24,927 / 24,961 / 25,173 / 24,939. This measures behavior only, not game performance. All 15 English message keys and argument counts checked locally.
- [Actions 51863770737](https://github.com/anjo7778/Afterfall/actions/runs/51863770737) on 0d64d48 passed the build but failed the storage check. The test reopened and deleted its temporary directory before NeoForge's asynchronous write completed. The revised check waits for the final .dat across ticks, then reopens the directory and asserts the original day and district state. No gameplay save logic changed in this fix.
- [Actions 51864287715](https://github.com/anjo7778/Afterfall/actions/runs/51864287715) at 4145ebf passed the build and all six required GameTests. The IO worker still logged a missing temporary directory in cleanup after moving the completed file. The follow-up defers removal of the temporary test file and directory to JVM exit.
- [Actions 51864844422](https://github.com/anjo7778/Afterfall/actions/runs/51864844422) at 6f75693 passed all six district tests with no further district I/O errors.
- [Actions 51867495029](https://github.com/anjo7778/Afterfall/actions/runs/51867495029) at 595b637 passed the Java 21 build and all ten required GameTests, including four new survival checks. A follow-up tests real damage dispatch and disables the flag to recheck the same successful chest seed, crafting input, damage and treatment. The bandage model JSON passed local geometry and texture reference checks. The client has not rendered it here.
- [Actions 51867949951](https://github.com/anjo7778/Afterfall/actions/runs/51867949951) passed the live damage and flag checks on 64c13f9 (10/10). [Actions 51868833742](https://github.com/anjo7778/Afterfall/actions/runs/51868833742) passed the build and 12/12 tests on c164282 including warning memory, danger-based treatment refusal, cooldown and negative cases. The follow-up adds a witness activity test. See the latest PR run for its result.
- Local Gradle 9.2.1 distribution download is unreachable here. Check the latest PR run for build and GameTest results. See TESTING.md for outstanding client checks including live death/respawn and save reload, trading, dimension travel, actual zombie conversions and FPS/TPS/memory.
- Next, verify the enabled client path, compare Zombie Awareness behavior and test player-needs candidates in isolation. Model further services separately from the preview's cleric supply.

# Phase 0 handoff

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
- Do not copy GPL-3.0 code from Colony Autopilot or ColonyOverhaul while Afterfall is All Rights Reserved.
- Do not pin a third-party mod until a dedicated server and a client have both launched with that exact file.
- SCP content stays out of the project.
- Do not commit a smaller Vineflower heap. GitHub's runner works with the default.

## Pull requests

This branch contains the commits from pull requests #2 and #3. It covers the metadata and Java 21 changes in #4. #1 edits the retired 1.20.1 roadmap. If this branch is merged, those four can be closed.

## Original next step

Alpha 1 is the next phase in the roadmap. Before gameplay code, audit existing 1.21.1 NeoForge mods for zombies, player needs, infection, and scavenging. The current audit has no candidates for them.

## Open decisions for the developer

- Whether Alpha 4 depends on MineColonies.
