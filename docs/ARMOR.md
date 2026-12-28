# Outbreak armor

Enable `alpha1Outbreak`. Press **J** (rebindable) for yourself, sneak and press **J** for a squad member, or use `/afterfall armor` for yourself or look at a recruited survivor within six blocks and use `/afterfall armor squad`. Click **fit** with a plate in your main hand, **repair** with its material, or **remove**. Swaps return the old plate to inventory or drop it if full.

Alternatively, crouch-use a plate in the air to cycle its destination. Use it on yourself or on a squad member to fit it. Each actor has a helmet, face shield, front, back, left and right sides, two shoulders and two legs. These slots are separate from normal Minecraft equipment. Select a slot around the live preview. The readout shows HP passing through the current plate from 10 HP reaching that zone after earlier defenses, before absorption. It uses the same damage calculation as combat. The screen does not pause the world. Use /afterfall armor chat or /afterfall armor chat squad for the original text controls.

Fitted pieces follow the wearer’s joints. Gold, orange and red details indicate intact, damaged and compromised plates. A destroyed plate disappears. Observers receive only rating and durability.

## Crafting

Place the core in the middle with one material directly above, below, left and right. A field repair consumes one material to restore a quarter of maximum durability rounded up. Removed plates also accept anvil repairs.

| Level | Plate | Core | Material | Durability | Standard / heavy reduction when intact |
| --- | --- | --- | --- | --- | --- |
| 1 | Reinforced cloth | String | Leather | 18 | 25% / 15% |
| 2 | Soft | Leather | Rabbit hide | 28 | 38% / 23% |
| 3 | Tactical | Iron ingot | Copper ingot | 40 | 52% / 34% |
| 4 | Ceramic | Iron block | Brick | 54 | 67% / 42% |
| 5 | Advanced | Iron block | Diamond | 72 | 80% / 55% |
| 6 | Experimental composite | Diamond block | Netherite scrap | 94 | 90% / 68% |

These are game balance values. Each fitted level costs 0.2% movement speed, up to 12% across ten slots.

## Combat

Plates reduce remaining direct damage after existing defenses. The incoming trajectory and body orientation select a zone. Player melee uses aim where available. Mob melee estimates the contact point and uses the same zone for infection risk. A face shield also helps with blood exposure. Armor-bypassing damage and explosions skip these slots.

At two thirds durability, protection falls to 7/9 of intact strength. At one third it falls to 4/9. Piercing arrows retain only 45% of normal plate mitigation. Axes, maces and thrown tridents use heavy reduction and cause 1.75 times wear per point absorbed. Excess damage passes through a broken plate.

Fallen soldiers and riot infected can spawn with gear. Turned survivors keep their exact fitted gear and wear. Recon reports plates and the separate natural shell rating. Thickskull is level 3, Crustborn and Overgrown 4, Bulwark 5 and Elder 6. Natural skull and torso defenses keep their existing durability pools and regeneration rules. Manufactured plates never regenerate. Death drops respect keepInventory for players and doMobLoot for mobs.
