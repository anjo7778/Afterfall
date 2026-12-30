# Alpha 3 · Playtest in Calvale

These are the checks that only a person with a real computer can do. The hosted runners draw without a graphics card, so they cannot judge looks or speed. Plan about 45 minutes. Nothing here touches your launcher or other worlds.

## Set up

You need Java 21, Python 3 and Git. In PowerShell, from the repository:

```powershell
git fetch origin codex/ci-alpha3-share
git worktree add --detach ..\playtest FETCH_HEAD
..\playtest\tools\alpha3-playtest.ps1
```

The script downloads ZCT Cities, TaCZ and LesRaisins from their pinned pages, checks them and starts the game. If PowerShell refuses to run it, use `powershell -ExecutionPolicy Bypass -File ..\playtest\tools\alpha3-playtest.ps1`.

Create a **new** Creative world with seed `3770` and cheats on. Then switch to Survival for the fight.

## Look

Generation takes a moment after each teleport. Fly in the last few hundred blocks, so that you see the land appear.

| Place | Command | Expected |
| --- | --- | --- |
| Hospital or clinic | `/tp @s 3312 100 -1925` | Medical rooms on about three floors |
| Police station | `/tp @s 3350 95 -1786` | Several floors, lockers and a vault |
| Gun store | `/tp @s 3092 85 -1928` | Sales room with cases, a home above |
| Homes | `/tp @s 2948 85 -1750` | Furnished rooms with beds |
| Offices | `/tp @s 3270 215 -2015` | A tall tower |
| Two garages, one could be a fire station | `/tp @s 3379 95 -1924` and `/tp @s 3454 95 -1922` | Unknown. Please say what they are |

Note the coordinates of anything that is cut off, floating or missing, above all straight edges between areas that appeared at different times.

## Fight

Take a gun and ammunition from the gun store or the police station. Shoot a few zombies in the street, reload, put the gun in a chest, save, quit the game completely and come back. The gun, its magazine and the chest should be unchanged.

## Measure

Turn VSync off, set the frame limit to unlimited, and use your normal resolution and render distance. Run each scene twice with `/afterfallprofile`, which records 60 seconds.

| Scene | What to do | Proposed limit |
| --- | --- | --- |
| **Standing** in a finished street | Wait a minute first, then turn slowly | Average 60 FPS or more, 40 as fallback. p99 at most 50 ms. TPS at least 19 |
| **Walking** through the finished city | Sprint along streets | The same |
| **New land** | Sprint out of the city into land you have not seen | Average 40 FPS or more. Worst frame at most 500 ms. TPS at least 15 |

**These limits are a proposal.** The 60 and 40 FPS come from [TESTING.md](TESTING.md#target-hardware-and-frame-times), the rest is new.

## Send back

The `AF_PROFILE seconds=` lines from `..\playtest\run\client\logs\latest.log`, your processor, graphics card and memory, what the places are, and any coordinates you noted.
