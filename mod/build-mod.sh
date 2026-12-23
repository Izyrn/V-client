#!/usr/bin/env bash
# Builds the VYRAN in-game mod and puts it in the launcher's resources.
# 26.x Minecraft ships unobfuscated, so plain javac against the game jar is enough (no Gradle, no mappings).
# Needs: VYRAN has launched the target version once (so %APPDATA%/VYRAN holds the game jar, libraries,
# Fabric API and the Java 25 runtime).
#
# Usage: ./mod/build-mod.sh [game-version]   (default 26.4)
set -euo pipefail

MC="${1:-26.4}"
MOD_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO="$(dirname "$MOD_DIR")"
G="$(cygpath -u "${APPDATA}")/VYRAN"
JAVA_BIN="$G/runtimes/java-runtime-epsilon/bin"
WORK="$MOD_DIR/build"

[ -f "$G/versions/$MC/$MC.jar" ] || { echo "Launch $MC from VYRAN once first ($G/versions/$MC missing)" >&2; exit 1; }
rm -rf "$WORK"; mkdir -p "$WORK/classes" "$WORK/fapi"

# Fabric API: VYRAN's per-version Boost folder, else download the newest build for $MC from Modrinth.
FAPI="$(ls "$G/boost-mods/$MC"/fabric-api-*.jar 2>/dev/null | head -1 || true)"
if [ -z "$FAPI" ]; then
  URL="$(curl -sSf -A "VYRAN-build/1.0" "https://api.modrinth.com/v2/project/fabric-api/version?loaders=%5B%22fabric%22%5D&game_versions=%5B%22$MC%22%5D" \
    | grep -o '"url":"https://cdn.modrinth.com[^"]*\.jar"' | head -1 | cut -d'"' -f4)"
  [ -n "$URL" ] || { echo "No Fabric API build for $MC on Modrinth" >&2; exit 1; }
  FAPI="$WORK/fabric-api.jar"
  curl -sSfL -o "$FAPI" "$URL"
fi
unzip -q -o -j "$FAPI" 'META-INF/jars/*' -d "$WORK/fapi"

CP="$(cygpath -m "$G/versions/$MC/$MC.jar")"
while IFS= read -r j; do CP="$CP;$(cygpath -m "$j")"; done < <(find "$G/libraries" "$WORK/fapi" -name '*.jar')

"$JAVA_BIN/javac" -proc:none -d "$WORK/classes" -cp "$CP" $(find "$MOD_DIR/src/main/java" -name '*.java')
cp -r "$MOD_DIR/src/main/resources/." "$WORK/classes/"
(cd "$WORK/classes" && "$JAVA_BIN/jar" cf "$WORK/vyran-mod.jar" .)
cp "$WORK/vyran-mod.jar" "$REPO/src/main/resources/com/vclient/vyran-mod.jar"
echo "Built $WORK/vyran-mod.jar for Minecraft $MC and staged it in the launcher."

# 1.21.11 build: generated from the same sources by port-1.21.11.js, compiled and remapped with Fabric Loom.
# Loom runs on Java 25 (VYRAN's java-runtime-epsilon); Gradle 9.8.1 from the local wrapper cache.
GRADLE="$(ls "$HOME"/.gradle/wrapper/dists/gradle-9.8.1-bin/*/gradle-9.8.1/bin/gradle 2>/dev/null | head -1 || true)"
if [ -n "$GRADLE" ]; then
  node "$MOD_DIR/port-1.21.11.js"
  JDK21="${JDK21:-$(ls -d "$HOME"/tools/zulu21* 2>/dev/null | head -1)}"
  (cd "$MOD_DIR/v1_21_11" && JAVA_HOME="$G/runtimes/java-runtime-epsilon" "$GRADLE" --no-daemon -q build \
      -Porg.gradle.java.installations.paths="$(cygpath -m "$JDK21")")
  cp "$MOD_DIR/v1_21_11/build/libs/vyran-mod-1.21.11-1.0.0.jar" "$REPO/src/main/resources/com/vclient/vyran-mod-1.21.11.jar"
  echo "Built the 1.21.11 mod and staged it in the launcher."
else
  echo "Gradle 9.8.1 not found in ~/.gradle; skipped the 1.21.11 build." >&2
fi
