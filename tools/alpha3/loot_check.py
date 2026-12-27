"""Check mods and data packs for loot references that cannot resolve. Reads files only, runs nothing.

FAIL means a table would not load, or a container points to a table that nothing provides. Minecraft
rolls an unavailable table as empty and clears it, so opening such a container empties it for good.
REVIEW means something may give less loot or could not be decided from the files.
NAME means an item or gun exists but no English name was found. It does not affect the loot.
OFF means optional loot for a mod that is not installed. Expected, unless that mod was meant to be there.
Data packs are applied in game order. Each override is compared with the table it hides, so changes
in a later mod version show up. Vanilla ids are not checked. A clean result does not replace opening
containers in a game.
"""
import argparse
from collections import Counter
import gzip
import io
import json
from pathlib import Path
import re
import tomllib
import zipfile

from save_check import differences

DATA_FORMAT = 48  # Minecraft 1.21.1
TABLE = re.compile(r"data/([^/]+)/loot_table/(.+)\.json")
OLD_TABLE = re.compile(r"data/([^/]+)/loot_tables/(.+)\.json")
MODIFIER = re.compile(r"data/([^/]+)/loot_modifiers/(.+)\.json")
GUN_ID = re.compile(r"\b(GunId|AmmoId|AttachmentId)\W+([a-z0-9_.-]+):([a-z0-9_./-]+)")
GUN_FOLDER = {"GunId": "guns", "AmmoId": "ammo", "AttachmentId": "attachments"}
GUN_INDEX = re.compile(r"(?:.*/)?([^/]+)/index/(guns|ammo|attachments)/(.+)\.json")
COMMENT = re.compile(r'("(?:\\.|[^"\\])*")|//[^\n]*|/\*.*?\*/', re.DOTALL)
BUILT_IN = {"minecraft", "neoforge", "c"}


def full(name):
    return name if ":" in name else "minecraft:" + name


def parse_json(data):
    try:
        return json.loads(data.decode("utf-8-sig"))
    except ValueError:
        return None


def parse_commented(data):
    """Read JSON that may contain comments, as gun pack files can."""
    return json.loads(COMMENT.sub(lambda match: match[1] or "", data.decode("utf-8-sig")))


def entries(path):
    """Return the files in a folder or zip by relative path."""
    if path.is_dir():
        return {f.relative_to(path).as_posix(): f.read_bytes() for f in sorted(path.rglob("*")) if f.is_file()}
    with zipfile.ZipFile(path) as archive:
        return {name: archive.read(name) for name in archive.namelist() if not name.endswith("/")}


def template_tables(data):
    """Read LootTable strings from a structure file without a full NBT parse."""
    if data[:2] == b"\x1f\x8b":
        data = gzip.decompress(data)
    marker, found, at = b"\x08\x00\x09LootTable", Counter(), 0
    while (at := data.find(marker, at)) >= 0:
        at += len(marker)
        size = int.from_bytes(data[at:at + 2], "big")
        found[full(data[at + 2:at + 2 + size].decode("utf8"))] += 1
    return found


