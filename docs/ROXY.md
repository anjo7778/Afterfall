# Afterfall | Playing as Roxy
Minecraft 1.21.1 • NeoForge 21.1.235 • Java 21 • Alpha 1 base 39a75ff

Use Afterfall-ThirdPerson.jar as the only Afterfall jar in a separate test profile. Keep the client and server versions the same. Back up saves before switching. Existing worn clothing attachments keep their identifiers. The old G screen and the remove command have been retired.

[Original Roxy concept art](reference/roxy-concept.png) shows the front and back of her outfit, hair, accessories and facial expressions.

## Play as Roxy

Press **E** in Survival. With an empty cursor, click the face in the upper left of the character preview. Click it again to return to your usual skin. You can also use `/afterfall skin roxy` and `/afterfall skin default`. This selection belongs to your character. It survives reloading a save and respawning. Switching models keeps all worn items in place and leaves your account skin unchanged.

If any vanilla armor slot is occupied, the player uses the standard skin and armor renderer. Remove that equipment to see Roxy again. The six Afterfall clothing slots are separate from armor. Switching models leaves the choice under **Fit** intact.

To recreate the outfit in the footage in a test world with commands enabled, run these commands once and equip the four pieces in order under the crafting grid.

```mcfunction
/give @s afterfall:alley_jacket
/give @s afterfall:ash_crop_top
/give @s afterfall:strap_cargos
/give @s afterfall:midnight_high_tops
```

## Try it in game

Start with no outerwear. Check both an empty hand and an axe in first person. Equip a shield in the other hand, hold Use, then try a bow with the second hand empty and an arrow in your inventory. Switch to third person with F5. Try taking the coat on and off while holding an item. Approach a solid wall with empty hands and compare against a low slab.

For the two stationary streetwear models, use /function afterfall:roxy/alley in a clear shaded space with commands enabled. Use /function afterfall:roxy/clear nearby to remove the tagged previews. The racing set stays available with /function afterfall:roxy/show. Existing Roxy outfits and saved player gear are preserved.

The new set uses black wool and the tailored recipes in COLLECTIONS.md, with iron nuggets in place of gray dye. The four item IDs are afterfall:alley_jacket, afterfall:ash_crop_top, afterfall:strap_cargos and afterfall:midnight_high_tops. All four support normal equipment, dirt, washing and comfort. Right-click the equipped jacket with an empty cursor to lift the hood. The alley jacket or ash top also selects a dark fringe and gray irises on human Roxy. The racing colors return on the NPC when both pieces are removed. The playable Roxy keeps the dark fringe and gray eyes across outfit changes.

## Third person and first person

Roxy uses the same adult model in the inventory and both F5 views. Walk, sprint, jump, crouch, strafe and turn on the spot to see her shift weight. Attacking uses the swinging arm. The other hand can keep holding a shield. The human NPC shares the walking poses. Infected Roxy has her own limp, reach, grab and wall response. See ANIMATION.md for how the poses are built and what is still approximate.

In first person, Roxy has bare hands and a dark band on each wrist. On your regular skin, short sleeves and bare arms use your skin pixels, including the optional outer sleeve layer. Highly patterned skins can stretch across joints. Long Afterfall coats add dark gloves. Special movement and chest equipment can put the regular player arms back into the standard pose.

The two camera views share the finger joints and item attachment. The first-person camera positions the hands separately for visibility. Close surfaces lower weapons and open an empty palm. Bow and crossbow grips use a second hand when it is free. Food and potion use raise the item while keeping the grip. The outgoing hand lowers as the next item rolls up. Swords cut across the view, tools swing in an overhead arc and an empty hand punches. An axe is held in both hands when the other one is empty. At a sprint the off hand lets go in third person. Maps, scoping and unsupported item renderers can still use vanilla item animations.

## Contact with blocks

The external solver samples fingers, palm and forearm against solid block shapes. It also checks the edges of shields, bows, shafts and blades. The camera view uses three short block traces near the eye and hand. These are visual approximations. A weapon can still clip through a corner, and the two views can resolve a surface differently. Combat reach, damage, AI and hitboxes are unchanged. Moving entities and full-body collision are outside this system.

Zombie Roxy drags one injured leg. Which leg, how badly, how far she stoops and how she carries her arms come from the entity's UUID. When braced at a wall, her hands scrape at different heights as her shoulders push and recover. The longer legs share the original ground plane. Her ponytail follows the head and stride.

## Hands and zombie movement

