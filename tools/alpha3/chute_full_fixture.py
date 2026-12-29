"""Derive the fixture of the chute trial with the whole ZCT mod list from the frozen ChutePackCheck.java. Starts no game.

On a first run ZCT shows its graphics profile screen instead of the title screen. The frozen fixture ran with Create alone and
waits for the title screen only. The copy also starts from exactly that screen, as GunCityCheck does. It clicks nothing, calls
nothing in ZCT and chooses no profile. It also logs the first screen, and names the screen if the time limit is reached.
Every step after the start, all limits and all records stay the same.
"""
import candidate_jar
import chute_pack_jar
from reopen_check import PROFILE_SCREEN

NAME = "dev/afterfall/ChutePackCheck.java"
DERIVED = "build/alpha3-chute-full-fixture/java"
REPLACED = (
    ("        if (stage == Stage.TITLE && client.screen instanceof TitleScreen) {\n",
     "        if (stage == Stage.TITLE && (client.screen instanceof TitleScreen || screenName(client).equals(PROFILE_SCREEN))) {\n"
     '            LogUtils.getLogger().info("AF_CHUTE_PACK start screen={} distance={}", screenName(client),\n'
     "                    client.options.renderDistance().get());\n"),
    ('"timed out at " + stage);', '"timed out at " + stage + " on screen " + screenName(client));'),
    ("    private static void require(boolean result, String check) {\n",
     f'    private static final String PROFILE_SCREEN = "{PROFILE_SCREEN}";\n\n'
     "    private static String screenName(Minecraft client) {\n"
     '        return client.screen == null ? "none" : client.screen.getClass().getName();\n'
     "    }\n\n"
     "    private static void require(boolean result, String check) {\n"),
)


def derive(source):
    for old, new in REPLACED:
        if source.count(old) != 1:
            raise ValueError(f"The frozen fixture no longer has exactly once: {old.strip()}")
        source = source.replace(old, new)
    return source


def main():
    text = derive((candidate_jar.REPO / chute_pack_jar.CHECK / NAME).read_text(encoding="utf8"))
    target = candidate_jar.REPO / DERIVED / NAME
    target.parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
    target.write_text(text, encoding="utf8")
    print(f"Wrote {DERIVED}/{NAME}, {len(REPLACED)} places changed")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