class Files:
    """Loot files from the mods, or from one data pack."""

    def __init__(self, label="mods"):
        self.label = label
        self.mods, self.versions, self.depends = {}, {}, []
        self.tables, self.modifiers, self.old = {}, {}, set()  # Each table lists its different copies.
        self.names, self.lang, self.placed = set(), set(), Counter()
        self.guns = {}  # Name key of each gun pack definition by folder and id.
        self.filters, self.below, self.above, self.fresh = [], [], [], {}
        self.jars, self.order, self.shown = {}, [], set()  # Mod ids, declared order and separate packs by JAR.
        self.fixes = {}  # Tables with an unloadable copy, and the JAR or pack expected to win.
        self.problems = []

    def add(self, label, data):
        with zipfile.ZipFile(io.BytesIO(data)) as jar:
            for name in jar.namelist():
                if name.startswith("META-INF/jarjar/") and name.endswith(".jar"):
                    self.add(f"{label}!{name.rsplit('/', 1)[-1]}", jar.read(name))
                elif not name.endswith("/"):
                    self.accept(label, name, jar.read(name))
            meta = parse_json(jar.read("pack.mcmeta")) if "pack.mcmeta" in jar.namelist() else None
        if isinstance(meta, dict) and any("overlays" in key or key == "filter" for key in meta):
            self.problems.append(f"REVIEW {label} has a pack filter or overlays, which are not applied for mod JARs")
        if label not in self.jars and any(label == copy[0] for copies in self.tables.values() for copy in copies):
            self.problems.append(f"REVIEW {label} has loot tables but no readable neoforge.mods.toml, so it may not load")

    def accept(self, label, name, data):
        self.names.add(name)
        try:
            self.read(label, name, data)
        except (ValueError, OSError, EOFError) as problem:
            self.problems.append(f"REVIEW cannot read {name} in {label}: {problem}")

    def read(self, label, name, data):
        if name == "META-INF/neoforge.mods.toml":
            info = tomllib.loads(data.decode("utf-8-sig"))
            for mod in info.get("mods", []):
                self.mods[mod["modId"]] = str(mod.get("version", "?"))
                self.versions.setdefault(mod["modId"], set()).add(self.mods[mod["modId"]])
            ids = self.jars[label] = [mod["modId"] for mod in info.get("mods", [])]
            if info.get("showAsDataPack"):
                self.shown.add(label)
            for owner, entries in info.get("dependencies", {}).items():
                if owner not in ids:
                    self.problems.append(f"REVIEW {label} declares dependencies for {owner}, which is not a mod in "
                                         "that JAR, so they are ignored")
                    continue
                self.depends += [(owner, entry) for entry in entries]
                self.order += [(label, entry["modId"], str(entry.get("ordering", "NONE")).upper()) for entry in entries]
        elif self.read_gun_file(name, data):
            pass
        elif name.endswith(".zip"):  # A gun pack bundled in a mod.
            with zipfile.ZipFile(io.BytesIO(data)) as archive:
                for inner in archive.namelist():
                    self.read_gun_file(inner, archive.read(inner))
        elif name.endswith(".nbt") and name.startswith("data/"):
            self.placed += template_tables(data)
        elif match := TABLE.fullmatch(name):
            # Invalid JSON is kept as None. The game does not fall back to a lower copy.
            self.tables.setdefault(":".join(match.groups()), []).append((label, parse_json(data)))
        elif match := MODIFIER.fullmatch(name):
            if match[2] != "global_loot_modifiers":
                self.modifiers[":".join(match.groups())] = json.loads(data.decode("utf-8-sig"))
        elif match := OLD_TABLE.fullmatch(name):
            self.old.add(":".join(match.groups()))

    def read_gun_file(self, name, data):
        """Read English names and gun pack definitions. Return whether the file was one of them."""
        if name.endswith("/lang/en_us.json"):
            self.lang.update(parse_commented(data))
        elif match := GUN_INDEX.fullmatch(name):
            space, folder, path = match.groups()
            self.guns[folder, f"{space}:{path}"] = None  # Defined, even if the next line cannot read it.
            self.guns[folder, f"{space}:{path}"] = parse_commented(data).get("name")
        else:
            return False
        return True

    def add_gun_packs(self, folder):
        for path in sorted(folder.iterdir()):
            if path.is_dir() or path.suffix == ".zip":
                for name, data in entries(path).items():
                    try:
                        self.read_gun_file(name, data)
                    except ValueError as problem:
                        self.problems.append(f"REVIEW cannot read {name} in gun pack {path.name}: {problem}")


