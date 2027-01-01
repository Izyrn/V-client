# VYRANS

A fast Minecraft launcher: Fabric plus 12 performance mods, set up for you.

- **Launcher** (`src/`): JavaFX app. It has Play, Boost, Browser and Console tabs, Microsoft or offline sign-in, and downloads Mojang's own Java for each version.
- **In-game mod** (`mod/`, for 26.4 and 1.21.11): VYRAN title screen, HUD (FPS, CPS, keystrokes, coordinates), a Right Shift menu, toggle sprint, and the FPS benchmark.
- **Website** (`website/`): deployed to GitHub Pages by `.github/workflows/pages.yml`.

## Build

```sh
# launcher (JDK 21 + Maven)
mvn package            # target/VYRAN.jar
mvn javafx:run         # run it

# in-game mod, 26.4 + 1.21.11 (needs 26.4 launched once from VYRAN, for the game jar and Java 25)
./mod/build-mod.sh     # builds both and copies them into src/main/resources/com/vclient/

# portable Windows app for the website (VYRAN.exe + its own Java)
./package-release.sh   # writes website/VYRAN-Windows.zip
```

## Dropped mods and modpacks

Drop files anywhere on the Boost tab, or press **Choose files** there.

- **Mods (`.jar`, or a zip or folder of them)** go to `user-mods/<version>` for the version on the Play tab and run with the Boost mods. If the file is for another Minecraft version, VYRAN gets the right build from Modrinth, along with the mods it requires. Boost mods that clash with it are left out of that launch.
- **Modrinth packs (`.mrpack`, Fabric)** go to `packs/<name>` and bring their own Minecraft version. The Boost mods that do not clash with the pack run along with it; if the game does not start that way, the pack runs without them. Settings files you already have are kept.
- CurseForge, Forge, NeoForge and Quilt packs are refused with a message.

## FPS benchmark

Press **FPS test** in the launcher, or start the game with `-Dvyran.bench=60`. It opens a fixed-seed world, waits 15 s for chunks, turns the camera for 60 s, and writes `vyran-benchmark.txt` in the game folder.

GTX 970, 26.4, render distance 12, same world each run:

| | Average | Worst 5% |
|---|---|---|
| VYRAN Boost | 743 | 590 |
| Plain Fabric | 680 | 554 |

## Update path: keep this working

Old VYRN launchers check `website/update.json` and download `website/VSMPClientSetup.exe`. Both must keep being served from the Pages site until a VYRAN installer replaces them.
