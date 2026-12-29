# Native injury and ragdoll preview

Minecraft 1.21.1, NeoForge 21.1.248, Java 21. Install a single Afterfall build in a separate profile. The preview runs standalone.

**Only use a fresh world.** Outbreak mode removes other mobs, including existing pets. Saving the world can make this permanent.

## Enable the preview

Set these entries in `config/afterfall-common.toml` on both ends and restart.

```toml
alpha1Outbreak = true
infectedAnatomy = true
infectedGoreDetails = true
afterfallRagdolls = true
infection = true
```

The first two options default to off. Infection is optional and controls exposure mechanics. The client can independently hide blood, tissue and loose pieces or turn off ragdolls. Missing limbs and crawling stay visible. Changing injury gameplay requires a restart. Loading a save with injuries disabled preserves prior injury data for later use.

## What to try

- Shoot a walker's leg with the carbine. A destroyed leg lowers its hitbox and forces it to crawl. It can still chase you using its arms. Save and rejoin to check that the strain and injury persist.
- Destroy an arm to weaken attacks and halve grab duration. Losing both arms prevents grabbing and stops an already crawling infected from pulling itself forward. If its jaw is intact, direct contact can still lead to a bite.
- Hit the jaw to prevent biting, or destroy a lung to silence a Screamer. A ruined spine forces a crawl. Severe brain trauma kills. The heart and gut have wound states and exposed geometry without separate gameplay penalties in this preview.
- Compare cutting weapons, projectiles, blunt attacks and explosions. The server resolves armor and absorption before committing each wound. Blunt melee damage cannot sever a limb. Explosions use post-mitigation damage and source position when available.
- Compare a dying infected with a survivor. Nearby death bodies use their existing models, with gravity, linked joints, hip limits and collisions against block shapes. Up to 12 remain for six seconds each. Held items are omitted on the corpse to avoid duplicating drops. Physics is cosmetic and local to each client. Living knockdown and recovery are outside this preview.

## Models and compatibility

Infected retain the outbreak branch's custom silhouette, colors, shell and plate data. The survivor renderer adapts the Afterfall squad mesh, hair, palette and `roxy.png` from `codex/roxy-squad-skins` at `2606cad`. It keeps the outbreak NPCs and their AI. Named survivors Roxy, Ezra, Mara, Cole, Nico, Jules, Sage, Finn and Iris use their corresponding looks. Others receive a stable look from the entity UUID. This is a partial visual port with two jacket shapes, standard movement and facial expressions. It does not include the squad branch's wardrobe, weapons or full animation system.

Organ damage and dismemberment currently apply to infected only. The server stores 11 two-bit zones in `afterfall:anatomy_v1`. These are coarse hit regions, not a per-voxel simulation. Detached fragments, blood and death bodies are temporary client effects.

GORE RAGDOLL 0.6.1 was used for comparison. Its automatic conversion dropped the infected model's vertex colors. On the earlier vanilla-skin survivor renderer, a carbine hit changed its own lung and spine counters. The preview uses Afterfall's geometry, hit detection and physics. No external mod code or assets are included. For separate compatibility experiments, exclude both `afterfall:zombie` and `afterfall:survivor` in the external mod's `moddedMobs.blacklist`. This combination remains unverified on the squad build.

## Hosted verification

The preview branch workflow builds the normal JAR, runs the server GameTests and starts a disposable single-player world on GitHub Actions. The client checks carbine hits, pursuit, blast damage, ground contact, a missing arm, hip alignment, expiry and save/rejoin. The workflow publishes the JAR and 11 screenshots as separate artifacts. The client probe source set is excluded from normal builds. Multiplayer, large hordes, uneven terrain and other mod combinations still need testing.
