import struct,io,pathlib,json,sys
def read_num(fmt):return struct.unpack('>'+fmt,b.read(struct.calcsize('>'+fmt)))[0]
def string():return b.read(read_num('H')).decode()
def parse(t):
 if t==10:
  r={}
  while (k:=read_num('B')):
   key=string()
   r[key]=parse(k)
  return r
 if t==9:
  kind=read_num('B')
  return [parse(kind) for _ in range(read_num('i'))]
 if t==8:return string()
 if t in (7,11,12):return b.read(read_num('i')*{7:1,11:4,12:8}[t])
 return read_num({1:'b',2:'h',3:'i',4:'q',5:'f',6:'d'}[t])
import zlib
updates={}
def block(x,y,z):
 cx,cz=x>>4,z>>4
 region=p.parent.parent/'region'/f'r.{cx>>5}.{cz>>5}.mca'
 with region.open('rb') as f:
  f.seek(4*((cx&31)+32*(cz&31)))
  offset=int.from_bytes(f.read(3),'big')*4096
  f.seek(4096+4*((cx&31)+32*(cz&31)))
  stamp=int.from_bytes(f.read(4),"big")
  assert offset
  f.seek(offset)
  size=int.from_bytes(f.read(4),'big')
  assert f.read(1)==bytes([2])
  payload=zlib.decompress(f.read(size-1))
 global b
 b=io.BytesIO(payload)
 assert read_num('B')==10
 string()
 chunk=parse(10)
 assert (chunk["xPos"],chunk["zPos"])==(cx,cz)
 updates[str((cx,cz))]=(chunk.get("LastUpdate"),stamp)
 matches=[e for e in chunk['block_entities'] if (e['x'],e['y'],e['z'])==(x,y,z)]
 if len(matches)!=1:raise ValueError(f'{p} expected one battery at {x},{y},{z}, found {len(matches)}')
 return matches[0]

import re
if not __debug__:raise RuntimeError('assertions required')
root=pathlib.Path(sys.argv[1])
if sys.argv[2:] in (['--vault-cut'],['--vault-final']):
 final=sys.argv[2]=='--vault-final'
 p=root/('reopen' if final else 'server')/'world/data/unused'
 rows=[(312,73,8,0),(344,72,8,4093 if final else 0),(312,73,40,0 if final else 'member'),(344,72,40,4095)]
 if not final:rows.append((312,72,40,4095))
 for x,y,z,expected in rows:
  entry=block(x,y,z)
  assert entry['id']=='createaddition:modular_accumulator'
  actual=entry.get('EnergyContent',{}).get('energy','member')
  print('AF_VAULT disk',x,y,z,'FE',actual)
  assert actual==expected,(x,y,z,actual,expected)
 sys.exit(0)
one,two=[(root/k/'logs/latest.log').read_text(errors='replace') for k in ('server','reopen')]
def banks(folder,i):
 global p
 p=root/folder/'world/data/unused'
 x=271 if i<3 else 239
 z=(i%3-1)*16+8
 items=[block(q,-56,z) for q in (x,x+3)]
 assert all(b['id']=='createaddition:modular_accumulator' for b in items)
 return tuple(b['EnergyContent']['energy'] for b in items)
rows=[]
for i,n in enumerate([60,256,257]*2):
 def sample(phase):
  k=2 if phase=='reopen' else 1
  row,=re.findall(rf'AF_GRID pass={k} phase={phase} row={i} tick=\d+ grid=(\d+) sink=(\d+) dirty=(true|false)/(true|false)',two if k==2 else one)
  if phase=='beforeControl':assert row[2:]==('true','true')
  return tuple(map(int,row[:2]))
 transfer,=re.findall(rf"AF_GRID transfer row={i} quote=(\d+) paid=(\d+) accepted=(\d+)",one)
 assert tuple(map(int,transfer))==(n,n,n)
 expected=(5000-n,2000000)
 assert sample('checkpoint')==(5000,2000000-n)
 assert sample('beforeControl')==sample('live')==expected
 disk=banks('server',i)
 reopened=sample('reopen')
 probe,=re.findall(rf'AF_GRID probe row={i} drawn=(\d+) remaining=(\d+)',two)
 after=banks('reopen',i)
 rows.append(dict(row=i,accepted=int(transfer[2]),disk=disk,reopened=reopened,after=after,ok=disk==reopened==expected
     and tuple(map(int,probe))==(n,2000000-n) and after==(5000-n,2000000-n)))
assert len(updates)==12
print(json.dumps(rows))
if not all(r['ok'] for r in rows) or 'AF_GRID PASS 1' not in one or 'AF_GRID PASS 2' not in two:sys.exit(1)