def read_pack(path):
    """Read a data pack folder or zip. Without a usable pack.mcmeta it is reported and left empty."""
    pack = Files(path.name)
    contents = entries(path)
    meta = parse_json(contents.get("pack.mcmeta", b""))
    if not isinstance(meta, dict) or "pack_format" not in meta.get("pack", {}):
        pack.problems.append(f"FAIL data pack {path.name} has no valid pack.mcmeta at its top level")
        return pack
    for name, data in contents.items():
        pack.accept(path.name, name, data)
    formats = meta["pack"].get("supported_formats", meta["pack"]["pack_format"])
    if isinstance(formats, dict):
        formats = [formats["min_inclusive"], formats["max_inclusive"]]
    low, high = formats if isinstance(formats, list) else (formats, formats)
    if not low <= DATA_FORMAT <= high:
        pack.problems.append(f"REVIEW data pack {path.name} is for format {formats}, 1.21.1 uses {DATA_FORMAT}")
    if meta.get("overlays"):
        pack.problems.append(f"REVIEW data pack {path.name} has overlay folders, which are not checked")
    for name in sorted(pack.old):
        pack.problems.append(f"FAIL data pack {path.name} has {name} in loot_tables, 1.21.1 only reads loot_table")
    for block in meta.get("filter", {}).get("block", []):
        try:
            pack.filters.append((block, re.compile(block.get("namespace", "")), re.compile(block.get("path", ""))))
        except re.error as problem:
            pack.problems.append(f"REVIEW data pack {path.name} has a filter this tool cannot read: {problem}")
    return pack


def world_packs(files, world):
    """Load the enabled file packs of a stopped save. Those listed before mod_data lose to mods."""
    import nbtlib

    listed = [str(p) for p in nbtlib.load(world / "level.dat")["Data"]["DataPacks"]["Enabled"]]
    if "mod_data" not in listed:
        raise ValueError(f"No mod_data in the enabled packs {listed}")
    folder = world / "datapacks"
    for i, name in enumerate(listed):
        if not name.startswith("file/"):
            continue
        path = folder / name[5:]
        if path.exists():
            (files.above if i > listed.index("mod_data") else files.below).append(read_pack(path))
        else:
            files.problems.append(f"FAIL enabled data pack {name} is missing from the save")
    for path in sorted(folder.iterdir()) if folder.is_dir() else []:
        if f"file/{path.name}" not in listed:
            files.problems.append(f"REVIEW data pack {path.name} is in the save but not enabled")


def enabled(condition, mods):
    """Return True, False or None when a load condition cannot be decided here."""
    kind = full(condition.get("type", ""))
    if kind == "neoforge:mod_loaded":
        return condition["modid"] in mods
    if kind == "neoforge:not":
        value = enabled(condition["value"], mods)
        return None if value is None else not value
    if kind in ("neoforge:and", "neoforge:or"):
        values = [enabled(value, mods) for value in condition["values"]]
        decisive = kind == "neoforge:or"
        if decisive in values:
            return decisive
        return None if None in values else not decisive
    return None


def loads(data, mods):
    values = [enabled(c, mods) for c in data.get("neoforge:conditions", [])] if isinstance(data, dict) else []
    return False if False in values else None if None in values else True


def references(tag):
    """Yield loot tables, items and registered types used by a table or modifier."""
    if isinstance(tag, dict):
        kind = tag.get("type")
        for key in ("type", "function", "condition"):
            if isinstance(tag.get(key), str) and ":" in tag[key]:
                yield "type", tag[key]
        if isinstance(kind, str) and full(kind) == "minecraft:loot_table":
            if isinstance(tag.get("value"), str):
                yield "table", full(tag["value"])
            elif isinstance(tag.get("name"), str):
                yield "old", full(tag["name"])
        elif isinstance(kind, str) and full(kind) == "minecraft:item" and isinstance(tag.get("name"), str):
            yield "item", full(tag["name"])
        if isinstance(tag.get("table"), str):
            yield "table", full(tag["table"])
        for key, value in tag.items():
            if key != "neoforge:conditions":
                yield from references(value)
    elif isinstance(tag, list):
        for value in tag:
            yield from references(value)


