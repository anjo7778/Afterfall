# Afterfall field operations

Use Minecraft 1.21.1, NeoForge 21.1.248 and Java 21 on the outbreak feature branch. Start a fresh profile and world with alpha1Outbreak enabled. The population filter can permanently remove other saved mobs. See the [field guide](FIELD.md) for the terminal recipe, batteries and basic squad orders.

## Movement and acoustics

Install the two official files alongside Afterfall. The branch keeps third-party binaries separate. The hosted single-player check retrieves the pinned releases in its disposable workspace and verifies their SHA-512 digests in [the provider script](../tools/field-providers.sh).

- [ParCool 1.21.1-4.0.2.0](https://modrinth.com/mod/parcool/version/kMBO0X7s) supplies the movement actions. Check the ParCool category in Controls for vaulting, crawling and climbing. Afterfall listens for movement and landing events. Bleeding and exhaustion each reduce normal movement speed by 6%. Armor points above eight add up to another 6% as a weight estimate. ParCool controls its own moves and stamina. Keep Field Camera off if the combined motion feels excessive.
- [Sound Physics Remastered 1.21.1-1.5.5 for NeoForge](https://modrinth.com/mod/sound-physics-remastered/version/FzWntP3D) is a beta. It processes player audio. Infected hearing runs separately on the server. Blocked paths reduce audible range to two thirds. Thunder reduces it to three quarters. A normal explosion carries 36 blocks, a projectile launch 24, a container or breaking block 18, and a hard landing 14. Listeners have a 26-block minimum before attenuation. Mods must emit game events for these reactions.

## Terminal controls

Crouch-use in air to cycle modes. Use normally to activate. Put away spare redstone in your opposite hand before changing modes. Each terminal remembers one camera and one waypoint. The optics use the first-person view.

| Mode | Operation |
| --- | --- |
| WATCH | Use on an observer with a clear face to pair it, then use in air within 48 blocks for an eight-second feed. Use again to exit. Hold in WATCH for alerts from the forward half of a 12-block sphere. Alarms make noise. A redstone signal supplies external power. Three close-range breaches disable the link. Pair again with copper in the other hand to repair. |
| LIGHT | Toggle a forward beam with a 15-block reach. Wear a helmet when activating to keep the light on after stowing the terminal. For a weapon light, activate from the offhand with a bow or crossbow in the main hand. Low charge causes flicker. Visible infected can spot the light. |
| NV | Toggle night vision. Its effect fades over up to twelve seconds after the last refresh. Night vision and beam are mutually exclusive. Each activation spends a charge and covers ten seconds. Continued use spends another charge every ten seconds. |
| RECON | Crouch to zoom. Release crouch and use to survey up to 64 blocks. A hit marks the position. Infected readings record the strain and report head and torso protection. The viewfinder retains one local, session-only photo. No photo is sent to the server. |
| DRONE | Use with eight blocks of overhead clearance and a clear 16-block course ahead. The camera flies out and back in eight seconds. Launch noise can alert infected. This is a fixed camera flight. Your character remains vulnerable. |
| SHARE | Send your waypoint to nearby teammates within 96 blocks and assign eligible squad members on hold within 32 blocks a patrol to it. Use directly on a recruited guard to sweep a marker within 32 blocks. |

Switching away from the terminal ends the displayed remote view. No remote chunk loading. Surveillance requires the terminal to be held in WATCH. Observer placement and redstone behavior follow Minecraft rules.

## Squad tactics

Recruit first. Hand a guard a bow, then arrows. Give a medic field bandages. Supply transfers consume up to the remaining capacity of 64. SQUAD reports stock. Guards fire at visible infected, avoid firing through friendlies, move sideways for a clear lane and try to find cover when wounded. Aggressive targets can draw short volleys. A sweep checks the marker and four nearby corners. Unreachable stops time out.

Medics can carry badly wounded squadmates toward cover before using a bandage. A bandage restores health and does not cure infection. Evasion and alarms can interrupt assistance. Guards riding alone in a boat can steer between patrol points in open water. This is simple steering with no obstacle routing or external vehicle integration.
