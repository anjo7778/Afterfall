# The Pallbearer

The Pallbearer wears a faded teal coat and a red armband. Listen for the clink as it takes hold of a body. Its shoulders rise and it spreads its hands when someone gets too close to the pile.

## See one safely

Use a new Creative test world with commands enabled and summon one on level ground with at least three blocks of headroom.

```
/summon afterfall:pallbearer ~ ~ ~5 {PersistenceRequired:1b,Rotation:[180f,0f]}
```

Summons work with the default config. For the full collection and injury behavior use a **fresh isolated world**. The existing outbreak population filter can permanently remove saved mobs, including pets. In `config/afterfall-common.toml` set these values before starting that test world.

```toml
alpha1Outbreak = true
fieldRescue = true
corpseSeconds = 60
infectedAnatomy = true
infectedGoreDetails = true
afterfallRagdolls = true
pallbearerEncounters = false
knellbackEncounters = false
```

Stand where you summoned the Pallbearer and use `/summon afterfall:zombie ~6 ~ ~5 {NoAI:1b}`. Kill that infected. Keep the route open. The Pallbearer seeks fresh infected bodies within 15 blocks of home, pauses to take hold and drags them back. Repeat from a different direction to form a pile.

## Encounters

- It ignores footsteps and gunfire. It has no chase goal. It never collects players, survivors, downed allies or other monsters.
- Its starting block becomes home. It gathers up to three bodies there. The nest uses actual temporary remains and creates no blocks or inventory. The normal expiry timer restarts on delivery. Bodies disappear on unload. The home and injuries of a saved creature persist.
- A visible player within three blocks of the pile and the Pallbearer gets a two-second warning. In reach it can hit for three base damage. Step away to end the warning. Creative, spectator and downed players are ignored.
- Hitting it or claiming the body with an empty-handed Sneak + Use interrupts a haul. Shots can damage both arms, both legs, both lungs, the brain, jaw, spine, heart and gut. It changes hands if one arm is missing. It cannot carry with no arms, no legs, a destroyed brain or a broken spine. Heart, lung and leg damage slow its work.
- Natural encounters are opt-in. With `pallbearerEncounters = true`, field rescue and bodies enabled, solitary outdoor spawns become eligible at night from outbreak day 21. Normal monster spawning conditions apply. The Knellback remains available separately for compatibility.
- The hospital yard in the screenshots is a hosted test fixture. It does not generate in ordinary worlds.