def values_of(tag, keys, skip=()):
    """Yield the strings stored under any of the keys, at any depth, directly or in a list."""
    if isinstance(tag, dict):
        for key, value in tag.items():
            if key in skip:
                continue
            if key in keys:
                yield from (v for v in (value if isinstance(value, list) else [value]) if isinstance(v, str))
            yield from values_of(value, keys, skip)
    elif isinstance(tag, list):
        for value in tag:
            yield from values_of(value, keys, skip)


def dormant_tables(files, uses, roots):
    """Return tables that only switched-off modifiers lead to. Tables assigned in code are not visible."""
    dormant, queue = set(), [name for name in roots if name in uses]
    while queue:
        name = queue.pop()
        if name not in dormant:
            dormant.add(name)
            queue += [value for kind, value in uses[name] if kind == "table" and value in uses]
    while True:
        live = {value for name, found in uses.items() if name not in dormant
                for kind, value in found if kind == "table"} | files.placed.keys()
        if not dormant & live:
            return dormant
        dormant -= live


def trace(files, target, mods):
    """List every table that can lead to the target, through nested tables or loot modifiers."""
    parents = {}
    for name, copies in files.tables.items():
        if loads(copies[0][1], mods) is not False:
            for kind, value in references(copies[0][1]):
                if kind == "table":
                    parents.setdefault(value, set()).add(name)
    for data in files.modifiers.values():
        if loads(data, mods) is not False:
            changed = {full(value) for value in values_of(data, ("loot_table_id", "tables"))}
            for kind, value in references(data):
                if kind == "table":
                    parents.setdefault(value, set()).update(changed)
    found, queue = set(), [target]
    while queue:
        name = queue.pop()
        if name not in found:
            found.add(name)
            queue += parents.get(name, ())
    return sorted(found)


def available(name, mods):
    return full(name).split(":")[0] in mods | BUILT_IN


def fault(data, mods):
    """Explain why a table or modifier would not load, or return None."""
    if data is None:
        return "not valid JSON"
    for kind, value in references(data):
        if kind in ("item", "type") and not available(value, mods):
            return value
        if kind == "old":
            return f"old-format reference to {value}"
    return None


def compare_override(files, label, name, data, lower, mods):
    """Compare the winning copy of a table with the copy it hides, preferring one that cannot load."""
    problems = []
    source, original = next((c for c in lower if fault(c[1], mods)), lower[0])
    reason = fault(original, mods)
    print(f"{label} overrides {name} from {source}. Original: {reason or 'loads'}")
    if reason:
        files.fixes[name] = label
    elif loads(original, mods) is not False:
        problems.append(f"REVIEW {label} overrides {name}, but the original loads. Is it still needed?")
    if data is None or original is None:
        return problems
    extra = []
    for path, kind, old, new in differences(original, data):
        print(f"  {path} {kind}: {str(old)[:80]} to {str(new)[:80]}")
        if not (kind == "changed" and path.endswith(".name") and isinstance(old, str) and not available(old, mods)):
            extra.append(path)
    if extra:
        problems.append(f"REVIEW {label} changes more in {name} than its unavailable items: {extra[:5]}")
    return problems


def winner(files, copies):
    """Return the copy whose JAR is declared to load after every JAR with a different copy, or None.

    NeoForge adds mod packs in mod list order and the last one wins. A mod shown as its own data
    pack is ordered by the save instead, so its place cannot be decided from the JARs.
    """
    if any(label in files.shown for label, _ in copies):
        return None
    owner = {mod: label for label, ids in files.jars.items() for mod in ids}
    lower = {}
    for label, other, ordering in files.order:
        target = owner.get(other, label)
        if target != label and ordering in ("AFTER", "BEFORE"):
            high, low = (label, target) if ordering == "AFTER" else (target, label)
            lower.setdefault(high, set()).add(low)

    def under(label):
        seen, queue = set(), [label]
        while queue:
            for low in lower.get(queue.pop(), ()):
                if low not in seen:
                    seen.add(low)
                    queue.append(low)
        return seen

    for label, data in copies:
        others = [other for other, content in copies if content != data]
        if all(other in under(label) and label not in under(other) for other in others):
            return label, data
    return None


