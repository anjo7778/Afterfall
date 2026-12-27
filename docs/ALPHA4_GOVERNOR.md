# Founder-appointed governor

Enable `alpha4Settlements` in the common config for a private Survival world with mob griefing enabled. Existing player orders, independent camps, and saves without an appointment keep their previous rules.

1. Recruit a civilian by crouching and using an emerald with the offhand empty. Look at an eligible recruited adult near the settlement and run `/afterfall governor appoint`. Repeat to replace the governor. Each appointment starts in Advisory.
2. Aim at flat clear ground and use `/afterfall build queue shelter` or `/afterfall build queue barricade`. The founder approves every plot in order. A shelter takes eight oak logs and nine oak planks. A barricade takes three cobblestone.
3. Use `/afterfall build supply` holding the plain materials at the depot. Use `/afterfall camp pantry` with bread near home so citizens can eat. Check `/afterfall governor status` for the next shortage or builder and `/afterfall build status` for costs and coordinates.
4. Choose `/afterfall governor auto` to dispatch now and review every 200 server ticks. Advisory recommends a builder without dispatching. Paused holds automatic assignments. Use `/afterfall governor advisory`, `/afterfall governor paused`, or `/afterfall governor dismiss`. Directly assigned crews remain under player control. To take over a managed order use `/afterfall build pause`, then work, delegate, cancel or withdraw normally. Cancellation pauses automation. Explicitly re-enable Auto when ready.

Only a fully supplied approved shell can start. A qualified fed governor can also do the building. Absent, unsafe or hungry staff stop the job. If the assigned builder dies, use build pause to release the assignment and appoint a replacement if needed. The order and unspent materials stay in the depot and queue. When the area is unloaded, known unloaded members can prepare the active order on running world ration intervals. Actual placement requires a ticking site, a present worker, permission and fresh site checks. No closed-world time, chunk tickets, automatic plot selection, machinery, wiring, container transfers or personnel orders. The founder can be far away but must remain alive in the private Survival Overworld. The worksite check conservatively blocks non-vanilla blocks, block entities and signal sources within a one-block margin.

## Reuse record, 2026-12-26

[Colony Autopilot phase6](https://github.com/anjo7778/ColonyAutopilot-main/tree/9ff0b340bd921ec7cdbb71cd3f084e4f4d01d20c/phase6), commit `9ff0b340bd921ec7cdbb71cd3f084e4f4d01d20c`. Colony Autopilot - Copyright (C) 2026 Backwards - GPL-3.0. Reviewed root LICENSE and NOTICE.md under the decision in REUSE_AUDIT.md. The original notice is retained in src/main/resources/META-INF/colony-autopilot-NOTICE.md. Afterfall packages LICENSE in META-INF. Distribute corresponding source and notices with builds.

From `phase6/src/main/java/com/backwards/colonyautopilot/` the following adaptations were made to Governor.java and GovernorCommands.java.

* GovernorSettings.java mode keys and fail-closed parser. StrategicGovernor.java cadence, advisory review and enabled execution gates.
* GrowthProfiles.java priority ordering with stable identity tie-break adapted to civilian construction skills. Player queue position is binding. ConstructionStock.java shortage computation counts staged cargo only once because the native depot already includes it.
* ConstructionPreflight.java, GrowthProfileDefinition.java, phase6/GROWTH_PROFILES.md and phase6/CONSTRUCTION.md informed the design. Native bounded cell checks replace schematic estimates. No upstream schematics, assets, wrapper, MineColonies imports or runtime dependency.

GovernorTest uses native SavedData and compressed NBT with simulated placement callbacks. It does not verify NPC pathfinding, actual chunk transitions or third-party protection events.