Human and infected Roxy have separately posed wrists, four three-segment fingers and a two-segment thumb on each hand. Running firms the grip. Both hands use individual finger contacts when holding items. Equip an item in either hand to see the grip. Tools, blades, torches, food, bottles, flat items and blocks change wrist angle, elbow bend, finger spread and thumb position.

For a test with commands enabled, stand near Roxy and run /item replace entity @e[type=villager,name=Roxy,sort=nearest,limit=1] weapon.mainhand with minecraft:iron_axe. Try apple, torch, oak_planks, potion or iron_sword. Use weapon.offhand for her other hand and air to clear a slot. For infected Roxy replace type=villager with type=zombie_villager.

The client checks oriented boxes for each finger segment and glove against item geometry and already posed fingers. Flat sprites use opaque runs from the first frame of the representative texture, up to 128 pixels per side. The hand solves once and reuses the result for the same item model and grip. A block uses a cube. Shields, bows, crossbows and tridents use dedicated contact shapes. Other special renderers and unsupported item uses fall back to a generic grip or vanilla rendering. Multipart items, animated textures and custom renderers can differ from their collision shapes. World contact uses samples along the hand, forearm and held grip. It does not simulate every edge of a weapon or shield, moving entities, ropes, or full-body dynamics. Fast swings and tight corners can still clip. There is no manual finger control. Other mobs retain their original hand geometry.

Zombie Roxy uses a forward lean, asymmetrical steps, an uneven knee bend and a gradual arm reach. The shoulders lead the head through each weight shift. A trailing knee marks the short step and the hands reach farther during pursuit. An attack uses a brief windup followed by a quick extension and slower recovery. Regular zombies, zombie villagers, husks and land-based drowned use the same movement with the joints their models provide. Two client-side Mixins apply the gait after the normal pose. Other animation mods may override these joints. Riding, swimming, using items and sleeping bypass the gait. AI, attacks, navigation speed and hit boxes are unchanged.

## Your inventory

Press E in Survival. The four slots below crafting hold outerwear, a shirt, bottoms and shoes from left to right. Pick up an item and click its slot to put it on. Click again to pick it up. Shift-click a garment in storage to wear it or swap it with the equipped piece. Shift-click an equipped garment to return it to an empty inventory space. You can also use a held garment in the air. The orange line shows dirt. Hover to read dirt and wear separately.

The Fit control beside the character preview switches between straight and contoured cuts and saves the choice on the player. Your regular skin starts straight. Roxy defaults to contoured until you choose a fit. Fit follows the wearer, so swapping an item never changes its dirt, wear or name. The regular player model keeps its skin pixels under clothing. Custom skins and armor may clip. Clothing affects comfort but gives no armor points.

The six click targets use Afterfall equipment storage and the vanilla inventory cursor. They leave vanilla slot numbers unchanged. No Curios dependency or accessory slot is required. The Creative item browser is unchanged. Find garments in Combat. Compatibility with third-party inventory layouts has not been tested.

## Base layers

The two slots under Fit hold an undergarment top and bottom. They work like the other slots. Wear them together or separately. A shirt or closed outer layer hides the top. Pants, shorts and skirts hide the bottom. Hidden items still affect warmth and can become dirty. The base Roxy mesh stays covered with empty slots. The custom body and anatomical details apply to Roxy. Players who keep the default model retain their skins. Regular villagers keep their robes.

Craft the top with S.S / WWW / SSS and the bottoms with SSS / WWW / W.W. Use string for S, leave dots empty and match W to the wool below.

| Wool | Top | Bottoms | Warmth per piece |
| --- | --- | --- | --- |
| Black | Graphite Sports Bra | Graphite Briefs | 1 / 1 |
| Purple | Lilac Bralette | Lilac Boyshorts | 1 / 1 |
| Blue | Ocean Compression Top | Ocean Trunks | 1 / 1 |
| Red | Merino Undershirt | Merino Boxers | 3 / 2 |

## Seasonal gear

The 16 seasonal sets in COLLECTIONS.md add 32 light and 32 insulated pieces. Each light piece adds one point. Cold-weather outfits have heavier coats, fleece or knit tops, long trousers and lined footwear. Tundra and Northern are insulating, while the other six winter coats also repel rain. Summer patterns use a feather and winter patterns use rabbit hide. The gallery shows each set on human and zombie Roxy with the coat on and off. Weather and biome drive the comfort system. Equipping clothing does not change the world season.