def settle(files, mods):
    """Reduce copies from several JARs to the winning one where the declared order decides it."""
    problems = []
    for name, copies in sorted(files.tables.items()):
        if all(data == copies[0][1] for _, data in copies):
            files.tables[name] = copies[:1]
        elif found := winner(files, copies):
            files.tables[name] = [found]
            problems += compare_override(files, *(found[0], name, found[1]),
                                         [c for c in copies if c[1] != found[1]], mods)
    return problems


def read_log(text):
    """Return whether the log covers a world load, and the tables that failed in it."""
    failed = set(re.findall(r"Couldn't parse element ResourceKey\[minecraft:root / minecraft:loot_table\]:(\S+)", text))
    failed |= {full(name) for name, folder in re.findall(r"Couldn't parse data file (\S+) from \S+?:(\w+)/", text)
               if folder == "loot_table"}
    return bool(re.search(r"Loaded \d+ recipes", text)), failed  # Loot is read before that line is written.


def check_log(files, text):
    """Use a log from the same mods. Only the winning copy is parsed, so its errors identify it."""
    loaded, failed = read_log(text)
    problems = [f"FAIL the log shows that table {name} did not load" for name in sorted(failed)]
    for name in sorted(set(re.findall(r"Could not decode GlobalLootModifier with json id (\S+)", text))):
        problems.append(f"FAIL the log shows that loot modifier {name} did not load")
    if not loaded:
        return problems + ["FAIL the log has no 'Loaded ... recipes' line, so it does not cover a world load"]
    for name, label in sorted(files.fixes.items()):
        absent = [mod for mod in files.jars.get(label, []) if f"({mod})" not in text]
        if absent:
            problems.append(f"REVIEW the log does not list {absent} from {label}. Is it from the same mods?")
        elif name not in failed:
            print(f"LOG CONFIRMS {name}: the unloadable copy was not used")
    return problems


def used_by(names):
    return f"used by {len(names)} loot files, first {sorted(names)[0]}"


def check_items(files, items, mods, log):
    """Separate items that may not exist from items that only lack an English name.

    One unknown item makes the game reject its whole table, so a table that loaded without an error
    proves that all its items exist. Without a log, an item model is taken as weaker evidence.
    """
    problems = []
    loaded, failed = read_log(log) if log else (False, set())
    for value, names in sorted(items.items()):
        space, path = value.split(":", 1)
        if {f"{group}.{space}.{path.replace('/', '.')}" for group in ("item", "block")} & files.lang:
            continue
        proven = loaded and f"({space})" in log and any(
            name in files.tables and name not in failed and len(files.tables[name]) == 1
            and loads(files.tables[name][0][1], mods) is True for name in names)
        if proven:
            problems.append(f"NAME item {value} loaded in the log but has no English name, {used_by(names)}")
        elif f"assets/{space}/models/item/{path}.json" in files.names:
            problems.append(f"NAME item {value} has a model but no English name, {used_by(names)}")
        else:
            problems.append(f"REVIEW item {value} may not exist, no English name or model found, {used_by(names)}")
    return problems


