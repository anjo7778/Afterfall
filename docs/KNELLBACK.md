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

## Injury and recovery of remains

Enable `infectedAnatomy` with `alpha1Outbreak` for localized Knellback injuries. Use a fresh world in a separate profile. The natural encounter switch is independent of injury handling. You can summon a Knellback for testing with encounters disabled. Clients can hide blood, tissue, fragments and trails with `infectedGoreDetails = false`. Structural damage and its gameplay effects remain.

The server tracks 19 separate wound zones. A first wound can open the plates and expose an organ. A severe hit or a second damaging hit can destroy it. Aim low for legs, high for a fork base, from the front for the jaw or across the flanks for the organs. The exposed tips of the forks are decorative. Blunt strikes alone cannot sever a leg or fork. Blades, projectiles and sufficiently strong blasts can.

| Severe injury | Effect |
| --- | --- |
| Leg | Each lost leg subtracts 12% of base speed. Losing four stops an active rush and prevents new ones. |
| Fork | Each lost fork subtracts a quarter of the original hearing range. Close contact still works when enough legs remain. |
| Jaw | Charge damage falls by 60%. |
| Heart | The remaining movement speed falls by 25%. |
| Intestines, far rear flank | The remaining charge damage falls by 30%. |
| Lungs, behind the forelegs | Losing one shortens the maximum rush from 2.3 to 1.35 seconds. Losing both cuts it to 0.6 seconds. |
| Resonance sacs, above the lungs | One ruptured sac leaves 70% of the range provided by the forks. Two leave 40% and reduce the warning to a bone click. The forks still open. |
| Nerve cluster, above the jaw on the centerline | The legs fall out of sync and the creature stumbles for three ticks out of every nine during a rush. |
| Stomach, low on the rear flank | A rupture spills partially digested fragments and lengthens recovery from 5 to 7.5 seconds. Fragments are cosmetic. |
| Secondary heart, high on the rear flank | An intact reserve can save the Knellback from a lethal physical hit once. It collapses into recovery with 5 HP. Destroying this heart first or with the killing blow prevents the recovery. |
| Spinal cord, center of the back | The hind legs trail behind and movement speed is halved. |

The attack retains its fixed destination and one-hit limit. Leg, heart and spinal penalties combine by multiplication, as do jaw and abdominal penalties. Injury state survives saving and reloading. Disabling injury gameplay leaves saved wounds dormant.

Enable `fieldRescue` and use a positive `corpseSeconds` to move dead Knellbacks. With both hands empty, hold Sneak and press Use on the shell within three blocks. Walk backward and release Sneak to drop it. Once a body appears, the secondary heart cannot bring it back. Drops stay where they fell. The server controls the body position while each client animates the surviving legs with `afterfallRagdolls`. See [field rescue](FIELD_RESCUE.md) for expiry, unloading and body limits.

## Outdoor worlds

Keep **knellbackEncounters** off for camps. This is the default. Use `/summon afterfall:knellback ~ ~ ~5` in a disposable creative world to see one. Summoning works without changing outbreak settings. Switch to Survival to try the sound triggers.

Optional natural encounters need both knellbackEncounters and alpha1Outbreak. Only enable the outbreak on a **fresh world** because its existing population filter can permanently remove pets and other saved mobs. From day 35, the Overworld night spawn pool gives the Knellback a weight of 1 against 100 for infected packs. A spawn needs open sky, normal monster spawning conditions, no nearby alive player within 48 blocks, no Afterfall survivor in the surrounding 48-block box and no other loaded Knellback in the surrounding 96-block box. These are spawn checks. They do not remove existing creatures at sunrise or create an invulnerable camp boundary.
