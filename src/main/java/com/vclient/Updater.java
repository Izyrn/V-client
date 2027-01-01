package com.vclient;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.function.DoubleConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * VYRAN's self-updater. Reads vyran-update.json from the website (a separate file from the old launchers'
 * update.json), downloads the portable zip, checks its size and SHA-256, unpacks it, and hands over to a small
 * PowerShell script that waits for VYRAN to close, swaps the program folders (with a backup it restores on
 * failure) and starts the new VYRAN.exe. Settings, accounts and game files live in %APPDATA%\VYRAN and are
 * never touched.
 */
final class Updater {
    static final String FEED = System.getProperty("vyran.updateUrl",
            "https://izyrn.github.io/V-client/vyran-update.json");

    record Release(String version, URI download, String sha256, long size, String notes) {}

    private Updater() {}

    /** The newer release on the website, or null when VYRAN is up to date. */
    static Release check() throws IOException, InterruptedException {
        URI feed = URI.create(FEED);
        JsonNode n = Http.getJson(feed + "?t=" + System.currentTimeMillis());
        String version = n.path("version").asText("");
        if (version.isEmpty() || compare(version, Vyran.VERSION) <= 0) return null;
        URI download = feed.resolve(n.path("url").asText("VYRAN-Windows.zip"));
        // Only take downloads from the same site as the feed, over https (http only for a localhost test feed).
        boolean local = "127.0.0.1".equals(feed.getHost()) || "localhost".equals(feed.getHost());
        if (!download.getHost().equals(feed.getHost()) || !("https".equals(download.getScheme()) || local)) {
            throw new IOException("Update download is not on " + feed.getHost());
        }
        String sha = n.path("sha256").asText("");
        if (!sha.matches("[0-9a-fA-F]{64}")) throw new IOException("Update feed has no valid SHA-256");
        return new Release(version, download, sha.toLowerCase(), n.path("size").asLong(-1), n.path("notes").asText(""));
    }

    /** The folder holding VYRAN.exe when running as the packaged app; null when running from source. */
    static Path appDir() {
        String exe = System.getProperty("jpackage.app-path");
        if (exe == null || exe.isBlank()) return null;
        Path dir = Path.of(exe).toAbsolutePath().getParent();
        return Files.isDirectory(dir.resolve("app")) && Files.isDirectory(dir.resolve("runtime")) ? dir : null;
    }