def check_guns(files, active, dormant=()):
    """Check gun, ammunition and attachment ids. The game does not validate them when loot loads."""
    problems, found, unread = [], {}, {}
    for name, data in active.items():
        for key, space, path in set(GUN_ID.findall(json.dumps(data).replace("\\", ""))):
            found.setdefault((GUN_FOLDER[key], f"{space}:{path}"), set()).add(name)
    known = {(folder, value.split(":")[0]) for folder, value in files.guns}
    unused = Counter()
    for (folder, value), names in sorted(found.items()):
        space = value.split(":")[0]
        if (folder, value) not in files.guns and names <= set(dormant):
            unused[folder, space] += 1
        elif (folder, space) not in known:
            unread.setdefault((folder, space), set()).add(value)
        elif (folder, value) not in files.guns:
            problems.append(f"REVIEW {folder} id {value} has no definition, {used_by(names)}")
        elif files.guns[folder, value] not in files.lang:
            problems.append(f"NAME {folder} id {value} is defined but has no English name, {used_by(names)}")
    for (folder, space), count in sorted(unused.items()):
        problems.append(f"OFF {count} undefined {folder} ids for {space} are only in tables that switched-off "
                        "modifiers lead to")
    for (folder, space), values in sorted(unread.items()):
        problems.append(f"REVIEW no {folder} definitions for {space} were found at all, so {len(values)} ids were not "
                        "checked. Its gun pack may be elsewhere, see --gunpacks")
    print(f"Gun pack definitions {len(files.guns)}, ids used in loot {len(found)}")
    return problems


def apply_pack(files, pack, mods):
    """Put a pack above everything loaded so far and compare its overrides with the originals."""
    problems, before = list(pack.problems), dict(files.tables)
    for block, space, path in pack.filters:
        removed = 0
        for store, folder in ((files.tables, "loot_table"), (files.modifiers, "loot_modifiers")):
            for name in list(store):
                namespace, rest = name.split(":", 1)
                if space.search(namespace) and path.search(f"{folder}/{rest}.json"):
                    del store[name]
                    removed += 1
        print(f"Pack {pack.label} filter removes {removed} loot files")
        if not removed:
            problems.append(f"REVIEW data pack {pack.label} filter {json.dumps(block)} matches no loot file")
    for name, copies in sorted(pack.tables.items()):
        data = copies[0][1]
        files.tables[name] = copies
        if name not in before:
            files.fresh[name] = pack.label
            continue
        problems += compare_override(files, pack.label, name, data, before[name], mods)
    files.modifiers.update(pack.modifiers)
    files.placed += pack.placed
    files.names |= pack.names
    files.old |= pack.old
    return problems


def number(text):
    parts = [int(p) for p in text.split(".") if p]
    while parts and not parts[-1]:
        parts.pop()
    return parts


def meets(version, spec):
    """Like in_range, but also accepts mod versions with a suffix, such as 1.8.1+neoforge.

    The leading numbers decide, unless they equal a limit. Then a +name suffix still meets a lower limit,
    because Maven sorts an unknown suffix after the plain version. Any other case could matter and returns None.
    """
    if spec.strip() in ("", "*"):
        return True
    lead = re.match(r"\d+(?:\.\d+)*", version)
    if lead and lead[0] != version:
        if number(lead[0]) in [number(limit) for limit in re.findall(r"\d[\d.]*", spec)]:
            lower = re.fullmatch(r"[\[(]([\d.]+),([\d.]*)[\])]", spec.replace(" ", ""))
            if (lower and number(lower[1]) == number(lead[0]) and number(lower[2]) != number(lead[0])
                    and re.match(r"\+(?!(?:alpha|beta|milestone|rc|cr|snapshot|a|b|m)(?![a-z]))[a-z]",
                                 version[lead.end():], re.IGNORECASE)):
                return True
            return None
        return in_range(lead[0], spec)
    return in_range(version, spec)


