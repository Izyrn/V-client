package com.vclient;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** The FPS side of VYRAN: performance mods from Modrinth, JVM flags, game options and the GPU choice. */
final class Boost {
    record Mod(String slug, String label, String about) {}

    static final List<Mod> MODS = List.of(
            new Mod("sodium", "Sodium", "Rewrites the renderer. The single biggest FPS gain."),
            new Mod("lithium", "Lithium", "Faster game logic, physics and AI."),
            new Mod("ferrite-core", "FerriteCore", "Cuts memory use, fewer lag spikes."),
            new Mod("entityculling", "Entity Culling", "Skips drawing mobs and chests you can't see."),
            new Mod("immediatelyfast", "ImmediatelyFast", "Faster text, HUD and map drawing."),
            new Mod("modernfix", "ModernFix", "Faster startup and less memory."),
            new Mod("moreculling", "More Culling", "Skips hidden block faces, leaves and signs."),
            new Mod("ixeris", "Ixeris", "Moves window and input work off the render thread."),
            new Mod("c2me-fabric", "C2ME", "Loads and generates chunks on all CPU cores."),
            new Mod("asyncparticles", "AsyncParticles", "Updates particles in the background."),
            new Mod("krypton", "Krypton", "Lighter networking, fewer stutters on servers."),
            new Mod("dynamic-fps", "Dynamic FPS", "Drops FPS when the game is in the background."));

    private static final String MANIFEST = ".vyran-mods.txt";

    private Boost() {}

    static List<String> jvmFlags(int memoryGb) {
        return List.of("-Xms" + Math.min(2, memoryGb) + "G", "-Xmx" + memoryGb + "G",
                "-XX:+UnlockExperimentalVMOptions", "-XX:+UseG1GC", "-XX:G1NewSizePercent=20",
                "-XX:G1ReservePercent=20", "-XX:MaxGCPauseMillis=50", "-XX:G1HeapRegionSize=32M",
                "-XX:+DisableExplicitGC", "-XX:+AlwaysPreTouch", "-XX:+ParallelRefProcEnabled");
    }

    /** Installs the newest release of each chosen mod (and its required dependencies) for {@code game}. */
    static void installMods(Path modsDir, String game, List<String> slugs, Consumer<String> log)
            throws IOException, InterruptedException {
        Files.createDirectories(modsDir);
        Path manifest = modsDir.resolve(MANIFEST);
        Set<String> previous = new HashSet<>(Files.isRegularFile(manifest) ? Files.readAllLines(manifest) : List.of());
        Map<String, String> files = new LinkedHashMap<>(); // file name -> url
        Map<String, String> hashes = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>(slugs);
        queue.add("fabric-api"); // the VYRAN mod needs it, even with every Boost mod off
        while (!queue.isEmpty()) {
            String project = queue.poll();
            if (!seen.add(project)) continue;
            String url = "https://api.modrinth.com/v2/project/" + GameInstaller.encode(project) + "/version?loaders="
                    + GameInstaller.encode("[\"fabric\"]") + "&game_versions=" + GameInstaller.encode("[\"" + game + "\"]");
            JsonNode versions;
            try {
                versions = Http.getJson(url);
            } catch (Http.HttpError e) {
                log.accept("Boost: " + project + " not found, skipped");
                continue;
            }
            JsonNode pick = null;
            for (JsonNode v : versions) {
                if ("release".equals(v.path("version_type").asText())) { pick = v; break; }
                if (pick == null) pick = v;
            }
            if (pick == null) {
                log.accept("Boost: " + project + " has no build for " + game + " yet, skipped");
                continue;
            }
            JsonNode file = pick.path("files").path(0);
            for (JsonNode f : pick.path("files")) if (f.path("primary").asBoolean()) file = f;
            files.put(file.path("filename").asText(), file.path("url").asText());
            hashes.put(file.path("filename").asText(), file.path("hashes").path("sha1").asText(""));
            for (JsonNode dep : pick.path("dependencies")) {
                if ("required".equals(dep.path("dependency_type").asText()) && !dep.path("project_id").isNull()) {
                    queue.add(dep.path("project_id").asText());
                }
            }
        }
        for (String old : previous) {
            if (old.isBlank() || files.containsKey(old)) continue;
            try {
                Files.deleteIfExists(modsDir.resolve(old));
            } catch (IOException inUse) {
                log.accept("Boost: " + old + " is in use, will remove it next time");
            }
        }
        for (var e : files.entrySet()) {
            Http.download(e.getValue(), modsDir.resolve(e.getKey()), hashes.get(e.getKey()));
        }
        Files.write(manifest, new ArrayList<>(files.keySet()));
        log.accept("Boost: " + files.size() + " mods ready");
    }

