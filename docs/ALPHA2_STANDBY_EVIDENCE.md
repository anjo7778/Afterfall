# Standby power trial results

**Status on December 26, 2026.** The feature branch contains the 48-test opt-in power profile at `0545946`. Two separate disposable experiments used that profile. This report adds no executable trial code or player-facing battery. The additional local tests are outside hosted CI. Automatic transfer remains disabled.

## What the relay isolates

With a 60 FE reserve and the redstone relay off, the clinic received its initial 60 FE from the grid. At tick 80, before any clinic draw, only 20 FE remained in standby. The shutdown save showed 20 FE in each of the upstream network's two buffers, connected to relay input terminal 0. The relay was unpowered. All 120 FE were located, but 40 FE left the battery without approval. This initial assertion stopped the relay experiment. It passed 48 of 49 required tests.

## What the separate source experiment established

The original 48 tests plus two source checks passed in an isolated GameTest server on Java 21, NeoForge 21.1.262, Create 6.0.10, Thirst Was Taken 2 1.13.0 and Create Crafts & Additions 1.7.2. The failed relay test was a separate control. The source experiment used a one-shot battery with synthetic approval.

| Observation | Result |
| --- | --- |
| Before approval, relay off and then powered | Battery held 2,000,000 FE |
| Two same-tick requests against one 60 FE grant | 23 FE then 37 FE |
| Repeated NBT reload after partial extraction or attempted use after expiry | 0 FE available for further extraction |
| Clinic draw across the route test | 180 FE from 120 grid and 60 standby |
| Shutdown save, relay powered | Grid and clinic empty, standby 1,999,940 FE, no saved wire buffers |

Reload deliberately locks the experimental source. A whole-world restart, safe grant renewal, actual player consent and refrigeration were outside this check.

## Remaining release conditions

An enabled source currently checks its own identity and approval. Replacing the adjacent connector during a grant could let another endpoint take the balance. Require destination-specific invalidation and fresh checks on both cached and newly queried output ports. A wire buffer may already contain previously authorized energy. Distinguish that delivery from a new source withdrawal.

Restrict trial registration to an isolated GameTest invocation. A task list containing a GameTest alongside another game task must fail closed. Keep the trial out of ordinary runs, packaging, and release decisions.

## Evidence identifiers

| Local artifact | SHA-256 |
| --- | --- |
| Relay control wire save | `089e29c078a49eb1fe6ff3267d11dd083873a57744f71d5909478ce433cf6b5f` |
| One-shot source trial patch | `fbedd88b739cfea06ffe9a51c7c56ba5bfa940929f7ef78d0a35bd3c112a307d` |
| 50-test log | `0cd1aeca65bab217c25046d575cd22cb4e1e9bcdab571da141fbd3349e7c0294` |
| One-shot source wire save | `aa7049d9239d4eff0dcbffcefd4635949a3217d22e2478074a24a4e4c6eed445` |
