# Afterfall Backcountry

Select **Afterfall Backcountry** under World Type when creating a fresh world. This preset changes the Overworld only. It never converts existing terrain. The separate outbreak setting is required for squad recruitment and infection gameplay. Keep it away from existing saves because its population filter removes other mobs.

## Where to settle

A 96 × 96 forest clearing is centered at X 0, Z 0. Other candidate sites occur at multiples of 384 on both axes. Each region has a seeded 24, 48, 96, 160 or 256 block square pad with a blended perimeter. Region weights target 35% plains, 25% forest, 15% rolling wooded hills, 10% mountain plateaus, 10% wetlands and 5% meadows. Rivers, banks and access roads cross regions. These weights describe region selection, not exact surface coverage. Look for fallow rows and hay in former farming areas.

Head west from the clearing to find the access trail. Packed dirt roads run north–south and gravel roads run east–west. Raised timber decks span water. The grid connects regions. There is no city generator in this branch. Vanilla structures take priority and can interrupt routes or pads. Vanilla noise caves remain below the surface. The extra carving pass is disabled. Slopes use eighth-block steps with minor unevenness, not a continuous mesh.

To lay your own route, craft three dirt, coarse dirt, gravel or spruce planks in a row with a stick below the middle. Place the resulting trail, road or bridge blocks and use an empty main hand to cycle their height. Each full cycle returns to full height.

## Driving

Craft the pickup or sedan with the following pattern. I is iron ingot, G glass, M minecart, C black wool. B is an iron block for the pickup or iron ingot for the sedan.

    IGI
    BMB
    C C

Use the item on clear ground. Use the vehicle with an empty hand to board, W/S to accelerate or brake and reverse, A/D to turn, and sneak to dismount. Use a chest on the vehicle to access nine cargo slots. Weight affects acceleration and braking. Use an iron ingot to right an overturned vehicle.

A pickup can step a full block. The sedan tops out at five eighths. Both use four spring samples, surface and rain traction, gravity, chassis pitch and roll, and a sustained tilt threshold for rollover. Collision uses a single chassis box. The wheels follow nearby heights visually. Fuel, damageable suspension and traffic simulation are outside this implementation.

## Squad drivers

Recruit a survivor and use the field terminal on a nearby empty vehicle to assign the closest available squad member. Use it again to release the driver. Follow and local patrol goals use the existing squad orders. Survivors prefer the generated surfaces, paths, gravel and gray or black concrete, with a stronger preference while driving. A passenger follows a short path ahead and brakes near living obstacles. This is local pathfinding, not an autonomous cross-world taxi. Narrow spaces, sharp corners and blocked roads may require intervention.

## Performance

Terrain planning happens during generation. Road shapes are static block models with no block entities. Vehicles sample a bounded set of positions at each wheel. Parked vehicles skip most server ticks. Navigation uses the existing local pathfinder. The hosted client compares same-seed normal and Backcountry camera passes with software rendering at four chunks. Check the AF_ROUTE and AF_PROFILE lines together. They do not predict hardware FPS or large multiplayer loads.

### When to stop tuning

Keep the current behavior when a system meets its goal and there is no demonstrated problem. Check new code and revisit earlier improvements. Give priority to correctness, stable frame times and responsive AI. Avoid cutting visible detail, simulation range, update rates or crowd size to raise a score.

The hosted workflow runs the same commit with and without the six optional performance mods. Both include the same gameplay dependencies. For a code comparison, compare the same profile and scene across commits with matching window, seed, view distance, VSync, settings, dependencies and renderer. A target of 40 FPS corresponds to 25 ms per frame. Averages can hide stalls. Check p95, p99, frames over 50 ms, integrated TPS and sampled heap together.

- Survival exercises the HUD, equipment, terminal and recovery. Normal and Backcountry use moving spectator cameras. The final ten-second Backcountry scene tracks 32 infected, 16 with plates, plus four guards in a clearing. The AI runs and the actors are invulnerable to keep the population stable. This scene does not measure casualties, long sessions or city battles.
- Compare the same 384 chunks and 128 fully equipped load reads with the direct implementations. Each timing uses five passes after two warmups, alternating order. A different result fails the check. Save and reload, independent plate wear, model visibility, updated labels, route and vehicle checks must keep passing.
- Treat one timing shift as a watch item. Investigate a repeated drop over 10% in FPS, a rise over 15% in p95 time, more than five additional frames over 50 ms, integrated TPS under 19.5, or sampled heap up over 20%. Compare at least two similar runs before calling a timing regression. Heap samples alone cannot establish a leak.
- Fix verified correctness bugs promptly. For speed changes, require a measured bottleneck or demonstrably repeated work. Stop once the target is met. Reconsider an optimization if the effect is within noise, complexity outweighs the benefit or another metric consistently worsens.