## Hoodies and motion

Right-click a worn hoodie in the outerwear slot with an empty cursor to put the hood up or down. Left-click to pick up the item. The hood setting follows the item when you take it off, store it, wash it or give it away. The raised hood adds one warmth point. This works on the original teal hoodie and 16 new hoodies. See HOODIES.md for cuts and recipes.

On each client, damped springs move the loose edges of outerwear and the drawstrings. Loose hems twist during turns, cords swing on braking and the nape follows head movement. Rain and water add weight. Speed, turning, impact, the wearer's gait and garment weight drive the motion. Each character has a separate state. The motion resets on teleport or garment change. Roxy's ponytail, side locks and fringe use the same springs, driven by the head. The regular player keeps the original head, body and leg rig.

## Temperature comfort

Hover a garment to see warmth and breathability. In Survival the thermometer below the crafting output shows total effective insulation. Hover to see climate, wetness, and comfort. The range of 16 to 28 points is comfortable. These are gameplay points, not degrees. The game estimates climate from biome, altitude, time, shelter, weather and dimension. Water and exposed rain reduce insulation. Rain shells block the rain penalty. Sprinting adds heat, especially under poorly ventilated fabric.

Outside that range a survival character uses extra food energy every five seconds, capped at 0.28 exhaustion per interval. Set clothingStrain to false in afterfall-common.toml to keep the display and disable that cost. There is no new direct damage. Villagers consider warmth when picking between garments they own.

Try a Sun hoodie with the coral tank, denim shorts and slip-ons in summer conditions. Use Sherpa fleece, thermal knit, snow pants and snow boots in cold climates. There is no new seasonal calendar. 

## Villagers

Crouch and use a garment in your main hand on an adult villager. Confirm to offer it, or cancel to keep it. Clean, unworn pieces offered to a shepherd in Survival get a sale prompt for one emerald. Other offers are gifts. A shepherd may also unlock a jacket or hoodie sale in their apprentice trades. The villager has one spare space per clothing type and may decline. Keep within four blocks and in sight. Empty hands still work for cleric aid.

Adult villagers choose from what they own. Dirty and worn pieces score lower. In rain they favor a slicker or racing jacket, and in snow climates they favor a parka, hoodie or cardigan. A tie preserves the current outfit. Busy or frightened villagers wait. Zombies do not trade or change clothes. Worn and spare garments follow conversion and curing and can drop on death. No player-facing NPC equipment screen is available.

## Laundry

Hold a removed garment and use it on a water cauldron. Each successful wash takes one level. Garment dirt increases by 10 every 2,400 active ticks and by 25 on damage. Damage also adds wear. A wash cleans the item and leaves wear intact.

Place a water cauldron on cyan wool to share it with nearby villagers. An idle villager standing next to it can wash one garment with at least 25% dirt per minute when mobGriefing is enabled. They do not seek out distant laundry stations. Other cauldrons stay private. Powered washing machines are still planned.

## Roxy

Name an adult villager or zombie villager Roxy to use the custom model. In a commands-enabled test world use /function afterfall:roxy/show under cover for stationary previews and /function afterfall:roxy/clear nearby to remove them.

Pick up matching wool to unlock recipes. See COLLECTIONS.md for all 49 collections. The second 16 sets use gray dye and the second recipe table. The five original pieces use the patterns below.

Read each row left to right. A dot is an empty slot. R red wool, W white wool, C cyan wool, B black wool, S string, L leather.

| Item | Top | Middle | Bottom | ID |
| --- | --- | --- | --- | --- |
| Racing jacket | RSR | WRW | R.R | afterfall:racing_jacket |
| Teal hoodie | CCC | CSC | C.C | afterfall:teal_hoodie |
| Ribbed tank | W.W | WSW | .W. | afterfall:ribbed_tank |
| Cargo pants | BSB | B.B | L.L | afterfall:cargo_pants |
| Racing high-tops | R.R | L.L | W.W | afterfall:high_tops |

## Development

Build with `gradlew.bat build runGameTestServer`. The footage comes from the NeoForge development client in an isolated world. A scripted fixture equips a Survival player, selects Roxy through the inventory network action, sets movement and use inputs, moves the infected test actor and records the game. The F5 and first-person shots use the game cameras. A separate tracking camera shows the player close-ups and the infected NPC. The fixture and the temporary street are excluded from the release. Full mesh collision, third-party animation mods, shaders and long multiplayer sessions remain unverified.
