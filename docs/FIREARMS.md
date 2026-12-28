# Afterfall firearms

The player health bar shows current and maximum HP, including fractional damage. Temporary absorption has its own gold readout. This changes the player HUD in survival and adventure without changing maximum health, regeneration, wound damage or mount health.

The three native weapons use the same alpha1Outbreak option as armor. Hold the weapon in your main hand and hold use while empty or sneaking for 1.2 seconds to reload. Use to fire. Put matching ammo in your offhand to select it. Switching types returns remaining rounds to inventory or drops them if full. An interrupted reload spends nothing. The loaded count and type stay on the weapon.

| Weapon | Ammo | Capacity | Standard / AP base HP | Range in blocks |
|---|---|---|---|---|
| Scout | .22 | 10 | 6 / 5 | 40 |
| Sidearm | 9mm | 8 | 9 / 8 | 32 |
| Carbine | 5.56 | 12 | 13 / 12 | 64 |

## Crafting

On a crafting table use the following pattern for weapons. I is an iron ingot, R redstone, C a crossbow and S a stick. M is copper ingot for Scout, gold ingot for Sidearm and diamond for Carbine.

    IIM
     RC
     S

For ammunition stack three ingredients vertically. Put an iron nugget (12 standard rounds) or amethyst shard (6 AP rounds) on top, a copper ingot (.22), iron ingot (9mm) or gold ingot (5.56) in the middle, and blaze powder below.

## Plate readout

Press J and hover over a fitted slot. Usually stops means at least a 75% chance of stopping that in-game round at the current durability. Hovering shows penetration odds and blunt HP for a body hit assuming full base damage reaches the plate. Existing defenses can change that amount. These are fictional game values.

Each shot checks cover and hits the first living target along the sightline. Gunfire triggers the existing projectile noise event. Infected retain their headshot and natural armor rules. Manufactured plates then roll penetration using the round, level and remaining durability. Penetration passes at least 86% of the damage reaching the plate. A stop still causes blunt damage. Absorption is capped by remaining plate points, and a nearly destroyed plate can be penetrated automatically. Only the struck slot wears down. Other projectiles retain the earlier armor rules.

These weapons use internal magazines and instant hit detection. No third-party gun mod is required.
