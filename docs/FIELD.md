# Afterfall field kit

Enable alpha1Outbreak in a separate profile with a fresh world. The outbreak population filter can remove saved pets and other mobs. The three systems use the existing Afterfall entities and require no additional mods.

See [Field operations](OPERATIONS.md) for the movement and sound mods, surveillance, optics, research and squad tactics.

## Field terminal

Craft the following rows, left to right.

| Left | Center | Right |
|---|---|---|
| Iron ingot | Glass pane | Iron ingot |
| Copper ingot | Compass | Copper ingot |
| Iron ingot | Redstone dust | Iron ingot |

Hold the terminal to see the north-up display. Crouch-use in air to change mode. Use in air to activate. One activation costs one of 24 charges. To recharge, crouch-use with redstone dust in the opposite hand. Each dust restores up to eight charges.

- **Pulse** shows a four-second snapshot of moving survivors and infected within 24 blocks. Red marks indicate movement, including potential allies. The audible pulse can alert Listeners within 26 blocks.
- **Marker** stores your position on the device. Amber marks indicate direction. The distance is horizontal. A marker only appears in its own dimension.
- **Squad** reports role or name, active orders, health, and coordinates of up to 16 loaded members within 64 blocks.
- **Radio** reads the district report and survival status, including infection if enabled. District reception requires the Overworld.

## Squad orders

Use the terminal on an available survivor to recruit them. Use it again to hold position. If you set a marker from 3 to under 48 blocks from that post, the next order starts a two-way patrol. Otherwise they return to follow mode. Use again during patrol to follow. Crouch-use on a member to dismiss them. Orders do not draw battery power. While holding a terminal, you can receive distress calls with coordinates from squad members up to 64 blocks away.

Guards take point and engage nearby visible infected. Medics and relief workers follow to either side. Shelter, evasion and combat take priority over travel. Infection can interrupt duty. Bell dispatch leaves assigned guards to the squad. Orders stay with the individual survivor on save. Members do not teleport, load chunks, or follow across dimensions.

## Field camera

Use /fieldcam subtle or /fieldcam cinematic for first-person roll from footfalls, strafing, low health and injury. Use /fieldcam off to disable it. The effect defaults off each client session, has a 2.5 degree limit and pauses while scoping, riding or sleeping. It does not change the player's aim.
