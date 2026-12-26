# Two stationary Alley streetwear previews. Run in a clear shaded area, facing horizontally.
execute rotated ~ 0 positioned ^1 ^ ^3 run summon minecraft:villager ~ ~ ~ {CustomName:'{"text":"Roxy"}',Tags:["afterfall.roxy_preview","afterfall.alley"],NoAI:1b,Silent:1b,Invulnerable:1b,PersistenceRequired:1b}
execute rotated ~ 0 positioned ^-1 ^ ^3 run summon minecraft:zombie_villager ~ ~ ~ {CustomName:'{"text":"Roxy"}',Tags:["afterfall.roxy_preview","afterfall.alley"],NoAI:1b,Silent:1b,Invulnerable:1b,PersistenceRequired:1b}
execute as @e[tag=afterfall.roxy_preview,distance=..4] at @s run tp @s ~ ~ ~ facing entity @p eyes
