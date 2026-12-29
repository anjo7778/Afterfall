# Knellback field notes

A Knellback stands on six narrow legs. The two bone forks above its shoulders open with a low growl and a chime. When you hear that warning, move sideways. You have **1.5 seconds** before it rushes the spot that made the noise. It cannot follow you by sight.

| What it hears | Range in blocks |
| --- | ---: |
| Running at a sprint | 7 |
| Landing after a fall of more than two blocks | 9 |
| A player projectile landing | 12 |
| A player firing a projectile | 16 |

Solid cover blocks these sounds. You can walk, crouch, build, mine and use containers without drawing it. Stay more than 1.55 blocks away to avoid setting it off by contact. It ignores creative players, spectators, downed players and settlement NPCs. A player can use a projectile impact as a decoy if the shot itself starts beyond hearing range.

Each rush lasts at most 2.3 seconds and can deliver one hit for 5 base damage. A miss or hit leaves the creature recovering for five seconds. It has 22 health, no special armor and no zombie infection attack. Its forks are a warning display above the body. Aim for the body.

## Outdoor worlds

Keep **knellbackEncounters** off for camps. This is the default. Use `/summon afterfall:knellback ~ ~ ~5` in a disposable creative world to see one. Summoning works without changing outbreak settings. Switch to Survival to try the sound triggers.

Optional natural encounters need both knellbackEncounters and alpha1Outbreak. Only enable the outbreak on a **fresh world** because its existing population filter can permanently remove pets and other saved mobs. From day 35, the Overworld night spawn pool gives the Knellback a weight of 1 against 100 for infected packs. A spawn needs open sky, normal monster spawning conditions, no nearby alive player within 48 blocks, no Afterfall survivor in the surrounding 48-block box and no other loaded Knellback in the surrounding 96-block box. These are spawn checks. They do not remove existing creatures at sunrise or create an invulnerable camp boundary.