    /**
     * Before per-version Boost folders, VYRAN put Boost mods straight into game/mods and listed them in
     * .vyran-mods.txt. Removes those (only ours, never the player's), skipping any a running game has open.
     */
    static void cleanOldSharedMods(Path modsDir) {
        Path manifest = modsDir.resolve(MANIFEST);
        if (!Files.isRegularFile(manifest)) return;
        boolean allGone = true;
        try {
            for (String name : Files.readAllLines(manifest)) {
                if (name.isBlank()) continue;
                try {
                    Files.deleteIfExists(modsDir.resolve(name));
                } catch (IOException inUse) {
                    allGone = false;
                }
            }
            Files.deleteIfExists(modsDir.resolve("vyran-mod.jar"));
        } catch (IOException e) {
            allGone = false;
        }
        if (allGone) {
            try {
                Files.deleteIfExists(manifest);
            } catch (IOException ignored) {
            }
        }
    }

    /** Uncapped FPS: V-Sync off and the frame limit at "unlimited". */
    static void firstRunOptions(Path gameDir, Settings settings) throws IOException {
        Files.createDirectories(gameDir);
        Path options = gameDir.resolve("options.txt");
        Map<String, String> values = new LinkedHashMap<>();
        if (Files.isRegularFile(options)) {
            for (String line : Files.readAllLines(options)) {
                int i = line.indexOf(':');
                if (i > 0) values.put(line.substring(0, i), line.substring(i + 1));
            }
        } else {
            values.put("renderDistance", "12");
            values.put("simulationDistance", "8");
            values.put("entityShadows", "false");
            values.put("graphicsMode", "0");
        }
        if (settings.uncapFps()) {
            values.put("enableVsync", "false");
            values.put("maxFps", "260");
        }
        List<String> lines = new ArrayList<>();
        values.forEach((k, v) -> lines.add(k + ":" + v));
        Files.write(options, lines);
    }

    /** Asks Windows to run Java on the dedicated GPU (laptops otherwise often use the slow built-in one). */
    static void preferDedicatedGpu(boolean on) {
        if (!System.getProperty("os.name").toLowerCase().contains("win")) return;
        String key = "Software\\Microsoft\\DirectX\\UserGpuPreferences";
        String javaw = Path.of(System.getProperty("java.home"), "bin", "javaw.exe").toString();
        try {
            var hkcu = com.sun.jna.platform.win32.WinReg.HKEY_CURRENT_USER;
            if (!com.sun.jna.platform.win32.Advapi32Util.registryKeyExists(hkcu, key)) {
                com.sun.jna.platform.win32.Advapi32Util.registryCreateKey(hkcu, key);
            }
            if (on) com.sun.jna.platform.win32.Advapi32Util.registrySetStringValue(hkcu, key, javaw, "GpuPreference=2;");
            else if (com.sun.jna.platform.win32.Advapi32Util.registryValueExists(hkcu, key, javaw)) {
                com.sun.jna.platform.win32.Advapi32Util.registryDeleteValue(hkcu, key, javaw);
            }
        } catch (RuntimeException ignored) {
            // not fatal: the game still runs, just on whatever GPU Windows picks
        }
    }
}
