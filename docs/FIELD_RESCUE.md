# Field rescue

This preview supports living players and Afterfall survivors on Minecraft 1.21.1, NeoForge 21.1.248, Java 21. It uses Afterfall bandages, squad ownership and medic supplies. It shares an articulated body renderer with infected, survivor and player remains.

**Use a separate profile and a fresh world.** Outbreak mode can permanently remove existing pets and other mobs on save. Use one Afterfall JAR and leave other revive mods out of this profile.

Set these entries in `config/afterfall-common.toml` and restart. Use the same build and settings on client and server.

```toml
alpha1Outbreak = true
fieldRescue = true
rescueSeconds = 45
corpseSeconds = 60
afterfallRagdolls = true
infectedAnatomy = true
infectedGoreDetails = true
```

The rescue switch defaults to off. The timer accepts 10–300 seconds. Infection remains optional. Set `infectedGoreDetails = false` to hide tissue, fragments and blood.

## Controls

| Action | How |
| --- | --- |
| Drag | Empty both hands. Get within three blocks, hold Sneak and press Use on the downed teammate or the center of a body. Keep holding Sneak as you back away. |
| Release | Let go of Sneak or switch to an item. A downed player can tap Sneak to break a drag. |
| Revive | Aim at the patient with an Afterfall field bandage in your main hand and hold Use for two seconds. Stay nearby and leave enough room to stand. |
| Give up | While downed, hold Sneak for three seconds. Release early to cancel. |
| Stock a medic | Recruit a medic using the field terminal, then use a stack of field bandages on them. They can treat downed squad members and their player leader. |

A player can help an unassigned survivor, a survivor they lead, a player without a scoreboard team, or an allied player. Each patient has one rescuer at a time. A drag uses ordinary movement and cannot teleport a patient through a wall. The bleed-out timer keeps running while the patient is moved or treated.

## What happens on a lethal hit

Vanilla totems get their normal opportunity first. Eligible characters go down at one health point and cannot fight or use items. Player movement input is suppressed. The clock uses server game time, so logging out does not reset it. A further lethal hit, expiration or giving up ends the rescue window. Creative players, spectators, damage bypassing invulnerability and terminal infection skip the normal rescue opportunity.

An uninterrupted revive restores up to six health points and clears a player's bleeding. Infection and its suppressant timer are preserved. One field bandage is consumed on success in survival. Early release, damage to the helper or losing contact cancels treatment. There is a 30-second period after a successful rescue during which another lethal hit kills normally.

Squad medics prioritize nearby visible downed allies when their tactics goal runs. A medic can try to pull a patient toward cover if it finds a suitable spot. Threats and other AI goals can interrupt assistance.

## Moving the dead

A final death creates temporary remains for a survivor, infected or player. Downing someone does not create a corpse. Use the same grip to move a body. A player taking damage, moving out of reach or losing sight drops it. Remains cannot be revived, looted or used to store anything. Normal drops and inventory rules still apply. The server sends public model information, injury flags and equipment visuals to observers. It owns the grip and moves one body through block collisions. Clients separately simulate the head, spine, elbows, knees, hands and feet, so small pose differences are expected.

The default lifetime is 60 seconds of loaded game time. A grip pauses it and release leaves at least two seconds. Unloading removes the body. At 12 nearby bodies within 32 blocks, the oldest unheld body makes way for a new one. If all 12 are held, new deaths skip the shared body. Set `corpseSeconds = 0` to disable the interaction or choose 1–300 seconds. Short local death effects can still play with anatomy enabled. Disabling `afterfallRagdolls` keeps draggable remains static and uses the fallback pose for living patients. A dragged, injured infected can leave a temporary blood trail. No marks or bodies are saved.

## Verification

The hosted client uses in-game movement and Use inputs to drag and bandage Roxy, scripts a pull by a stocked squad medic, then lets the medic AI revive the player. It also drags a one-armed infected after the original entity disappears. The test sets a six-second lifetime to verify removal. The server GameTests include two mock players, blocked movement, care interruption, exclusive rescue claims, a second lethal hit, expiry, the disable switch, infection retention and medic stock. The client scenes use a flat single-player world. Two independent networked clients, latency, complex terrain and third-party revive compatibility still need testing.
