# Accumulator persistence in the opt-in power trial

**December 27, 2026.** The optional accumulator can duplicate or lose energy across a clean server restart. Keep it gated. This report records local experiments based on `0545946`. The branch contains no accumulator correction from these experiments. Hosted CI does not run these fixtures.

## What changed on restart

Each test used separate source and destination chunks, recorded a clean checkpoint, transferred energy and reopened a copy of the saved world. The six main rows in each fixture covered 60, 256 and 257 Forge Energy (FE) with and without a caller explicitly marking the affected battery for saving. All three explicit controls preserved the intended balances in every run.

| Ordinary transfer | 60 FE | 256 FE | 257 FE |
| --- | ---: | ---: | ---: |
| Direct withdrawal, extra FE withdrawn again from the source | 60 | 256 | 0 |
| Copper wire, total FE in the inlet after automatic redelivery | 120 | 512 | 257 |
| Deposit with withdrawal correction only, FE recoverable at the destination | 0 | 0 | 257 |
| Deposit with both directions marked, FE recoverable at the destination | 60 | 256 | 257 |

The direct and copper tests used a modular accumulator and a shelter inlet. Both reproduced the source problem. In the copper test, the destination kept the original delivery and the source loaded its earlier charge. The wire automatically delivered that charge again. The network held zero FE at shutdown and after settling. The second shutdown also stored 40 FE at the first source despite a zero live balance. That residual was never withdrawn from the original failed copy and is excluded from the confirmed excess.

The deposit test used two accumulators. All six source debits persisted. Two ordinary destination chunks kept empty records from tick 4 despite positive transfers at tick 50. The other four saved the intended charge at tick 100. After reopening, the six recipients together yielded 830 of 1,146 FE.

## What the local corrections established

The tested storage marked its loaded, owning controller for saving after an executed operation returned a positive amount. Previews and zero transfers left clean chunks unchanged. The tests used Java 21, NeoForge 21.1.262, Create 6.0.10, Create Crafts & Additions 1.7.2 and Thirst Was Taken 2 1.13.0.

- **Withdrawal only.** The direct replay preserved all seven pairs over two boots. A separate partial-transfer row yielded 20, 40 and 0 FE from 60 FE. The copper replay passed all 18 row observations across three boots. No extra delivery, withdrawal or 40 FE residue appeared.
- **Withdrawal and deposit.** The deposit replay marked all six destinations before any caller intervention. All 1,146 FE were recoverable, with no duplicate source stock or remaining charge after the withdrawal probes. The combined version has only been verified on this deposit fixture.

The provider checks whether charge differs from its last sampled value by more than 256 FE. The observed results fit that condition in these fixtures. It is not a general cutoff per transfer. Other activity can also mark a chunk for saving.

## Evidence scope

| Local run | Trial patch SHA-256 prefix | Boots | Result |
| --- | --- | ---: | --- |
| grid4-20261227-015801 | `d6c53f16be7c` | 2 | Direct duplication |
| wired1-20261227-024257 | `b88a837ad168` | 2 | Automatic redelivery |
| notify1-20261227-032757 | `443bf545efe9` | 3 | Wired withdrawal replay passed |
| direct1-20261227-041257 | `3e4eda4138c3` | 2 | Direct withdrawal replay passed |
| deposit1-20261227-045754 | `174cb4bb6375` | 2 | Deposit loss |
| depositfix1-20261227-054254 | `e1307106d6f6` | 2 | Deposit replay passed |

The prefixes identify local test inputs, not Git commits. Raw logs, worlds and experimental patches remain outside the repository. The corrections used trial-only Mixin metadata and require the pinned provider. These results do not establish compatibility without that provider, multiblock ownership, crash durability or safety for live saves. The [standby switching limitations](ALPHA2_STANDBY_EVIDENCE.md) remain open.
