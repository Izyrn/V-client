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
            // ── Performance: rendering ──
            new Mod("sodium", "Sodium", "Rewrites the renderer. The single biggest FPS gain."),
            new Mod("sodium-extra", "Sodium Extra", "Extra settings and features for Sodium."),
            new Mod("sodium-shadowy-path-blocks", "Shadowy Path Blocks", "Fixes shadow artifacts on path blocks."),
            new Mod("scalablelux", "ScalableLux", "Better shadow rendering performance."),
            new Mod("faster-shadow-mapper", "Faster Shadow Mapper", "Speeds up shadow map generation."),
            new Mod("entityculling", "Entity Culling", "Skips drawing mobs and chests you can't see."),
            new Mod("immediatelyfast", "ImmediatelyFast", "Faster text, HUD and map drawing."),
            new Mod("moreculling", "More Culling", "Skips hidden block faces, leaves and signs."),
            // cull-fewer-leaves removed: incompatible with moreculling
            new Mod("obe", "Optimized Block Entities", "Optimises block entity rendering."),
            // ── Performance: engine ──
            new Mod("lithium", "Lithium", "Faster game logic, physics and AI."),
            new Mod("modernfix", "ModernFix", "Faster startup and less memory."),
            new Mod("ferrite-core", "FerriteCore", "Cuts memory use, fewer lag spikes."),
            new Mod("c2me-fabric", "C2ME", "Loads and generates chunks on all CPU cores."),
            new Mod("vmp-fabric", "Very Many Players", "Handles many players without lag."),
            new Mod("ixeris", "Ixeris", "Moves window and input work off the render thread."),
            new Mod("asyncparticles", "AsyncParticles", "Updates particles in the background."),
            new Mod("packed-packs", "Packed Packs", "Loads resource packs faster."),
            new Mod("asynclogger", "Async Logger", "Writes log files off the main thread."),
            // ── Performance: system ──
            new Mod("krypton", "Krypton", "Lighter networking, fewer stutters on servers."),
            new Mod("dynamic-fps", "Dynamic FPS", "Drops FPS when the game is in the background."),
            new Mod("windows-priority-boost", "Priority Boost", "Raises process priority for less stutter."),
            new Mod("slipstream", "Slipstream", "Faster network packet handling."),
            new Mod("fastserverpings", "Fast Server Pings", "Pings servers faster on the multiplayer list."),
            // ── Stability ──
            new Mod("notenoughcrashes", "Not Enough Crashes", "Recovers from errors without closing the game."),
            new Mod("debugify", "Debugify", "Fixes vanilla Minecraft bugs."),
            // ── HUD ──
            new Mod("evergreenhud", "EvergreenHUD", "Customisable HUD overlays (CPS, FPS, coords)."),
            new Mod("vanillahud", "VanillaHUD", "Tweak and reposition vanilla HUD elements."),
            new Mod("shield-statuses", "Shield Statuses", "Shows shield cooldown on screen."),
            new Mod("effecttimerplus", "Effect Timer+", "Shows remaining time on potion effects."),
            new Mod("status-effect-bars", "Status Effect Bars", "Progress bars for active effects."),
            // detail-armor-bar-reconstructed removed: requires 26.4.1+
            new Mod("overlaytweaks", "Overlay Tweaks", "Customise fire, water and pumpkin overlays."),
            new Mod("ukus-armor-hud", "Armor HUD", "Shows equipped armor and durability."),
            // ── Visuals ──
            new Mod("animations", "OverflowAnimations", "Brings back legacy 1.7 animations."),
            new Mod("overflowparticles", "OverflowParticles", "Adds extra particle effects."),
            new Mod("lambdabettergrass", "LambdaBetterGrass", "Better grass and snow block sides."),
            new Mod("lambdynamiclights", "LambDynamicLights", "Held torches and items emit light."),
            new Mod("animaticarefabricated", "Animatica", "Animated texture support for resource packs."),
            new Mod("entitytexturefeatures", "Entity Texture Features", "Random and custom mob textures."),
            new Mod("entity-model-features", "Entity Model Features", "Custom entity models from resource packs."),
            new Mod("esf", "Entity Sound Features", "Custom entity sounds from resource packs."),
            new Mod("3dskinlayers", "3D Skin Layers", "Renders outer skin layer in 3D."),
            new Mod("skyboxify", "Skyboxify", "Custom skybox support."),
            new Mod("smooth-skies", "Smooth Skies", "Smooth sky colour transitions."),
            new Mod("sciophobia", "Sciophobia", "Customise shadow rendering."),
            new Mod("damagetint", "DamageTint", "Customise the damage flash colour."),
            new Mod("droppeditemtweaks", "Dropped Item Tweaks", "Better dropped item visuals."),
            new Mod("mountopacity", "Mount Opacity", "Adjust mount transparency when riding."),
            new Mod("colorsaturation", "ColorSaturation", "Adjust colour saturation of the game."),
            new Mod("polyblur", "PolyBlur", "Background blur behind menus and GUIs."),
            new Mod("polynametag", "PolyNametag", "Customise player nametag appearance."),
            new Mod("crosshair", "PolyCrosshair", "Customise the crosshair style and colour."),
            new Mod("hitbox", "PolyHitbox", "Customise entity hitbox display."),
            new Mod("polytime", "PolyTime", "Shows in-game time on screen."),
            new Mod("polyweather", "PolyWeather", "Custom weather particle effects."),
            new Mod("custom-block-highlight", "Block Highlight", "Customise block selection highlight."),
            new Mod("rendertweaks", "Render Tweaks", "Fine-tune rendering settings."),
            new Mod("lootbeams-manorrahamim", "LootBeams", "Beams of light on dropped loot."),
            new Mod("itemphysic-lite", "ItemPhysic Lite", "Dropped items land flat with physics."),
            new Mod("bettergamma", "Better Gamma", "Fine brightness and gamma control."),
            new Mod("betternightvision", "Better Night Vision", "Improved night vision effect."),
            // ── Chat ──
            new Mod("chatting", "Chatting", "Chat search, copy and screenshot."),
            new Mod("chattweaks", "ChatTweaks", "Customise chat appearance and behaviour."),
            new Mod("chatblock", "Chat Block", "Block messages from specific players."),
            new Mod("no-chat-restrictions", "No Chat Restrictions", "Removes chat signing restrictions."),
            new Mod("redaction", "Redaction", "Redact text in chat messages."),
            // ── QoL ──
            new Mod("controlling", "Controlling", "Searchable keybind settings."),
            new Mod("zoomify", "Zoomify", "Zoom in with a keybind."),
            new Mod("freelook-oneconfig", "Freelook", "Free camera look without moving."),
            new Mod("behindyou", "BehindYou", "Quick third-person perspective toggle."),
            new Mod("polysprint", "PolySprint", "Toggle sprint keybind."),
            new Mod("favorita", "Favorita", "Mark items as favourites."),
            new Mod("smooth-scrolling-refurbished", "Smooth Scrolling", "Smooth scrolling in menus and lists."),
            new Mod("confirm-disconnect", "Confirm Disconnect", "Asks before disconnecting from a server."),
            new Mod("confirmresetkeys", "Confirm Reset Keys", "Asks before resetting keybinds."),
            new Mod("shaketweaks", "Shake Tweaks", "Control screen shake intensity."),
            new Mod("scrolltweaks", "Scroll Tweaks", "Customise scroll behaviour."),
            new Mod("soundtweaks", "SoundTweaks", "Per-category sound controls."),
            new Mod("simple-nick-hider", "Nick Hider", "Hide your username in game."),
            new Mod("remember-my-txt", "Remember My Txt", "Remembers text you typed in fields."),
            new Mod("numerical-enchantments", "Numerical Enchants", "Shows enchantment levels as numbers."),
            new Mod("tooltip-scroll", "Tooltip Scroll", "Scroll long item tooltips."),
            new Mod("macos-input-fixes", "macOS Input Fixes", "Fixes input bugs on macOS."),
            new Mod("nbt-autocomplete", "NBT Autocomplete", "Autocomplete for NBT commands."),
            // ── Utilities ──
            new Mod("modmenu", "Mod Menu", "Browse installed mods and their settings."),
            new Mod("spark", "spark", "Performance profiler and TPS monitor."),
            new Mod("resourcify", "Resourcify", "Browse and install resource packs."),
            new Mod("screencapper", "Screencapper", "Better screenshots with auto-upload."),
            new Mod("quick-pack", "Quick Pack", "Quick-switch between resource packs."),
            new Mod("better-screens", "Better Screens", "Improved screen rendering."),
            // eclipseui removed: requires 26.4.1+
            new Mod("better-stats", "Better Statistics", "Improved statistics screen."),
            new Mod("smartsearch", "SmartSearch", "Smart search across inventories."),
            new Mod("wwaypoints", "wWaypoints", "In-game waypoint markers."),
            new Mod("simple-voice-chat", "Voice Chat", "Proximity voice chat with other players."),
            new Mod("secureskins", "Secure Skins", "Verifies player skin authenticity."),
            new Mod("irenehotwire", "Hotwire", "Shader pipeline optimiser."),
            // ── Polyfrost platform ──
            new Mod("tekst", "Tekst", "Polyfrost text rendering."),
            new Mod("gla", "GLA", "Polyfrost graphics library."),
            new Mod("polycompose", "PolyCompose", "Polyfrost UI toolkit."),
            new Mod("oneconfig", "OneConfig", "Polyfrost config framework."),
            new Mod("polydium", "Polydium", "Vulkan renderer by Polyfrost (replaces Sodium GL)."),
            new Mod("polyplus", "Poly+", "Cosmetics, capes and emotes from Polyfrost."));

    private static final String MANIFEST = ".vyran-mods.txt";

    private static final Set<String> MAC_ONLY_SLUGS = Set.of("macos-input-fixes");
    private static final Set<String> JAVA22_SLUGS = Set.of("c2me-fabric");
    private static final Set<String> CONFLICTING_PAIRS = Set.of("herobot:fabric-carpet");

    private Boost() {}

    static List<String> jvmFlags(int memoryGb) {
        return List.of("-Xms" + Math.min(2, memoryGb) + "G", "-Xmx" + memoryGb + "G",
                "-XX:+UnlockExperimentalVMOptions", "-XX:+UseG1GC", "-XX:G1NewSizePercent=20",
                "-XX:G1ReservePercent=20", "-XX:MaxGCPauseMillis=50", "-XX:G1HeapRegionSize=32M",
                "-XX:+DisableExplicitGC", "-XX:+AlwaysPreTouch", "-XX:+ParallelRefProcEnabled");
    }

    /** Installs the newest release of each chosen mod (and its required dependencies) for {@code game}. */
    static void installMods(Path modsDir, String game, List<String> slugs, int javaMajor, Consumer<String> log)
            throws IOException, InterruptedException {
        Files.createDirectories(modsDir);
        Path manifest = modsDir.resolve(MANIFEST);
        Set<String> previous = new HashSet<>(Files.isRegularFile(manifest) ? Files.readAllLines(manifest) : List.of());
        Map<String, String> files = new LinkedHashMap<>(); // file name -> url
        Map<String, String> hashes = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        List<String> filtered = new ArrayList<>(slugs);
        boolean isMac = System.getProperty("os.name", "").toLowerCase().contains("mac");
        if (!isMac) filtered.removeAll(MAC_ONLY_SLUGS);
        if (javaMajor < 22) filtered.removeAll(JAVA22_SLUGS);
        Deque<String> queue = new ArrayDeque<>(filtered);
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
            String filename = file.path("filename").asText();
            files.put(filename, file.path("url").asText());
            hashes.put(filename, file.path("hashes").path("sha1").asText(""));
            for (JsonNode dep : pick.path("dependencies")) {
                if ("required".equals(dep.path("dependency_type").asText()) && !dep.path("project_id").isNull()) {
                    queue.add(dep.path("project_id").asText());
                }
            }
        }
        for (String pair : CONFLICTING_PAIRS) {
            String[] parts = pair.split(":");
            boolean winnerPresent = files.keySet().stream().anyMatch(f -> f.toLowerCase().startsWith(parts[0]));
            if (winnerPresent) {
                files.keySet().removeIf(f -> {
                    if (f.toLowerCase().startsWith(parts[1])) {
                        hashes.remove(f);
                        log.accept("Boost: " + f + " removed (conflicts with " + parts[0] + ")");
                        return true;
                    }
                    return false;
                });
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

    static void patchPolyPlusConfig(Path gameDir) throws IOException {
        Path cfg = gameDir.resolve("config/polyplus.json");
        if (Files.isRegularFile(cfg)) {
            String json = Files.readString(cfg);
            json = json.replace("\"oneClientWindowTitle\": true", "\"oneClientWindowTitle\": false");
            Files.writeString(cfg, json);
        }
    }

    /** Asks Windows to run Java on the dedicated GPU (laptops otherwise often use the slow built-in one). */
    static void preferDedicatedGpu(boolean on, Path javaExe) {
        if (!System.getProperty("os.name").toLowerCase().contains("win")) return;
        String key = "Software\\Microsoft\\DirectX\\UserGpuPreferences";
        String javaw = javaExe.toString();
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
