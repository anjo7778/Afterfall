# Afterfall infected and armor

This update builds on the Alpha 1 outbreak population preview at 4d4644c. Use a fresh world with alpha1Outbreak enabled. The population filter can permanently remove other mobs, including pets, when chunks are saved. Enable infection separately for civilian conversion. A turned survivor starts Fresh and retains equipment and a custom name if present.

## First eligible outbreak day

The Knellback is a separate monster. See [Knellback field notes](KNELLBACK.md) for its outdoor balance settings. It never replaces a strain in the table below.

| Day | Infected | What changes |
| --- | --- | --- |
| 1 | Walker, Fresh | Slow pursuit and fast pursuit respectively |
| 1 | Fallen Soldier | Helmet and chest armor |
| 4 | Stalker | Quiet steps, pauses when watched at range and rushes up close |
| 6 | Screamer | Calls nearby infected toward the target |
| 6 | Riot Infected | Extra frontal helmet protection and a visor |
| 10 | Listener | Needs sound or close contact to acquire targets |
| 12 | Crawler, Thickskull | Low clearance or a reinforced skull |
| 18 | Brute | Heavy blows and wooden barricade breaking |
| 20 | Crustborn | A breakable fungal shell |
| 25 | Spore Carrier | Short poison bursts nearby. A turtle helmet protects against them |
| 35 | Night Hunter | Appears at night, climbs against walls during pursuit and burns in daylight |
| 35 | Bulwark | Skull and torso plates, heavy blows and wooden barricade breaking |
| 60 | Overgrown, Elder Infected | Regenerating skull and torso armor. The Elder has the strongest plates |

These are earliest spawn days. Once all tiers are available, natural rolls are 75% ordinary, 15% specialized, 8% advanced and 2% rare. Empty tiers fall back to Walker. Covered locations favor Listeners, Crawlers and Elders. Wet locations favor fungal variants. Natural infected still require a suitable spawn location. Mob griefing controls wooden barricade destruction.

After three in-game days a Fresh infected can become a Walker or Stalker. Injured Walkers can become Crawlers, damp Walkers can become Overgrown and Stalkers can become Night Hunters at night. The destination's day gate still applies. Named and persistent infected can survive long enough to change. Ordinary despawn rules still apply to wild infected.

## Protection

Infected have moving jaws, mismatched sockets and a staggered resting pose. Within 18 blocks, individual teeth, torn collars, fingers and extra skin details become visible. The head twitch is cosmetic. Listen for a Screamer and watch the arms for a strike. Changing infectedGoreDetails hides the extra exposed tissue while keeping damaged limbs and missing jaws readable.

A physical projectile crossing the upper 27% of the hitbox deals double base damage before helmet and skull absorption. Routine shots can leave a protected infected standing. Piercing arrows bypass part of the coverage. Tridents wear head protection faster. Axes, maces and tridents wear torso plates faster. Melee uses the torso path. Third-party hitscan weapons need a separate hit-location integration.

Any type can wear a helmet. A helmet takes the first impact, then remaining damage reaches the skull shell. The last hit can knock a nearly ruined helmet loose. Torso plates have their own durability. Armor coverage falls from 90% to 70% to 40% as visible sections break off. At zero the layer is gone. In dark, wet conditions, surviving biological plates regain one point every ten seconds. Lost plates and equipment do not regrow.

Sixteen custom block models share a humanoid joint rig. The Crawler pulls itself along the ground, the Listener tilts its head and the Screamer has an expanding throat. Skull and chest sections fall away as protection wears down. Standard equipment follows the joints. To inspect a variant in a disposable creative world, use a command such as `/summon afterfall:zombie ~ ~ ~ {Strain:"crustborn",PersistenceRequired:1b}`. Other keys are lowercase names with underscores, except Elder Infected uses `elder`.
