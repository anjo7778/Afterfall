# Character animation

This describes the client-side pose system behind Roxy, human NPCs and the infected. Nothing here changes AI, navigation, damage, attack timing, reach or hit boxes.

## Files

| Class | Job |
| --- | --- |
| Motion | One small state per drawn entity. Ticks once per game tick and is interpolated for each render. Holds speed, lean, landing, turning, foot heights, gaze, hair, injuries and alarm |
| Stride | Foot path, two-bone leg solver, pelvis height, trunk and shoulder attachment |
| SurvivorMotion | Trunk, neck and arms of a healthy person, on top of Stride |
| UndeadGait | Trunk, neck and arms of the infected, their individual traits and the grab |
| FirstPersonHands | Camera-space hands, driven by the same Motion state |
| Grip, FingerContact, WorldContact | Finger solutions, item attachment, wall and weapon collision |
| Sculpt | Roxy's hair and its movement |
| Tailoring, ClothMotion | Garments, joint fabric, loose hems and cords |

## Walking

The gait clock advances by distance, not time. While a foot carries weight it moves back relative to the hips by exactly the distance the body covers, so it holds its place on the ground. Stride length and contact time are smooth functions of speed, which is why walking, jogging and sprinting have no switch between them. Sidesteps are shorter and quicker.

The heel lands first, the sole rolls and the toe leaves last. The pelvis is then lowered until every loaded leg can reach. Knees and ankles come from the solver.

- **Terrain.** Each foot samples the collision shapes below it, up to half a block above or below the entity. The high leg bends and the pelvis follows the low one.
- **Turning.** Standing feet keep their heading until the hips have wound past them, then step across one at a time.
- **Landing.** The drop speed sets how far the legs compress.
- **Sneaking.** The player renderer lowers a sneaking player by two pixels. The feet now meet the real floor instead of sinking into it.
- **Fatigue.** Low food or health drops the head and trunk slightly and slows the breathing.

## The infected

A trait set is derived from each UUID, so every client sees the same person: the injured side, how badly they limp, cadence, stoop, neck angle, one of four arm carriages, and how often they twitch. An injured leg has short contact and scrapes through. The sound leg carries the time. Poses are authored for a left-side injury and mirrored for the right.

They look up sharply on noticing a target, then commit over about 13 ticks and lose interest over about 29. Hits throw the trunk and leave the head behind. A trip can happen while moving. The grab and bite run for 15 ticks after a swing begins and are purely visual. The server still decides when damage lands.

Regular zombies, husks and zombie villagers use the same traits. Their legs have no knees, so foot planting applies only to the articulated rig.

## Cost

Terrain is probed once per tick within 22 blocks. Hand and weapon collision also stops at 22 blocks. State is created on first draw and dropped 30 ticks after an entity was last drawn.

## Adding a character or weapon

A new character needs the RoxyModel part names, or its own Walker values for contact time, clearance and foot angle. A new weapon needs a Grip.Kind and, if it has a distinct stroke, a case in FirstPersonHands.lead. Two-handed items are listed in Grip.heavy.

## Limits

- The default player skin keeps rigid vanilla legs. Only Roxy has knees and ankles on a player.
- Riding, swimming, gliding and sleeping use the vanilla frame with bent joints added.
- Remote players and mobs are interpolated by the game, so their feet can drift slightly at low update rates.
- Items with custom renderers can still fall back to vanilla hands.
- Corners and very fast swings can still clip.
