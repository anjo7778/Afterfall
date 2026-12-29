"""Standalone policy examples. All ZIP members are invented, non-executable byte strings."""
import hashlib
import io
import re
import unittest
import warnings
import zipfile


# The inputs and expected filenames are separate so omissions in construction are visible.
UNITS = {
    "Brush": ("Brush", "Brush$Tip"),
    "Canvas": ("Canvas",),
    "Swatch": ("Swatch", "Swatch$Hue"),
}
SOURCES = {k: ("example " + k + "\n").encode() for k in UNITS}
PINS = {k: hashlib.sha256(v).digest() for k, v in SOURCES.items()}
PRIMARY = {"toy/Base.class": b"base", "note.txt": b"keep"}
SIDE = {"addon/Base.class": b"other"}
PAINT = {"toy/" + k + ".class": k.encode() for k in
         ("Brush", "Brush$Tip", "Canvas", "Swatch", "Swatch$Hue")}
OTHER = {"toy/Chime.class": b"chime"}
FAMILY = re.compile(r"(?:META-INF/versions/[^/]+/)?toy/(Brush|Canvas|Swatch|Chime)(?:\$.*)?\.class")


def pack(entries):
    stream = io.BytesIO()
    with zipfile.ZipFile(stream, "w", compression=zipfile.ZIP_STORED) as z:
        for key, data in entries:
            z.writestr(key, data)
    return stream.getvalue()


def inspect_members(blob, allowed):
    with zipfile.ZipFile(io.BytesIO(blob)) as z:
        if len(z.namelist()) != len(set(z.namelist())) or z.testzip() is not None:
            raise ValueError("invalid archive")
        selected = {}
        for key in z.namelist():
            if FAMILY.fullmatch(key.replace(chr(92), "/").lstrip("/")):
                selected[key] = z.read(key)
        if selected != allowed:
            raise ValueError("wrong optional members")
        return {name: z.read(name) for name in z.namelist()}


def select(flag=None, alternate=False, sources=SOURCES):
    if flag not in (None, "0", "1") or (flag == "1" and alternate):
        raise ValueError("invalid selection")
    if flag != "1":
        return dict(OTHER) if alternate else {}
    result = {}
    for unit, names in UNITS.items():
        raw = sources.get(unit)
        if raw is None or hashlib.sha256(raw.replace(b"\r\n", b"\n")).digest() != PINS[unit]:
            raise ValueError("source mismatch")
        for name in names:
            result[f"toy/{name}.class"] = name.encode()
    return result


def emit(base, companion, selection):
    main = inspect_members(base, {})
    side = inspect_members(companion, {})
    return pack((main | selection).items()), pack(side.items())


class ArchiveProfiles(unittest.TestCase):
    def test_profiles_and_unchanged_companion(self):
        for flag, alternate, expected in ((None, False, {}), ("0", False, {}),
                                          ("1", False, PAINT), (None, True, OTHER)):
            with self.subTest(flag=flag, alternate=alternate):
                main, side = emit(pack(PRIMARY.items()), pack(SIDE.items()), select(flag, alternate))
                self.assertEqual(inspect_members(main, expected), PRIMARY | expected)
                self.assertEqual(inspect_members(side, {}), SIDE)

    def test_ambiguous_or_invalid_choice(self):
        for args in (("1", True), ("true", False), ("", False), ("2", False)):
            with self.subTest(args=args), self.assertRaisesRegex(ValueError, "invalid selection"):
                select(*args)

    def test_fixed_input_set(self):
        inputs = {k: v.replace(b"\n", b"\r\n") for k, v in SOURCES.items()}
        inputs["Extra"] = b"unused"
        self.assertEqual(select("1", sources=inputs), PAINT)
        for unit in UNITS:
            for value in (None, b"edited"):
                with self.subTest(unit=unit, value=value), self.assertRaisesRegex(ValueError, "source mismatch"):
                    select("1", sources=inputs | {unit: value})
        self.assertEqual(select(sources={}), {})

    def test_contamination_in_either_input(self):
        for base, side in ((PRIMARY | PAINT, SIDE), (PRIMARY, SIDE | PAINT)):
            with self.assertRaisesRegex(ValueError, "wrong optional"):
                emit(pack(base.items()), pack(side.items()), select("1"))

    def test_each_required_member_missing_or_changed(self):
        for key in PAINT:
            missing = dict(PAINT)
            del missing[key]
            for bad in (missing, PAINT | {key: b"wrong"}):
                with self.subTest(key=key), self.assertRaisesRegex(ValueError, "wrong optional"):
                    inspect_members(pack((PRIMARY | bad).items()), PAINT)

    def test_ordinary_companion_and_alternate_exclusions(self):
        for base in (PRIMARY, SIDE, PRIMARY | OTHER):
            allowed = OTHER if "toy/Chime.class" in base else {}
            for key in PAINT:
                with self.subTest(key=key), self.assertRaisesRegex(ValueError, "wrong optional"):
                    inspect_members(pack((base | {key: b"leak"}).items()), allowed)

    def test_unexpected_family_variants(self):
        for extra in ("toy/Brush$Extra.class", "META-INF/versions/21/toy/Canvas.class",
                      "/toy/Brush.class", r"toy\Swatch.class", "toy/Chime$Extra.class"):
            with self.subTest(extra=extra), self.assertRaisesRegex(ValueError, "wrong optional"):
                inspect_members(pack((PRIMARY | PAINT | {extra: b"extra"}).items()), PAINT)

    def test_duplicate_and_bad_crc(self):
        with warnings.catch_warnings():
            warnings.simplefilter("ignore", UserWarning)
            repeated = pack([*PRIMARY.items(), *PAINT.items(), *PAINT.items()])
        corrupt = pack(PRIMARY.items()).replace(b"keep", b"lost", 1)
        for blob, expected in ((repeated, PAINT), (corrupt, {})):
            with self.assertRaisesRegex(ValueError, "invalid archive"):
                inspect_members(blob, expected)


if __name__ == "__main__":
    unittest.main(verbosity=2)
