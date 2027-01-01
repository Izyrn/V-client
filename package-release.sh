#!/usr/bin/env bash
# Packages VYRAN as a portable Windows app (VYRAN.exe + its own trimmed Java) and zips it into
# website/VYRAN-Windows.zip, which the site's Download buttons link to.
# Needs: JDK 21 with jpackage at $JAVA_HOME (default: ~/tools/zulu21*), Maven on PATH or in ~/tools.
# The game itself always runs on Mojang's Java runtime, downloaded by the launcher.
set -euo pipefail

REPO="$(cd "$(dirname "$0")" && pwd)"
JAVA_HOME="${JAVA_HOME:-$(ls -d "$HOME"/tools/zulu21* | head -1)}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$(ls -d "$HOME"/tools/apache-maven-*/bin 2>/dev/null | head -1):$PATH"
VERSION="$(grep -m1 -oE '<version>[0-9][^<]*' "$REPO/pom.xml" | cut -d'>' -f2)"
cd "$REPO"

mvn -q -o package -DskipTests
rm -rf target/release-input target/javafx-mods target/dist
mkdir -p target/release-input target/javafx-mods target/dist
for jar in target/app/*.jar; do
  case "$(basename "$jar")" in
    javafx-*-win.jar) cp "$jar" target/javafx-mods/ ;;
    javafx-*) ;;
    *) cp "$jar" target/release-input/ ;;
  esac
done

MODULES="java.base,java.desktop,java.logging,java.naming,java.net.http,java.instrument,java.management,jdk.management,jdk.unsupported,jdk.httpserver,jdk.crypto.mscapi,jdk.crypto.ec,jdk.zipfs,javafx.controls,javafx.media,javafx.web"
jpackage --type app-image --name VYRAN --app-version "$VERSION" --vendor VYRANS --description VYRANS --icon installer/vyran.ico \
  --input target/release-input --main-jar VYRAN.jar --main-class com.vclient.Vyran \
  --module-path "$(cygpath -m "$REPO/target/javafx-mods");$(cygpath -m "$JAVA_HOME/jmods")" \
  --add-modules "$MODULES" \
  --jlink-options "--strip-debug --no-man-pages --no-header-files" \
  --java-options "--add-modules=javafx.controls,javafx.media,javafx.web,jdk.httpserver" \
  --dest target/dist
[ -f target/dist/VYRAN/VYRAN.exe ] || { echo "jpackage did not produce VYRAN.exe" >&2; exit 1; }

rm -f website/VYRAN-Windows.zip
(cd target/dist && powershell -NoProfile -Command "Compress-Archive -Path VYRAN -DestinationPath '$(cygpath -w "$REPO/website/VYRAN-Windows.zip")' -CompressionLevel Optimal")
SIZE=$(stat -c %s website/VYRAN-Windows.zip)
echo "Built website/VYRAN-Windows.zip ($((SIZE / 1048576)) MB), VYRAN $VERSION"
[ "$SIZE" -lt 99000000 ] || { echo "Zip is over GitHub's 100 MB file limit" >&2; exit 1; }

# The installer the site's Download button links to (Inno Setup; installs per user, adds Start menu and desktop
# shortcuts and an uninstaller). The zip above stays: the self-updater downloads it.
ISCC="${ISCC:-$(ls "$HOME"/tools/InnoSetup/ISCC.exe 2>/dev/null | head -1)}"
[ -n "$ISCC" ] || { echo "Inno Setup not found (expected ~/tools/InnoSetup/ISCC.exe)" >&2; exit 1; }
rm -f website/VYRAN-Setup.exe
MSYS2_ARG_CONV_EXCL="*" "$ISCC" /Q "/DAppVersion=$VERSION" "$(cygpath -w "$REPO/installer/vyran.iss")"
SETUP_SIZE=$(stat -c %s website/VYRAN-Setup.exe)
echo "Built website/VYRAN-Setup.exe ($((SETUP_SIZE / 1048576)) MB)"
[ "$SETUP_SIZE" -lt 99000000 ] || { echo "Installer is over GitHub's 100 MB file limit" >&2; exit 1; }

# The self-update feed VYRAN 2.0.1+ reads on startup (old VYRN launchers read update.json, which this leaves alone).
# Release notes: NOTES="..." ./package-release.sh
SHA=$(sha256sum website/VYRAN-Windows.zip | cut -d' ' -f1)
NOTES_JSON=$(node -e 'process.stdout.write(JSON.stringify(process.argv[1]))' "${NOTES:-VYRANS $VERSION}")
cat > website/vyran-update.json <<JSON
{
  "version": "$VERSION",
  "url": "VYRAN-Windows.zip",
  "sha256": "$SHA",
  "size": $SIZE,
  "notes": $NOTES_JSON,
  "publishedAt": "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
}
JSON
echo "Wrote website/vyran-update.json for $VERSION"
