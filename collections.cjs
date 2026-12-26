const fs=require('fs'),z=require('zlib')
const root='src/main/resources/',a='assets/afterfall/',lang=JSON.parse(fs.readFileSync(root+a+'lang/en_us.json','utf8').replace(/^\uFEFF/,''))
function save(path,v){fs.mkdirSync(require('path').dirname(root+path),{recursive:true});fs.writeFileSync(root+path,Buffer.isBuffer(v)?v:JSON.stringify(v,null,2)+'\n')}
// Run with Node 22+ from the project root. The generated assets are checked in.
const sets=[["VARSITY","red","Varsity Jacket|Campus Tee|Indigo Jeans|Court Sneakers","ac253e f4e4c0 375582 be3543 f8eacf"],["UTILITY","orange","High Vis Vest|Mechanic Shirt|Workshop Trousers|Steel Toe Boots","ff7920 465269 44495a 694538 f9ed78"],["ALPINE","light_blue","Glacier Parka|Thermal Knit|Snow Pants|Snow Boots","5596cd e1eaf0 335577 456383 f6e6cd"],["FOREST","green","Ranger Jacket|Olive Henley|Trail Trousers|Hiking Boots","52673c b5ae71 816641 704331 d89542"],["CLINIC","cyan","Clinic Coat|Scrub Top|Scrub Pants|Clinic Clogs","eeeeee 29979a 217f86 dceaf0 4acbd0"],["TAILORED","gray","Suit Jacket|Shirt and Tie|Dress Slacks|Oxford Shoes","363947 e5e3dc 353641 302735 b72341"],["TRACK","blue","Track Jacket|Team Jersey|Running Shorts|Track Trainers","304fbb 527deb 233572 4261bd f6f2de"],["COAST","pink","Sunset Overshirt|Coral Tank|Denim Shorts|Canvas Slip Ons","eb839c ffe2cf 6080a7 e47d79 ffdaa0"],["PUNK","purple","Studded Vest|Skull Tee|Ripped Jeans|Platform Boots","322839 463250 3e3247 221e2b cd80eb"],["RESCUE","yellow","Turnout Jacket|Station Tee|Turnout Pants|Rescue Boots","b18948 263352 947042 303138 eeff63"],["RANCH","brown","Ranch Duster|Red Flannel|Bootcut Jeans|Western Boots","83513a b23b35 41587c 8c5137 f3bc7e"],["ACADEMY","white","Navy Blazer|Ribbon Blouse|Pleated Skirt|Loafers","2e3862 fff2dd 364368 513939 c64552"],["STORM","lime","Rain Slicker|Striped Tee|Waterproof Pants|Rain Boots","c7df39 77b3be 3e626d d1c533 303e55"],["TACTICAL","black","Field Vest|Camo Shirt|Field Pants|Combat Boots","41433b 687052 535744 2a2b29 a49769"],["LOUNGE","magenta","Plush Cardigan|Star Pajama Top|Pajama Pants|Slippers","bb74b0 d794cc 7d5c9f b680c6 f9d9f5"],["MOTO","light_gray","Leather Moto Jacket|Charcoal Tank|Leather Pants|Riding Boots","2f2b31 55515c 35313a 2d2b36 c1c6ca"]]
const second=[["COURIER","red","Courier Shell|Dispatch Tee|Messenger Cargos|Pedal Sneakers","d04535 343e51 233044 394459 fde2a1"],["FLIGHT","orange","Shearling Bomber|Flight Henley|Pilot Trousers|Aviator Boots","6d422f b7a486 504c43 4c3327 f4d6ad"],["DENIM","light_blue","Washed Denim Jacket|Cloud Tank|Stonewash Jeans|Ivory Plimsolls","658ebb f4e9dd 52779d e9deca e3bf89"],["BOTANIC","green","Garden Apron|Fern Blouse|Cuffed Chinos|Garden Clogs","506d50 e1dab2 967c54 79553f e3c078"],["MARINA","cyan","Sailing Smock|Breton Shirt|Deck Shorts|Boat Shoes","1d7285 f0e7d7 233b51 8e5c41 1c3951"],["METRO","gray","Herringbone Overcoat|Merino Rollneck|Pinstripe Trousers|Chelsea Boots","686775 282631 383847 2a252b c4a882"],["PATROL","blue","Patrol Vest|Uniform Shirt|Service Pants|Patrol Boots","212c3d 4d6a91 283651 29252b f5c46d"],["BALLET","pink","Wrap Cardigan|Rose Camisole|Studio Leggings|Ballet Flats","cd91a1 f1ccc9 4d394b e8b6ad f9ddca"],["ARCADE","purple","Neon Windbreaker|Pixel Heart Tee|Wide Leg Jeans|Neon Runners","57348d 211d35 33284e 60469c 56ebdb"],["FOUNDRY","yellow","Welding Apron|Heavy Work Shirt|Reinforced Pants|Metatarsal Boots","a06636 4f4f55 3e4248 563625 f1ae41"],["EXPEDITION","brown","Expedition Gilet|Sandstone Shirt|Safari Shorts|Desert Boots","92704b e7c999 7d6241 bc9160 563c2a"],["KITCHEN","white","Chef Whites|Kitchen Tee|Check Trousers|Kitchen Clogs","ece8dc a8a5a1 34323d 292632 3c3743"],["VELO","lime","Cycling Shell|Race Jersey|Cycling Shorts|Clip In Shoes","acc93c 333b4a 282939 393d49 d0ee5e"],["NIGHT","black","Black Trench|Onyx Turtleneck|Belted Trousers|Lace Up Boots","2d2c38 4e4958 23222d 252331 b6a38b"],["FESTIVAL","magenta","Fringe Vest|Sunburst Tank|Patchwork Shorts|Festival Boots","8b445e f4c89b 637297 774f38 f7be65"],["SUMMIT","light_gray","Quilted Puffer|Half Zip Fleece|Ski Pants|Insulated Boots","b3c7cd 733040 33404a 38404c ff7356"]]
const seasonal=[["HIBISCUS","red","Hibiscus Camp Shirt|Pearl Rib Tank|Frayed Cutoffs|Hibiscus Espadrilles","d74442 fff0d4 4284a1 b53836 ffde91"],["TIDAL","cyan","Tide Pool Vest|Rip Curl Tee|Lagoon Boardshorts|Reef Shoes","168789 f7deb5 203e50 1e7286 f5914b"],["CITRUS","yellow","Lemon Bolero|Daisy Cami|Buttercup Skort|Daisy Flats","f5ba3d fffff0 568682 e4a337 fff1ba"],["DUNE","brown","Linen Field Shirt|Sand Rib Tank|Oasis Cargo Shorts|Cork Sandals","c69968 ffe4bf 665648 774c34 f0d595"],["SPRINT","lime","Relay Vest|Pace Tank|Split Shorts|Dash Runners","20273a a2e33b 323341 262839 adf24a"],["SORBET","pink","Sorbet Shrug|Peach Jersey|Rose Pleats|Milk Sneakers","ec8b99 fff4de ad445f f6d7cd fff0c8"],["CABANA","light_blue","Cabana Shirt|Sky Singlet|Sailor Shorts|Deck Sandals","4daacb fffff2 30486a c99463 ffe4bc"],["BOARDWALK","purple","Skate Gilet|Graffiti Tee|Skater Shorts|Half Pipe Shoes","554176 e4ae52 302938 8a59b2 f1ac60"],["BOREAL","green","Boreal Parka|Fir Nordic Knit|Pine Overpants|Fur Snow Boots","205847 cb5941 2c3541 694034 ffe4b5"],["BLIZZARD","white","Blizzard Puffer|Lake Thermal|Ice Bib Pants|Frost Boots","deebef 54839a 395a74 f2e7d1 67cddd"],["EMBER","orange","Ember Ski Shell|Firelight Fleece|Lava Ski Pants|Buckle Ski Boots","ec622d 384357 263244 344056 ffdf88"],["TUNDRA","gray","Tundra Duffel|Heather Cable Knit|Charcoal Cords|Lined Lace Boots","48475a c09371 393344 522e27 e0b684"],["POLAR","blue","Polar Anorak|Glacier Zip Knit|Avalanche Pants|Glacier Boots","24599b 9bc0d4 192a45 172b45 f9ab37"],["MULBERRY","magenta","Berry Down Coat|Cranberry Knit|Plum Snow Pants|Mulberry Boots","a73362 f3af90 40273f 622537 fce3ce"],["NORTHERN","light_gray","Silver Shearling|Porcelain Sweater|Slate Wool Trousers|Sheepskin Boots","a49185 6a303d 484654 795542 fff1db"],["NIGHTFALL","black","Nightfall Tech Parka|Carbon Thermal|Storm Cargos|Night Patrol Boots","232435 424456 333445 22222a fa6740"]]
sets.push(...second,...seasonal,["ALLEY","black","Alley Jacket|Ash Crop Top|Strap Cargos|Midnight High Tops","302c36 bdb7c4 37323e 282532 e9e6f4"])
const cuts=[
['   xxxx ','  xaadax',' xxppaxx','xppppaxx','xppppadx','xppppadx','xaaxppdx','xppxppdx','xppxaddx','xppxppdx',' xxpppdx','   xaaax','   xxxx '],
['   xxxx ','  xppaxx',' xxpppaa','xppppppp','xppxpppp','xaaxpppp',' xxhpppp','   xpppp','   xpppp','   xpppp','   xdddd','   xxxx '],
['  xxxxxx','  xdaaaa','  xppppa','  xhpppp','  xppppx','  xhpppx','  xppppx','  xppppx','  xhpppx','  xppppx','  xddddx','  xxxxxx'],
['    xxx ','   xaax ','   xppx ','   xppx ','   xapx ','  xappx ',' xppppx ','xhhpppx ','xdddddx ','xxxxxxx ']]
let recipes=[['WSW','WLW','W W'],['W W','WSW','WWW'],['WLW','WSW','W W'],['W W','S S','L L']]
const shade=(p,k)=>[16,8,0].reduce((t,n)=>t*256+Math.min(255,Math.round((p>>n&255)*k)),0)
const extraPatterns=[['WSW','WGW','WLW'],['WSW','WGW',' W '],['WLW','WGW','S S'],['W W','G G','LSL']]
const seasonalPatterns=[['WSW','WFW','WLW'],['WSW','WFW',' W '],['WLW','WFW','S S'],['W W','F F','LSL']]
let book=[]
for(const [style,wool,names,palette] of sets){
const newer=second.some(x=>x[0]===style)
if(style==='COURIER')book.push('','','## Tailored collection','','Use the matching wool and gray dye for the new patterns.','','| Set | Wool | Outerwear | Shirt | Bottoms | Shoes |','| --- | --- | --- | --- | --- | --- |')
if(style==='ALLEY')book.push('','## Alley streetwear','','Use the tailored patterns with black wool and iron nuggets in place of gray dye. Right-click the equipped jacket to raise its hood.','','| Set | Wool | Outerwear | Shirt | Bottoms | Shoes |','| --- | --- | --- | --- | --- | --- |')
const season=seasonal.findIndex(x=>x[0]===style)
if(season===0||season===8)book.push('','## '+(season===0?'Summer':'Winter'),'','| Set | Wool | Outerwear | Shirt | Bottoms | Shoes |','| --- | --- | --- | --- | --- | --- |')
let list=names.split('|'),rgb=palette.split(' ').map(x=>parseInt(x,16))
book.push('| '+[style[0]+style.slice(1).toLowerCase(),wool.replace('_',' '),...list].join(' | ')+' |')
for(let i=0;i<4;i++){
let name=list[i],id=name.toLowerCase().replaceAll(' ','_'),pattern=(season>=0?seasonalPatterns:newer||style==="ALLEY"?extraPatterns:recipes)[i]
let materials={W:wool+'_wool',S:'string'}
if(season>=0)materials.F=season<8?'feather':'rabbit_hide'
if(newer)materials.G='gray_dye'
if(style==='ALLEY')materials.G='iron_nugget'
if(i!==1)materials.L='leather'
let p=rgb[i], colors={p,a:rgb[4],h:shade(p,1.27),d:shade(p,.62),x:0x201d2c}
let rows=cuts[i].slice()
if(style==='ALLEY'){
 if(i===0){rows[1]='  xaaaaa';rows[2]=' xxaahda';rows[5]='xaaxppah';rows[10]=' xxhppdx'}
 if(i===1)rows.splice(-5,3)
 if(i===2)rows.splice(3,3,'  xahppd',' xxdaddp',' xppdppp')
 if(i===3){rows[6]=' xppxaaa';rows[7]='xppaaaap'}
}
if(i===0){
 if(['TACTICAL','PUNK','UTILITY','PATROL','BOTANIC','FOUNDRY','EXPEDITION','FESTIVAL'].includes(style))rows.splice(3,8,'  xppaxx','  xppadx','  xaaaaa','  xppadx','  xppadx','  xaapdx','  xpppdx','  xddpdx')
 if(['RESCUE','STORM','ALPINE','SUMMIT','KITCHEN','VELO','MARINA'].includes(style)){rows[5]='xaaaaaaa';rows[8]='xaaxpppa';rows[9]='xppxaaaa'}
 if(['ACADEMY','TAILORED','RANCH','CLINIC','LOUNGE','METRO','NIGHT','BOTANIC','FOUNDRY'].includes(style))rows.splice(11,0,'   xppdx','   xppdx')
}
if(i===1){
 if(['COAST','MOTO','DENIM','BALLET','FESTIVAL'].includes(style))rows.splice(2,5,'  xpppxx','  xpppaa','  xppppp','  xppppp','  xppppp')
 if(['RANCH','STORM','ALPINE'].includes(style))for(let j of [4,7,9])rows[j]='   xaaaa'
 if(['ACADEMY','TAILORED'].includes(style))for(let j of [3,4,5,6,7])rows[j]=rows[j].slice(0,7)+'a'
}
if(i===2){
 if(['TRACK','COAST','MARINA','EXPEDITION','VELO','FESTIVAL'].includes(style))rows.splice(6,4)
 if(style==='ACADEMY')rows=['  xxxxxx','  xdaaaa','  xppdpp','  xphdph',' xpphdph',' xpphdph',' xpphdph','xppphdph','xaaaaaaa','xxxxxxxx']
 if(['TACTICAL','UTILITY','FOREST','COURIER','PATROL'].includes(style))rows.splice(3,3,' xaaappp',' xppdppx',' xdddppx')
}
if(i===3 && ['CLINIC','TRACK','VARSITY','LOUNGE','COAST','ACADEMY','TAILORED','KITCHEN','BALLET','MARINA','ARCADE','COURIER','DENIM','BOTANIC','VELO'].includes(style))rows.splice(1,3)
if(newer){
 if(i===0 && ['BOTANIC','FOUNDRY'].includes(style))rows=['   xxxx ','   xaxx ','   xapxx','   xpppx','  xppppp','  xppppp','  xaaaaa','  xppppp','  xhpppd','  xhpppd','  xppppp','  xddddd','  xxxxxx']
 if(i===0 && style==='SUMMIT')for(let j of [4,6,8,10])rows[j]='xdddppda'
 if(i===1 && ['MARINA','COURIER','VELO','SUMMIT'].includes(style))for(let j of [5,7,9])rows[j]='   xaaaa'
 if(i===1 && style==='ARCADE')rows.splice(4,4,'xppxppaa','xaaxpaaa',' xxhppaa','   xpppa')
 if(i===2 && !['VELO','FESTIVAL'].includes(style))rows[4]='  xahppx'
 if(i===3)rows[rows.length-3]='xaaaapx '
}
if(season>=0){
 if(season<8){
   if(i===0){rows.splice(5,5,' xxppadx','   xaapx','   xppdx');if([1,4,7].includes(season))rows.splice(2,4,'  xppaax','  xppadx','  xaaadx')}
   if(i===1 && ![1,5,7].includes(season))rows.splice(2,5,'  xpppxx','  xpppaa','  xppppp','  xppppp')
   if(i===2){rows.splice(6,4);rows[5]='  xaaaax'}
   if(i===3)rows.splice(1,3)
 }else{
   if(i===0){rows[1]='  xaaaax';rows[2]=' xxaaaxx';for(let j of [4,7,9])rows[j]=[9,13].includes(season)?'xddxdddx':'xppxpaax'}
   if(i===1)rows.splice(6,1,'xppxpppp','xaaxahap',' xxhpppp')
   if(i===2)rows[7]='  xaaapx'
   if(i===3)rows[1]='  xaaaaa'
 }
}
lang['item.afterfall.'+id]=name
save(a+'models/item/'+id+'.json',{parent:'minecraft:item/generated',textures:{layer0:'afterfall:item/'+id}})
save('data/afterfall/recipe/'+id+'.json',{type:'minecraft:crafting_shaped',category:'equipment',pattern,key:Object.fromEntries(Object.entries(materials).map(([k,v])=>[k,{item:'minecraft:'+v}])),result:{id:'afterfall:'+id,count:1}})
let b=Buffer.alloc(65*16),hdr=Buffer.alloc(13);hdr.writeUInt32BE(16);hdr.writeUInt32BE(16,4);hdr[8]=8;hdr[9]=6
rows.forEach((row,y)=>{for(let x=0;x<16;x++){let c=colors[row[Math.min(x,15-x)]];if(c)b.writeUInt32BE(c*256+255,65*(y+Math.floor((16-rows.length)/2))+x*4+1)}})
function chunk(n,d){let r=Buffer.alloc(d.length+12);r.writeUInt32BE(d.length);r.write(n,4);d.copy(r,8);r.writeUInt32BE(z.crc32(r.subarray(4,-4)),r.length-4);return r}

save(a+'textures/item/'+id+'.png',Buffer.concat([Buffer.from('89504e470d0a1a0a','hex'),chunk('IHDR',hdr),chunk('IDAT',z.deflateSync(b)),chunk('IEND',Buffer.alloc(0))]))
}
}
save(a+'lang/en_us.json',lang)
fs.writeFileSync('docs/COLLECTIONS.md','# Clothing collections\n\nEach set uses its listed wool color. Mix pieces freely. Clothing affects comfort and grants no armor.\n\n| Set | Wool | Outerwear | Shirt | Bottoms | Shoes |\n| --- | --- | --- | --- | --- | --- |\n'+book.join('\n')+'\n\n## Crafting\n\nW is the matching wool, S is string, L is leather and a dot is an empty square. Read rows from left to right.\n\n| Slot | Top | Middle | Bottom |\n| --- | --- | --- | --- |\n'+recipes.map((r,i)=>'| '+['Outerwear','Shirt','Bottoms','Shoes'][i]+' | '+r.map(row=>row.replaceAll(' ','.')).join(' | ')+' |').join('\n')+'\n')