    /**
     * Downloads, verifies and unpacks {@code release}, then starts the swap script. The caller must exit VYRAN
     * right after this returns; the script waits for this process to end.
     */
    static void install(Release release, DoubleConsumer progress) throws IOException, InterruptedException {
        Path app = appDir();
        if (app == null) throw new IOException("Updates install only in the downloaded VYRANS app, not when running from source.");
        Path work = Vyran.HOME.resolve("update");
        Path zip = work.resolve("VYRAN-" + release.version() + ".zip");
        Path staged = work.resolve("staged-" + release.version());
        Files.createDirectories(work);

        progress.accept(0.05);
        Http.download(release.download().toString(), zip, "");
        if (release.size() > 0 && Files.size(zip) != release.size()) {
            Files.deleteIfExists(zip);
            throw new IOException("Update download has the wrong size");
        }
        if (!release.sha256().equals(sha256(zip))) {
            Files.deleteIfExists(zip);
            throw new IOException("Update download failed its SHA-256 check");
        }
        progress.accept(0.6);

        deleteTree(staged);
        unzip(zip, staged);
        Path newApp = staged.resolve("VYRAN");
        if (!Files.isRegularFile(newApp.resolve("VYRAN.exe")) || !Files.isDirectory(newApp.resolve("app"))
                || !Files.isDirectory(newApp.resolve("runtime"))) {
            throw new IOException("Update zip does not contain a VYRANS app");
        }
        progress.accept(0.9);

        Path script = work.resolve("apply-update.ps1");
        Files.writeString(script, SCRIPT, StandardCharsets.UTF_8);
        new ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden",
                "-File", script.toString(),
                "-WaitPid", Long.toString(ProcessHandle.current().pid()),
                "-Source", newApp.toString(), "-Target", app.toString(),
                "-Log", work.resolve("update.log").toString())
                .redirectErrorStream(true).redirectOutput(work.resolve("apply-update.out").toFile()).start();
        progress.accept(1.0);
    }

    /** Compares dotted versions numerically ("2.0.10" > "2.0.9"); anything non-numeric (like "dev") counts as 0. */
    static int compare(String a, String b) {
        String[] x = a.split("[.-]"), y = b.split("[.-]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int c = Integer.compare(num(x, i), num(y, i));
            if (c != 0) return c;
        }
        return 0;
    }

    private static int num(String[] parts, int i) {
        try {
            return i < parts.length ? Integer.parseInt(parts[i]) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            for (int r; (r = in.read(buf)) > 0; ) d.update(buf, 0, r);
            return HexFormat.of().formatHex(d.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void unzip(Path zip, Path dest) throws IOException {
        Path root = dest.toAbsolutePath().normalize();
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                // Compress-Archive writes Windows separators, so a folder entry can end in a backslash.
                String name = e.getName().replace('\\', '/');
                Path out = root.resolve(name).normalize();
                if (!out.startsWith(root)) throw new IOException("Unsafe path in update zip: " + e.getName());
                if (name.endsWith("/")) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        try (var walk = Files.walk(dir)) {
            for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        }
    }

    /**
     * Waits for VYRAN to exit, then replaces app\, runtime\ and VYRAN.exe in the install folder. Only those
     * program files are touched, so anything else the player keeps in that folder stays. The old folders are
     * kept as *.old until the copy succeeds and are put back if it fails. Finally starts VYRAN again.
     */
    private static final String SCRIPT = String.join("\r\n", List.of(
            "param([int]$WaitPid, [string]$Source, [string]$Target, [string]$Log)",
            "function Write-Log($m) { Add-Content -LiteralPath $Log -Value (\"{0:u} {1}\" -f (Get-Date), $m) }",
            "Write-Log \"Update: waiting for VYRAN ($WaitPid) to close\"",
            "try { Wait-Process -Id $WaitPid -Timeout 60 -ErrorAction Stop } catch { }",
            "Start-Sleep -Milliseconds 800",
            "$parts = @('app', 'runtime')",
            "$ok = $true",
            "try {",
            "  foreach ($p in $parts) {",
            "    $old = Join-Path $Target \"$p.old\"",
            "    if (Test-Path -LiteralPath $old) { Remove-Item -LiteralPath $old -Recurse -Force }",
            "    if (Test-Path -LiteralPath (Join-Path $Target $p)) { Rename-Item -LiteralPath (Join-Path $Target $p) -NewName \"$p.old\" -ErrorAction Stop }",
            "  }",
            "  Copy-Item -LiteralPath (Join-Path $Target 'VYRAN.exe') -Destination (Join-Path $Target 'VYRAN.exe.old') -Force",
            "  foreach ($p in $parts) { Copy-Item -LiteralPath (Join-Path $Source $p) -Destination (Join-Path $Target $p) -Recurse -Force -ErrorAction Stop }",
            "  Copy-Item -LiteralPath (Join-Path $Source 'VYRAN.exe') -Destination (Join-Path $Target 'VYRAN.exe') -Force -ErrorAction Stop",
            "  Write-Log 'Update: files replaced'",
            "} catch {",
            "  $ok = $false",
            "  Write-Log \"Update failed: $($_.Exception.Message); restoring the previous version\"",
            "  foreach ($p in $parts) {",
            "    $cur = Join-Path $Target $p; $old = Join-Path $Target \"$p.old\"",
            "    if (Test-Path -LiteralPath $old) { if (Test-Path -LiteralPath $cur) { Remove-Item -LiteralPath $cur -Recurse -Force }; Rename-Item -LiteralPath $old -NewName $p }",
            "  }",
            "  if (Test-Path -LiteralPath (Join-Path $Target 'VYRAN.exe.old')) { Copy-Item -LiteralPath (Join-Path $Target 'VYRAN.exe.old') -Destination (Join-Path $Target 'VYRAN.exe') -Force }",
            "}",
            "if ($ok) {",
            "  foreach ($p in $parts) { $old = Join-Path $Target \"$p.old\"; if (Test-Path -LiteralPath $old) { Remove-Item -LiteralPath $old -Recurse -Force -ErrorAction SilentlyContinue } }",
            "  Remove-Item -LiteralPath (Join-Path $Target 'VYRAN.exe.old') -Force -ErrorAction SilentlyContinue",
            "  Remove-Item -LiteralPath (Split-Path -Parent $Source) -Recurse -Force -ErrorAction SilentlyContinue",
            "  Get-ChildItem -LiteralPath (Split-Path -Parent (Split-Path -Parent $Source)) -Filter 'VYRAN-*.zip' | Remove-Item -Force -ErrorAction SilentlyContinue",
            "}",
            "Write-Log 'Update: starting VYRAN'",
            "Start-Process -FilePath (Join-Path $Target 'VYRAN.exe') -WorkingDirectory $Target",
            ""));
}
