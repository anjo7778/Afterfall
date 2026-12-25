# Test plan

**Status: legacy.** This file describes the retired Minecraft 1.20.1 Forge / DeceasedCraft 5.11.23 gates. It is not the current test plan. Do not run it as an Afterfall 1.21.1 requirement. Phase 0 in `docs/ROADMAP.md` replaces these gates after the NeoForge migration is pushed and verified. The historical text is kept so it is not silently deleted.

1. Standalone Forge 1.20.1 / Forge 47.4.10 compile and tests on each push.
2. Selected-mod integration with pinned legally obtained dependencies: Create, TaCZ, Immersive Vehicles, Lost Cities, Immersive Engineering and Extreme Reactors.
3. Full DeceasedCraft 5.11.23 baseline, including exact configs, scripts, datapacks, manifests and Java 17; test startup, new world, save/reload, construction, NPCs, firearms and vehicles.
4. Separate Windows client visual/input/performance tests; dedicated server alone cannot verify these.

Full pack provisioning and client automation are NOT configured yet. Do not commit modpack JARs. Record baseline failures separately from Afterfall regressions.

Known baseline crash (2026-12-24): Superb Warfare 0.8.9.2 GeoModelAccessor requests missing GeckoLib GeoModel.animTime field with GeckoLib 4.8.6. Investigate in a duplicate instance.