fs.appendFileSync('docs/COLLECTIONS.md','\n## Tailored recipes\n\nUse the same key as above, plus G for gray dye.\n\n| Slot | Top | Middle | Bottom |\n| --- | --- | --- | --- |\n'+extraPatterns.map((r,i)=>'| '+['Outerwear','Shirt','Bottoms','Shoes'][i]+' | '+r.map(row=>row.replaceAll(' ','.')).join(' | ')+' |').join('\n')+'\n')
for(const [style,wool,names] of sets){
  let ids=names.toLowerCase().replaceAll(' ','_').split('|').map(id=>'afterfall:'+id)
  let extra=style==="ALLEY"||seasonal.some(x=>x[0]===style)||second.some(x=>x[0]===style)?[]:{red:['racing_jacket','high_tops'],cyan:['teal_hoodie'],white:['ribbed_tank'],black:['cargo_pants']}[wool]||[]
  save('data/afterfall/advancement/recipes/clothing/'+style.toLowerCase()+'.json',{
    parent:'minecraft:recipes/root',
    criteria:{wool:{trigger:'minecraft:inventory_changed',conditions:{items:[{items:'minecraft:'+wool+'_wool'}]}}},
    rewards:{recipes:ids.concat(extra.map(id=>'afterfall:'+id))}
  })
}

