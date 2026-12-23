# VYRAN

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

## FPS benchmark

Press **FPS test** in the launcher, or start the game with `-Dvyran.bench=60`. It opens a fixed-seed world, waits 15 s for chunks, turns the camera for 60 s, and writes `vyran-benchmark.txt` in the game folder.

GTX 970, 26.4, render distance 12, same world each run:

| | Average | Worst 5% |
|---|---|---|
| VYRAN Boost | 743 | 590 |
| Plain Fabric | 680 | 554 |

## Update path: keep this working

Old VYRN launchers check `website/update.json` and download `website/VSMPClientSetup.exe`. Both must keep being served from the Pages site until a VYRAN installer replaces them.