def in_range(version, spec):
    """Check a dotted numeric version against one Maven range. Return None if it is not that simple."""
    spec = spec.replace(" ", "")
    if not re.fullmatch(r"[\d.]+", version):
        return None
    if re.fullmatch(r"[\d.]+", spec):  # Without brackets it is a preferred version, not a limit.
        return True if number(version) >= number(spec) else None
    match = re.fullmatch(r"([\[(])([\d.]*)(,?)([\d.]*)([\])])", spec)
    if not match:
        return None
    left, low, comma, high, right = match.groups()
    value = number(version)
    if not comma:
        return value == number(low)
    return ((not low or value > number(low) or left == "[" and value == number(low))
            and (not high or value < number(high) or right == "]" and value == number(high)))


def check(files, neoforge, minecraft="1.21.1", log=None):
    mods = files.mods.keys() | {"minecraft", "neoforge"}
    problems = list(files.problems)
    for owner, need in files.depends:
        name, spec = need["modId"], str(need.get("versionRange", ""))
        kind = str(need.get("type", "required")).lower()
        if name not in mods:
            if kind == "required":
                problems.append(f"FAIL {owner} requires missing mod {name} {spec}")
            continue
        found = {"neoforge": {neoforge}, "minecraft": {minecraft}}.get(name) or files.versions[name]
        results = {meets(version, spec) for version in found}  # Several JARs can bundle the same library.
        result = True if True in results else None if None in results else False
        shown = " or ".join(sorted(found))
        if kind in ("incompatible", "discouraged"):
            if result is not False:
                word = "FAIL" if result and kind == "incompatible" else "REVIEW"
                problems.append(f"{word} {owner} is declared {kind} with {name} {spec}, candidate has {shown}")
        elif not result:
            word = "REVIEW cannot compare" if result is None else "FAIL"
            verb = "requires" if kind == "required" else "optionally uses"
            problems.append(f"{word} {owner} {verb} {name} {spec}, candidate has {shown}")

    problems += settle(files, mods)
    for pack in files.below:
        problems += pack.problems
        for name, copies in sorted(pack.tables.items()):
            if name in files.tables:
                problems.append(f"FAIL {pack.label} cannot override {name}, it is listed before mod_data")
            else:
                files.tables[name] = copies
    for pack in files.above:
        problems += apply_pack(files, pack, mods)

    active, uses, broken = {}, {}, {}
    for name, copies in files.tables.items():
        if len(copies) > 1:
            listed = ", ".join(f"{label} ({fault(data, mods) or 'loads'})" for label, data in copies)
            risky = any(fault(data, mods) for _, data in copies)
            problems.append(f"{'FAIL' if risky else 'REVIEW'} table {name} differs between JARs and their declared "
                            f"order does not decide which wins: {listed}")
        data = next((data for _, data in copies if not fault(data, mods)), copies[0][1])
        state = loads(data, mods)
        if state is None:
            problems.append(f"REVIEW table {name} has a load condition this tool cannot decide")
        if state is False:
            continue
        active[name] = data
        uses[name] = list(references(data))
        reason = fault(data, mods)
        if reason:
            broken[name] = reason
    for name, reason in sorted(broken.items()):
        problems.append(f"FAIL table {name} would not load: {reason}")

    def missing(table):
        return not table.startswith("minecraft:") and (table not in active or table in broken)

    for table, count in sorted(files.placed.items()):
        if missing(table):
            problems.append(f"FAIL {count} containers in structure files use unavailable table {table}")
    off, roots = {}, set()
    for name, data in sorted(files.modifiers.items()):
        if loads(data, mods) is False:
            absent = sorted(set(values_of(data["neoforge:conditions"], ("modid",))) - mods)
            off.setdefault(", ".join(absent), []).append(name)
            roots |= {full(value) for value in values_of(data, ("table", "value"), ("conditions", "neoforge:conditions"))}
            continue
        uses["modifier " + name] = list(references(data))
        reason = fault(data, mods)
        if reason:
            problems.append(f"FAIL loot modifier {name} would not load: {reason}")
    for absent, names in sorted(off.items()):
        if absent:
            problems.append(f"OFF {len(names)} loot modifiers need missing mod {absent}, first {names[0]}")
        else:
            problems.append(f"REVIEW {len(names)} loot modifiers are off although their mods are present: {names[:5]}")
    items = {}
    for name, found in sorted(uses.items()):
        for kind, value in sorted(set(found)):
            if kind == "table" and missing(value):
                note = ", present only in the old loot_tables folder" if value in files.old else ""
                problems.append(f"REVIEW {name} refers to unavailable table {value}{note}")
            elif kind == "item" and value.split(":")[0] in mods - BUILT_IN:
                items.setdefault(value, set()).add(name)
    problems += check_items(files, items, mods, log)
    wanted = {value for found in uses.values() for kind, value in found if kind == "table"} | files.placed.keys()
    for name, label in sorted(files.fresh.items()):
        if name in wanted:
            print(f"Pack {label} supplies missing table {name}")
        else:
            problems.append(f"REVIEW {label} table {name} overrides nothing and no reference to it was found. "
                            "Check the path, or whether the mod removed it")
    problems += check_guns(files, active, dormant_tables(files, uses, roots))
    print("Mods", dict(sorted(files.mods.items())))
    print(f"Tables {len(files.tables)}, active {len(active)}, structure containers {sum(files.placed.values())}")
    if not files.placed:
        problems.append("REVIEW no container tables found in structure files, so placed loot was not checked")
    return problems


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("mods", type=Path, help="Folder with the exact candidate JARs")
    parser.add_argument("--neoforge", required=True, help="Candidate loader version, such as 21.1.262")
    parser.add_argument("--require", action="append", default=[], metavar="MODID", help="Mod id that must be present")
    parser.add_argument("--forbid", action="append", default=[], metavar="MODID", help="Mod id that must be absent")
    parser.add_argument("--trace", action="append", default=[], metavar="TABLE",
                        help="Also list the tables that can lead to this one")
    source = parser.add_mutually_exclusive_group()
    source.add_argument("--pack", type=Path, action="append", default=[],
                        help="Data pack folder or zip above the mods. Repeat from lowest to highest")
    source.add_argument("--world", type=Path, help="Stopped copy of a save, to use its enabled packs in order")
    parser.add_argument("--log", type=Path, help="Log of a world load with exactly these mods and packs")
    parser.add_argument("--gunpacks", type=Path, help="Folder of extra TaCZ gun packs, as folders or zips")
    args = parser.parse_args(argv)
    jars = sorted(args.mods.glob("*.jar"))
    if not jars:
        raise ValueError(f"No JARs in {args.mods}")
    files = Files()
    for path in jars:
        files.add(path.name, path.read_bytes())
    files.above = [read_pack(path) for path in args.pack]
    if args.world:
        world_packs(files, args.world)
    problems = [f"FAIL expected mod {name} is not in the folder" for name in args.require if name not in files.mods]
    problems += [f"FAIL mod {name} should not be in the folder" for name in args.forbid if name in files.mods]
    if args.gunpacks:
        files.add_gun_packs(args.gunpacks)
    log = args.log.read_text(encoding="utf8", errors="replace") if args.log else None
    problems += check(files, args.neoforge, log=log)
    if log is not None:
        problems += check_log(files, log)
    counts = Counter(problem.split()[0] for problem in problems)
    for word in ("FAIL", "REVIEW", "NAME", "OFF"):
        for problem in problems:
            if problem.startswith(word):
                print(problem)
    for target in args.trace:
        for name in trace(files, full(target), files.mods.keys() | {"minecraft", "neoforge"}):
            print(f"TRACE {full(target)} from {name}, {files.placed[name]} containers in structure files")
    print(f"{counts['FAIL']} FAIL, {counts['REVIEW']} REVIEW, {counts['NAME']} NAME, {counts['OFF']} OFF")
    return int(counts["FAIL"] > 0)


if __name__ == "__main__":
    raise SystemExit(main())