fs.appendFileSync('docs/COLLECTIONS.md','\n## Seasonal recipes\n\nF means a feather for summer pieces and rabbit hide for winter pieces. Use wool of the listed color.\n\n| Slot | Top | Middle | Bottom |\n| --- | --- | --- | --- |\n'+seasonalPatterns.map((r,i)=>'| '+['Outerwear','Shirt','Bottoms','Shoes'][i]+' | '+r.map(row=>row.replaceAll(' ','.')).join(' | ')+' |').join('\n')+'\n')
const hoodies=[["red","Pit Lane","ad2735 ffefe0 262430",1,"Track"],["orange","Canyon","cf6434 f4c08b 512e28",2,"Trail"],["yellow","Sunbeam","f5bd40 fff1c1 964938",0,"Sun"],["lime","Voltage","a6c843 272b34 627437",1,"Track"],["green","Evergreen","35604b e3c496 1d3833",3,"Sherpa"],["cyan","Lagoon","1a9694 e1fbdf 135c6a",0,"Sun"],["blue","Cobalt","3654a6 f1e7d0 18284e",2,"Campus"],["light_blue","Glacier","79b0d4 f6f1e5 395b7a",3,"Sherpa"],["purple","After Hours","664897 de98fa 2a213e",2,"Campus"],["magenta","Pulse","ac3974 ffcfa5 441f41",1,"Track"],["pink","Blossom","e4a2ae fce5cd 9e5362",0,"Sun"],["white","Cloud","efe9d9 5b8391 b6afa7",1,"Track"],["light_gray","Fog","9fadb7 ff934a 394655",2,"Trail"],["gray","Graphite","4b505b bbe5de 272b35",2,"Campus"],["black","Midnight","282832 f38449 13161e",3,"Sherpa"],["brown","Timber","73503f f5d7a4 422c27",3,"Sherpa"]]
let guide=['# Hoodies','','Pick up the matching wool to unlock its recipe. All hoodies occupy the coat slot. Ratings are gameplay values. Higher warmth helps in cold weather. Higher breathability reduces heat buildup during exercise.','','| Hoodie | Wool | Cut | Warmth | Breathability |','| --- | --- | --- | --- | --- |']
for(const [wool,name,hex,weight,cut] of hoodies){
 const id=name.toLowerCase().replaceAll(' ','_')+'_hoodie'
 const [p,a1,d]=hex.split(' ').map(c=>parseInt(c,16))
 const colors={p,a:a1,d,x:0x19181f,h:shade(p,1.2),s:shade(p,.82)}
 let rows=['    xxxx','   xhppp','   xpsdd','  xxpsdx',' xpppadx','xhpppapa','xpppsapp','xppspppp','xppspppp','xppspddd','xpsspdhh','xsxspssp','xdxppppp',' x xdddd','    xxxx']
 if(cut==='Sun')rows.splice(8,5,'xdxppppp',' x xpppp','   xpppp')
 if(cut==='Track')rows.splice(6,3,'xaassapp','xppspaap','xppspppa')
 if(cut==='Campus')rows.splice(7,3,'xppsppaa','xppspapa','xpssppaa')
 if(cut==='Trail')rows.splice(7,3,'xppspppd','xppsaadd','xpsspppd')
 if(cut==='Sherpa')rows.splice(2,3,'   xaadd','  xxpaaa',' xpppaad')
 const pattern=[['WSW',' W ','WSW'],['WWW','SLS','W W'],['WWW','SWS','WLW'],['WWW','SLS','WLW']][weight];
 const materials={W:wool+'_wool',S:'string'}; if(weight>0)materials.L='leather';
 let full=name+' '+cut+' Hoodie'
 lang['item.afterfall.'+id]=full
save(a+'models/item/'+id+'.json',{parent:'minecraft:item/generated',textures:{layer0:'afterfall:item/'+id}})
save('data/afterfall/recipe/'+id+'.json',{type:'minecraft:crafting_shaped',category:'equipment',pattern,key:Object.fromEntries(Object.entries(materials).map(([k,v])=>[k,{item:'minecraft:'+v}])),result:{id:'afterfall:'+id,count:1}})
let b=Buffer.alloc(65*16),hdr=Buffer.alloc(13);hdr.writeUInt32BE(16);hdr.writeUInt32BE(16,4);hdr[8]=8;hdr[9]=6
rows.forEach((row,y)=>{for(let x=0;x<16;x++){let c=colors[row[Math.min(x,15-x)]];if(c)b.writeUInt32BE(c*256+255,65*(y+Math.floor((16-rows.length)/2))+x*4+1)}})
function chunk(n,d){let r=Buffer.alloc(d.length+12);r.writeUInt32BE(d.length);r.write(n,4);d.copy(r,8);r.writeUInt32BE(z.crc32(r.subarray(4,-4)),r.length-4);return r}

save(a+'textures/item/'+id+'.png',Buffer.concat([Buffer.from('89504e470d0a1a0a','hex'),chunk('IHDR',hdr),chunk('IDAT',z.deflateSync(b)),chunk('IEND',Buffer.alloc(0))]))
 save('data/afterfall/advancement/recipes/clothing/'+id+'.json',{parent:'minecraft:recipes/root',criteria:{wool:{trigger:'minecraft:inventory_changed',conditions:{items:[{items:'minecraft:'+wool+'_wool'}]}}},rewards:{recipes:['afterfall:'+id]}})
 guide.push('| '+[full,wool.replace('_',' '),cut,[1,3,6,10][weight],[5,4,3,2][weight]].join(' | ')+' |')
}
fs.writeFileSync('docs/HOODIES.md',guide.join('\n')+'\n\n## Crafting\n\nW is wool, S is string, L is leather and dots are empty squares. Read each pattern from top to bottom.\n\n| Cut | Top | Middle | Bottom |\n| --- | --- | --- | --- |\n| Sun | WSW | .W. | WSW |\n| Track | WWW | SLS | W.W |\n| Campus and Trail | WWW | SWS | WLW |\n| Sherpa | WWW | SLS | WLW |\n')
save(a+'lang/en_us.json',lang)

const layers=[["Graphite Sports Bra","Graphite Briefs","black","343440","49dacc"],["Lilac Bralette","Lilac Boyshorts","purple","875ca4","ffe1d6"],["Ocean Compression Top","Ocean Trunks","blue","254e78","9fe7ff"],["Merino Undershirt","Merino Boxers","red","922e43","ffdca2"]]
lang['afterfall.clothes.under_top']='Undergarment top'
lang['afterfall.clothes.under_bottom']='Undergarment bottoms'
for(const [top,bottom,wool,main,accent] of layers)for(const name of [top,bottom]){
 const id=name.toLowerCase().replaceAll(' ','_'),isTop=name===top
 const colors={p:parseInt(main,16),a:parseInt(accent,16),x:0x201d2c}
 const rows=isTop?['   xx   ','  xppx  ','  xppx  ','  xpppxx','  xppppp','  xppppp','  xppppp','  xaaaaa','  xxxxxx']:[' xxxxxxx',' xaaaaaa',' xpppppp',' xpppppp',' xpppppx',' xppppx ',' xxxxx  ']
 if(name.endsWith('Briefs'))rows.splice(4,3,'  xppppp','   xxppp','     xxx')
 if(name.endsWith('Undershirt')||name.endsWith('Top'))rows.splice(6,0,'  xppppp','  xppppp','  xppppp')
 const pattern=isTop?['S S','WWW','SSS']:['SSS','WWW','W W'], materials={S:'string',W:wool+'_wool'}
 lang['item.afterfall.'+id]=name
save(a+'models/item/'+id+'.json',{parent:'minecraft:item/generated',textures:{layer0:'afterfall:item/'+id}})
save('data/afterfall/recipe/'+id+'.json',{type:'minecraft:crafting_shaped',category:'equipment',pattern,key:Object.fromEntries(Object.entries(materials).map(([k,v])=>[k,{item:'minecraft:'+v}])),result:{id:'afterfall:'+id,count:1}})

 let b=Buffer.alloc(65*16),hdr=Buffer.alloc(13);hdr.writeUInt32BE(16);hdr.writeUInt32BE(16,4);hdr[8]=8;hdr[9]=6
rows.forEach((row,y)=>{for(let x=0;x<16;x++){let c=colors[row[Math.min(x,15-x)]];if(c)b.writeUInt32BE(c*256+255,65*(y+Math.floor((16-rows.length)/2))+x*4+1)}})
function chunk(n,d){let r=Buffer.alloc(d.length+12);r.writeUInt32BE(d.length);r.write(n,4);d.copy(r,8);r.writeUInt32BE(z.crc32(r.subarray(4,-4)),r.length-4);return r}

save(a+'textures/item/'+id+'.png',Buffer.concat([Buffer.from('89504e470d0a1a0a','hex'),chunk('IHDR',hdr),chunk('IDAT',z.deflateSync(b)),chunk('IEND',Buffer.alloc(0))]))
 save('data/afterfall/advancement/recipes/clothing/'+id+'.json',{parent:'minecraft:recipes/root',criteria:{wool:{trigger:'minecraft:inventory_changed',conditions:{items:[{items:'minecraft:'+wool+'_wool'}]}}},rewards:{recipes:['afterfall:'+id]}})
}
save(a+'lang/en_us.json',lang)
