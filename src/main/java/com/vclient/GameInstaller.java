package com.vclient;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Installs a Fabric game version with the VYRAN Boost mods and builds its launch command. */
final class GameInstaller {
    private static final String MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    private static final String FABRIC = "https://meta.fabricmc.net/v2/versions/loader/";
    private static final Path DOT_MINECRAFT = Path.of(System.getenv().getOrDefault("APPDATA", System.getProperty("user.home")), ".minecraft");

    interface Progress {
        void update(String step, double fraction);
    }

    record Prepared(List<String> command, Path gameDir, Path userMods, DroppedMods.Pack pack) {}

    private final Path root;
    private final Path libraries;
    private final Path assets;
    private final Path versions;

    GameInstaller(Path root) {
        this.root = root;
        this.libraries = root.resolve("libraries");
        this.assets = root.resolve("assets");
        this.versions = root.resolve("versions");
    }

    /** Release versions that Fabric supports, newest first. */
    static List<String> releases() throws IOException, InterruptedException {
        JsonNode fabricGames = Http.getJson("https://meta.fabricmc.net/v2/versions/game");
        java.util.Set<String> fabric = new java.util.HashSet<>();
        for (JsonNode g : fabricGames) if (g.path("stable").asBoolean()) fabric.add(g.path("version").asText());
        List<String> out = new ArrayList<>();
        for (JsonNode v : Http.getJson(MANIFEST).path("versions")) {
            String id = v.path("id").asText();
            if ("release".equals(v.path("type").asText()) && fabric.contains(id)) out.add(id);
            if (id.equals("1.20.1")) break; // older versions need older Java than VYRAN ships
        }
        return out;
    }

    private static final String ELY_BY_SERVER = "https://authserver.ely.by/api/authlib-injector";

    /**
     * The -javaagent argument that points the game at Ely.by (authlib-injector, from its official GitHub releases).
     * Null when Ely.by is unreachable: authlib-injector would stop the game from starting at all.
     */
    private String elyByAgent(Consumer<String> log) {
        try {
            Http.getJson(ELY_BY_SERVER);
        } catch (Exception e) {
            log.accept("Ely.by is unreachable (" + e.getMessage() + "); starting without it. Ely.by servers will reject you until it is back.");
            return null;
        }
        Path dir = root.resolve("authlib-injector");
        try {
            JsonNode release = Http.getJson("https://api.github.com/repos/yushijinhun/authlib-injector/releases/latest");
            for (JsonNode asset : release.path("assets")) {
                String name = asset.path("name").asText();
                String url = asset.path("browser_download_url").asText();
                if (name.matches("authlib-injector-[0-9][A-Za-z0-9._-]*\\.jar") && url.startsWith("https://github.com/")) {
                    Path jar = dir.resolve(name);
                    Http.download(url, jar, "");
                    return "-javaagent:" + jar + "=" + ELY_BY_SERVER;
                }
            }
        } catch (Exception e) {
            log.accept("Could not check for a new authlib-injector: " + e.getMessage());
        }
        try (var files = Files.list(dir)) { // offline or GitHub down: use the newest cached copy
            var cached = files.filter(p -> p.getFileName().toString().matches("authlib-injector-.*\\.jar")).sorted().reduce((a, b) -> b);
            if (cached.isPresent()) return "-javaagent:" + cached.get() + "=" + ELY_BY_SERVER;
        } catch (IOException ignored) {
        }
        log.accept("authlib-injector is not available; starting without Ely.by.");
        return null;
    }

    /** The bundled VYRAN mod build for {@code game}, or null when there is none (each build pins its Minecraft version). */
    static String vyranModResource(String game) {
        if (game.equals("26.4") || game.startsWith("26.4.")) return "vyran-mod.jar";
        if (game.equals("1.21.11")) return "vyran-mod-1.21.11.jar";
        return null;
    }

    static boolean vyranModSupports(String game) {
        return vyranModResource(game) != null;
    }

    /** The VYRAN mod writes this file once the game has finished loading. */
    static final String LOADED_MARKER = ".vyran-loaded";

    /**
     * After a failed start: if the game never finished loading and the player has downloaded mods, moves them to
     * user-mods/&lt;version&gt;/disabled so the next start works. Returns how many were moved.
     */
    static int disableUserModsAfterCrash(Prepared prepared) {
        if (Files.exists(prepared.gameDir().resolve(LOADED_MARKER))) return 0;
        int moved = 0;
        try (var files = Files.list(prepared.userMods())) {
            Path off = prepared.userMods().resolve("disabled");
            for (Path jar : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".jar"))::iterator) {
                Files.createDirectories(off);
                Files.move(jar, off.resolve(jar.getFileName()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                moved++;
            }
            Files.deleteIfExists(prepared.userMods().resolve(".vyran-installed.properties"));
        } catch (IOException ignored) {
        }
        return moved;
    }

    /**
     * After a failed start with a pack on, if the game never finished loading: the next start leaves out the Boost
     * mods, and when it already did, the pack is turned off. Returns the pack as it was, or null when nothing changed. Only where the VYRAN mod runs, because that is what reports that loading finished.
     */
    static DroppedMods.Pack changePackAfterCrash(Prepared prepared, DroppedMods dropped) throws IOException {
        DroppedMods.Pack pack = prepared.pack();
        if (pack == null || !vyranModSupports(pack.game()) || Files.exists(prepared.gameDir().resolve(LOADED_MARKER))) return null;
        if (pack.boost()) dropped.withoutBoost(pack);
        else dropped.setOn(pack, false);
        return pack;
    }

    /** Deletes files the in-game browser could not delete while the game had them open (listed in .vyran-remove.txt). */
    private static void applyRemovals(Path dir) {
        Path list = dir.resolve(".vyran-remove.txt");
        if (!Files.isRegularFile(list)) return;
        try {
            for (String name : Files.readAllLines(list)) {
                name = name.trim();
                if (!name.isEmpty() && !name.contains("/") && !name.contains("\\")) Files.deleteIfExists(dir.resolve(name));
            }
            Files.delete(list);
        } catch (IOException ignored) {
        }
    }

    /** Puts the VYRAN in-game mod in mods/ for versions it supports, and takes it out for others (Fabric would refuse to start). */
    private static void installVyranMod(Path modsDir, String game) throws IOException {
        Path target = modsDir.resolve("vyran-mod.jar");
        String resource = vyranModResource(game);
        try (InputStream in = resource == null ? null : GameInstaller.class.getResourceAsStream(resource)) {
            if (in == null) {
                Files.deleteIfExists(target);
                return;
            }
            byte[] jar = in.readAllBytes();
            // A running game of this version keeps the file open; only rewrite it when it actually changed.
            if (Files.isRegularFile(target) && java.util.Arrays.equals(jar, Files.readAllBytes(target))) return;
            Files.createDirectories(modsDir);
            try {
                Files.write(target, jar);
            } catch (IOException inUse) {
                if (!Files.isRegularFile(target)) throw inUse; // keep the copy in use; the update lands next time
            }
        }
    }

    /** The newest release with the VYRAN mod that the most Boost mods support (one Modrinth request). */
    static String bestVersion(List<String> releases, List<String> slugs) {
        if (releases.isEmpty()) return null;
        try {
            StringBuilder ids = new StringBuilder("[");
            for (String s : slugs) ids.append(ids.length() > 1 ? "," : "").append('"').append(s).append('"');
            JsonNode projects = Http.getJson("https://api.modrinth.com/v2/projects?ids=" + encode(ids + "]"));
            String best = releases.get(0);
            int bestScore = -1;
            for (String v : releases) { // newest first, so ties keep the newer one
                int score = 0;
                for (JsonNode p : projects) for (JsonNode gv : p.path("game_versions")) if (gv.asText().equals(v)) { score++; break; }
                if (vyranModSupports(v)) score += 1000; // the VYRAN title screen, HUD and FPS test only exist there
                if (score > bestScore) { best = v; bestScore = score; }
            }
            return best;
        } catch (Exception e) {
            return releases.get(0);
        }
    }

    Prepared prepare(String game, Account account, Settings settings, Progress progress, Consumer<String> log)
            throws IOException, InterruptedException {
        progress.update("Reading version " + game, 0.02);
        JsonNode entry = null;
        for (JsonNode v : Http.getJson(MANIFEST).path("versions")) if (v.path("id").asText().equals(game)) entry = v;
        if (entry == null) throw new IOException("Unknown version " + game);
        Path vanillaJson = versions.resolve(game).resolve(game + ".json");
        Http.download(entry.path("url").asText(), vanillaJson, entry.path("sha1").asText());
        JsonNode vanilla = Http.JSON.readTree(Files.readString(vanillaJson));

        String component = vanilla.path("javaVersion").path("component").asText("java-runtime-delta");
        int vanillaMajor = vanilla.path("javaVersion").path("majorVersion").asInt(8);
        DroppedMods dropped = new DroppedMods(root, log);
        dropped.finishRemovals();
        applyRemovals(root.resolve("user-mods").resolve(game));
        DroppedMods.Pack pack = dropped.activePack(game);
        int major = dropped.javaFor(vanillaMajor, pack, game);
        if (major != vanillaMajor) log.accept("Your mods need Java " + major + ", using it instead of Java " + vanillaMajor);
        Path javaExe;
        String rt = settings.runtime();
        if ("system".equals(rt)) {
            javaExe = Path.of(System.getProperty("os.name").toLowerCase().contains("win") ? "javaw.exe" : "java");
            log.accept("Using system Java");
        } else if ("mojang".equals(rt) && major == vanillaMajor) {
            javaExe = javaRuntime(component, progress);
        } else if ("openjdk".equals(rt)) {
            try {
                javaExe = adoptiumRuntime(major, progress, log);
            } catch (IOException e) {
                log.accept("Adoptium Java " + major + " unavailable, falling back to Zulu");
                javaExe = zuluRuntime(major, progress, log);
            }
        } else {
            try {
                javaExe = zuluRuntime(major, progress, log);
            } catch (IOException e) {
                log.accept("Zulu Java " + major + " unavailable, using Mojang's runtime");
                javaExe = javaRuntime(component, progress);
            }
        }

        progress.update("Finding Fabric", 0.05);
        String loader = Http.getJson(FABRIC + game).path(0).path("loader").path("version").asText();
        if (loader.isEmpty()) throw new IOException("Fabric does not support " + game + " yet.");
        JsonNode fabric = Http.getJson(FABRIC + game + "/" + loader + "/profile/json");

        // Libraries: Fabric's first, then vanilla, one per group:artifact:classifier.
        Map<String, Path> classpath = new LinkedHashMap<>();
        List<Runnable> jobs = new ArrayList<>();
        List<Path> natives = new ArrayList<>();
        for (JsonNode lib : fabric.path("libraries")) {
            String name = lib.path("name").asText();
            String path = mavenPath(name);
            Path file = libraries.resolve(path);
            String base = lib.path("url").asText("https://maven.fabricmc.net/");
            if (!base.endsWith("/")) base += "/";
            String url = base + path;
            String sha1 = lib.path("sha1").asText("");
            classpath.putIfAbsent(key(name), file);
            jobs.add(() -> fetch(url, file, sha1, path));
        }
        for (JsonNode lib : vanilla.path("libraries")) {
            if (!allowed(lib.path("rules"))) continue;
            JsonNode artifact = lib.path("downloads").path("artifact");
            if (artifact.isMissingNode()) continue;
            String path = artifact.path("path").asText();
            Path file = libraries.resolve(path);
            String name = lib.path("name").asText();
            if (classpath.putIfAbsent(key(name), file) == null) {
                jobs.add(() -> fetch(artifact.path("url").asText(), file, artifact.path("sha1").asText(), path));
                if (name.contains(":natives-windows")) natives.add(file);
            }
        }
        Path clientJar = versions.resolve(game).resolve(game + ".jar");
        JsonNode client = vanilla.path("downloads").path("client");
        jobs.add(() -> fetch(client.path("url").asText(), clientJar, client.path("sha1").asText(), "versions/" + game + "/" + game + ".jar"));

        // Assets.
        JsonNode indexInfo = vanilla.path("assetIndex");
        String indexId = indexInfo.path("id").asText();
        Path indexFile = assets.resolve("indexes").resolve(indexId + ".json");
        Http.download(indexInfo.path("url").asText(), indexFile, indexInfo.path("sha1").asText());
        JsonNode objects = Http.JSON.readTree(Files.readString(indexFile)).path("objects");
        for (var it = objects.fields(); it.hasNext(); ) {
            String hash = it.next().getValue().path("hash").asText();
            String rel = hash.substring(0, 2) + "/" + hash;
            Path file = assets.resolve("objects").resolve(rel);
            jobs.add(() -> fetch("https://resources.download.minecraft.net/" + rel, file, hash, "assets/objects/" + rel));
        }

        runAll(jobs, "Downloading game files", 0.08, 0.80, progress);

        Path gameDir = root.resolve("game");
        Path nativesDir = versions.resolve(game).resolve("natives");
        extractNatives(natives, nativesDir);

        progress.update(pack == null ? "Installing Boost mods" : "Preparing " + pack.name(), 0.82);
        // Each version gets its own Boost folder (loaded with fabric.addMods), so switching versions or running two
        // at once never rewrites files a running game has open, and game/mods stays the player's own.
        // A pack that does not start with the Boost mods gets a folder with only Fabric API and the VYRAN mod.
        boolean boost = pack == null || pack.boost();
        Path boostDir = root.resolve("boost-mods").resolve(boost ? game : game + "-pack");
        Boost.cleanOldSharedMods(gameDir.resolve("mods"));
        List<String> mods = new ArrayList<>(boost ? settings.enabledMods() : List.of());
        if (pack != null) log.accept("Modpack " + pack.name() + " is on, " + (boost ? "together with" : "without") + " the Boost mods");
        if (account.elyBy()) {
            mods.remove("secureskins");
            log.accept("Ely.by account: disabled SecureSkins (blocks non-Mojang skins)");
        }
        Boost.installMods(boostDir, game, mods, major, log);
        Boost.firstRunOptions(gameDir, settings);
        Boost.patchPolyPlusConfig(gameDir);
        installVyranMod(boostDir, game);

        progress.update("Starting", 0.97);
        String sep = java.io.File.pathSeparator;
        List<String> cp = new ArrayList<>();
        classpath.values().forEach(p -> cp.add(p.toString()));
        cp.add(clientJar.toString());

        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("auth_player_name", account.name());
        vars.put("version_name", "VYRAN " + game);
        vars.put("game_directory", gameDir.toString());
        vars.put("assets_root", assets.toString());
        vars.put("assets_index_name", indexId);
        vars.put("auth_uuid", account.uuid());
        vars.put("auth_access_token", account.accessToken());
        vars.put("clientid", "");
        vars.put("auth_xuid", account.xuid());
        vars.put("user_type", account.userType());
        vars.put("version_type", "VYRAN");
        vars.put("natives_directory", nativesDir.toString());
        vars.put("launcher_name", "VYRANS");
        vars.put("launcher_version", "1.0");
        vars.put("classpath", String.join(sep, cp));
        vars.put("classpath_separator", sep);
        vars.put("library_directory", libraries.toString());

        List<String> command = new ArrayList<>();
        command.add(GameExe.named(javaExe).toString());
        command.addAll(Boost.jvmFlags(settings.memoryGb()));
        if (account.elyBy()) {
            String agent = elyByAgent(log);
            if (agent != null) command.add(agent);
        }
        addArgs(command, vanilla.path("arguments").path("jvm"), vars);
        addArgs(command, fabric.path("arguments").path("jvm"), vars);
        // Mods the player drops on the Boost tab or downloads in game (VYRAN menu > Mods & Resource Packs) live per version, like the Boost mods.
        Path userMods = root.resolve("user-mods").resolve(game);
        Files.createDirectories(userMods);
        applyRemovals(userMods);
        applyRemovals(gameDir.resolve("resourcepacks"));
        command.add("-Dfabric.addMods=" + dropped.addMods(boostDir, pack, game));
        command.add(fabric.path("mainClass").asText());
        addArgs(command, vanilla.path("arguments").path("game"), vars);
        addArgs(command, fabric.path("arguments").path("game"), vars);
        Files.createDirectories(gameDir);
        progress.update("Running", 1.0);
        Files.deleteIfExists(gameDir.resolve(LOADED_MARKER));
        return new Prepared(command, gameDir, userMods, pack);
    }

    /** Azul Zulu JRE for Java {@code major}, downloaded once from Azul's metadata API and checked by SHA-256. */
    private Path zuluRuntime(int major, Progress progress, Consumer<String> log) throws IOException, InterruptedException {
        Path home = root.resolve("runtimes").resolve("zulu-" + major);
        String exeName = isWindows() ? "javaw.exe" : "java";
        Path done = home.resolve(".vyran-complete");
        if (Files.isRegularFile(done)) {
            Path exe = findJava(home, exeName);
            if (exe != null) {
                verifyRuntimeIntegrity(exe, done);
                return exe;
            }
        }
        if (osName().equals("linux")) throw new IOException("no zip build for Linux");
        boolean arm = System.getProperty("os.arch").contains("aarch64");
        progress.update("Downloading Zulu Java " + major, 0.06);
        String query = "https://api.azul.com/metadata/v1/zulu/packages/?java_version=" + major
                + "&os=" + (isWindows() ? "windows" : "macos") + "&arch=" + (arm ? "aarch64" : "x64")
                + "&archive_type=zip&java_package_type=jre&javafx_bundled=false&crac_supported=false"
                + "&latest=true&release_status=ga&availability_types=CA&page_size=1";
        JsonNode list = Http.getJson(query);
        if (!list.isArray() || list.isEmpty()) throw new IOException("Azul has no JRE " + major);
        JsonNode pkg = Http.getJson("https://api.azul.com/metadata/v1/zulu/packages/" + list.path(0).path("package_uuid").asText());
        String url = pkg.path("download_url").asText();
        String sha256 = pkg.path("sha256_hash").asText("");
        if (url.isEmpty() || sha256.isEmpty()) throw new IOException("incomplete Azul package info");

        Path zip = root.resolve("runtimes").resolve(pkg.path("name").asText("zulu-" + major + ".zip"));
        Http.download(url, zip, "");
        String actual;
        try (InputStream in = Files.newInputStream(zip)) {
            java.security.MessageDigest d = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            for (int r; (r = in.read(buf)) > 0; ) d.update(buf, 0, r);
            actual = java.util.HexFormat.of().formatHex(d.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        if (!actual.equalsIgnoreCase(sha256)) {
            Files.deleteIfExists(zip);
            throw new IOException("checksum mismatch for Zulu Java " + major + " download");
        }

        progress.update("Unpacking Zulu Java " + major, 0.075);
        try (ZipFile z = new ZipFile(zip.toFile())) {
            for (ZipEntry e : java.util.Collections.list(z.entries())) {
                String name = e.getName();
                int slash = name.indexOf('/');
                if (slash < 0 || slash == name.length() - 1) continue; // top-level folder of the archive
                Path out = home.resolve(name.substring(slash + 1)).normalize();
                if (!out.startsWith(home)) continue;
                if (e.isDirectory()) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    try (InputStream in = z.getInputStream(e)) {
                        Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
                    }
                    if (out.getParent().getFileName().toString().equals("bin")) out.toFile().setExecutable(true);
                }
            }
        }
        Files.deleteIfExists(zip);
        Path exe = findJava(home, exeName);
        if (exe == null) throw new IOException("no " + exeName + " in downloaded runtime");
        // Store the package name and a hash of the executable for tamper detection on future launches.
        String exeHash = hashFile(exe);
        Files.writeString(done, pkg.path("name").asText() + "\n" + exeHash);
        lockPermissions(home);
        log.accept("Installed Zulu Java " + major);
        return exe;
    }

    /** Adoptium Temurin JRE for Java {@code major}, downloaded once. */
    private Path adoptiumRuntime(int major, Progress progress, Consumer<String> log) throws IOException, InterruptedException {
        Path home = root.resolve("runtimes").resolve("adoptium-" + major);
        String exeName = isWindows() ? "javaw.exe" : "java";
        Path done = home.resolve(".vyran-complete");
        if (Files.isRegularFile(done)) {
            Path exe = findJava(home, exeName);
            if (exe != null) { verifyRuntimeIntegrity(exe, done); return exe; }
        }
        String os = isWindows() ? "windows" : osName().equals("mac") ? "mac" : "linux";
        boolean arm = System.getProperty("os.arch").contains("aarch64");
        String arch = arm ? "aarch64" : "x64";
        progress.update("Downloading Adoptium Java " + major, 0.06);
        String url = "https://api.adoptium.net/v3/binary/latest/" + major
                + "/ga/" + os + "/" + arch + "/jre/hotspot/normal/eclipse?project=jdk";
        Path zip = root.resolve("runtimes").resolve("adoptium-" + major + ".zip");
        Http.download(url, zip, "");

        progress.update("Unpacking Adoptium Java " + major, 0.075);
        try (ZipFile z = new ZipFile(zip.toFile())) {
            for (ZipEntry e : java.util.Collections.list(z.entries())) {
                String name = e.getName();
                int slash = name.indexOf('/');
                if (slash < 0 || slash == name.length() - 1) continue;
                Path out = home.resolve(name.substring(slash + 1)).normalize();
                if (!out.startsWith(home)) continue;
                if (e.isDirectory()) { Files.createDirectories(out); }
                else {
                    Files.createDirectories(out.getParent());
                    try (InputStream in = z.getInputStream(e)) { Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING); }
                    if (out.getParent().getFileName().toString().equals("bin")) out.toFile().setExecutable(true);
                }
            }
        }
        Files.deleteIfExists(zip);
        Path exe = findJava(home, exeName);
        if (exe == null) throw new IOException("no " + exeName + " in downloaded runtime");
        Files.writeString(done, "adoptium-" + major + "\n" + hashFile(exe));
        lockPermissions(home);
        log.accept("Installed Adoptium Java " + major);
        return exe;
    }

    /** Verifies the runtime executable hasn't been modified since installation. */
    private static void verifyRuntimeIntegrity(Path exe, Path done) throws IOException {
        List<String> lines = Files.readAllLines(done);
        if (lines.size() >= 2) {
            String expectedHash = lines.get(1).trim();
            if (!expectedHash.isEmpty()) {
                String actualHash = hashFile(exe);
                if (!actualHash.equalsIgnoreCase(expectedHash)) {
                    throw new IOException("runtime integrity check failed — the Java binary may have been modified");
                }
            }
        }
    }

    /** SHA-256 of a single file, returned as lowercase hex. */
    private static String hashFile(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            java.security.MessageDigest d = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            for (int r; (r = in.read(buf)) > 0; ) d.update(buf, 0, r);
            return java.util.HexFormat.of().formatHex(d.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** On Windows, restricts the runtime directory so only the current user can write to it. */
    private static void lockPermissions(Path dir) {
        if (!System.getProperty("os.name").toLowerCase().contains("win")) return;
        try {
            // icacls <dir> /inheritance:r /grant:r "%USERNAME%":F
            // This removes inherited permissions and grants full control only to the current user.
            // Admins and SYSTEM still have access via ownership/privilege — this only blocks other standard users.
            String user = System.getProperty("user.name");
            new ProcessBuilder("icacls", dir.toString(), "/inheritance:r",
                    "/grant:r", user + ":(OI)(CI)F",
                    "/grant:r", "SYSTEM:(OI)(CI)F",
                    "/grant:r", "Administrators:(OI)(CI)R")
                    .redirectErrorStream(true).start().waitFor();
        } catch (Exception ignored) {
            // Not fatal: the runtime still works, just without restricted ACLs.
        }
    }

    /** bin/java(w) under {@code home}: at the top on Windows, under zulu-N.jre/Contents/Home on macOS. */
    private static Path findJava(Path home, String exeName) throws IOException {
        if (!Files.isDirectory(home)) return null;
        try (var walk = Files.walk(home, 5)) {
            return walk.filter(p -> p.getFileName().toString().equals(exeName)
                            && p.getParent().getFileName().toString().equals("bin"))
                    .filter(p -> { try { return Files.size(p) > 4096; } catch (IOException e) { return false; } }) // skip macOS symlink stubs
                    .findFirst().orElse(null);
        }
    }

    /** Mojang's Java runtime for {@code component} (for example java-runtime-epsilon = Java 25), downloaded once. */
    private Path javaRuntime(String component, Progress progress) throws IOException, InterruptedException {
        String platform = isWindows() ? (System.getProperty("os.arch").contains("aarch64") ? "windows-arm64" : "windows-x64")
                : osName().equals("osx") ? (System.getProperty("os.arch").contains("aarch64") ? "mac-os-arm64" : "mac-os") : "linux";
        Path home = root.resolve("runtimes").resolve(component);
        Path exe = home.resolve("bin").resolve(isWindows() ? "javaw.exe" : "java");
        Path done = home.resolve(".vyran-complete");
        if (Files.isRegularFile(done) && Files.isRegularFile(exe)) return exe;

        progress.update("Downloading Java (" + component + ")", 0.06);
        JsonNode all = Http.getJson("https://piston-meta.mojang.com/v1/products/java-runtime/2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json");
        JsonNode entry = all.path(platform).path(component).path(0);
        if (entry.isMissingNode()) throw new IOException("No Java runtime " + component + " for " + platform);
        JsonNode files = Http.getJson(entry.path("manifest").path("url").asText()).path("files");
        List<Runnable> jobs = new ArrayList<>();
        for (var it = files.fields(); it.hasNext(); ) {
            var f = it.next();
            Path target = home.resolve(f.getKey());
            JsonNode info = f.getValue();
            if ("directory".equals(info.path("type").asText())) {
                Files.createDirectories(target);
            } else if ("file".equals(info.path("type").asText())) {
                JsonNode raw = info.path("downloads").path("raw");
                boolean executable = info.path("executable").asBoolean();
                jobs.add(() -> {
                    try {
                        Http.download(raw.path("url").asText(), target, raw.path("sha1").asText());
                        if (executable) target.toFile().setExecutable(true);
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(e);
                    }
                });
            }
        }
        runAll(jobs, "Downloading Java", 0.06, 0.08, progress);
        Files.writeString(done, entry.path("version").path("name").asText(component));
        return exe;
    }

    /** Copies the file from .minecraft when it is already there with the same checksum, else downloads it. */
    private void fetch(String url, Path file, String sha1, String relative) {
        try {
            if (!Files.isRegularFile(file) && !sha1.isEmpty()) {
                Path shared = DOT_MINECRAFT.resolve(relative);
                if (Files.isRegularFile(shared) && sha1.equalsIgnoreCase(Http.sha1(shared))) {
                    Files.createDirectories(file.getParent());
                    Files.copy(shared, file, StandardCopyOption.REPLACE_EXISTING);
                    return;
                }
            }
            Http.download(url, file, sha1);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void runAll(List<Runnable> jobs, String label, double from, double to, Progress progress)
            throws IOException, InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            AtomicInteger done = new AtomicInteger();
            List<Future<?>> futures = new ArrayList<>();
            for (Runnable job : jobs) {
                futures.add(pool.submit(() -> {
                    job.run();
                    int n = done.incrementAndGet();
                    if (n % 25 == 0 || n == jobs.size()) {
                        progress.update(label + " (" + n + "/" + jobs.size() + ")", from + (to - from) * n / jobs.size());
                    }
                }));
            }
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (java.util.concurrent.ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof java.io.UncheckedIOException u) throw u.getCause();
                    throw new IOException(cause.getMessage(), cause);
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static void extractNatives(List<Path> jars, Path dir) throws IOException {
        Files.createDirectories(dir);
        for (Path jar : jars) {
            try (ZipFile zip = new ZipFile(jar.toFile())) {
                for (ZipEntry e : java.util.Collections.list(zip.entries())) {
                    String n = e.getName();
                    if (e.isDirectory() || n.startsWith("META-INF") || !(n.endsWith(".dll") || n.endsWith(".so") || n.endsWith(".dylib"))) continue;
                    Path out = dir.resolve(Path.of(n).getFileName().toString());
                    try (InputStream in = zip.getInputStream(e)) {
                        Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
                    } catch (IOException locked) {
                        // already extracted and in use by a running game
                    }
                }
            }
        }
    }

    private static void addArgs(List<String> out, JsonNode args, Map<String, String> vars) {
        if (!(args instanceof ArrayNode)) return;
        for (JsonNode arg : args) {
            if (arg.isTextual()) {
                out.add(fill(arg.asText(), vars));
            } else if (allowed(arg.path("rules"))) {
                JsonNode value = arg.path("value");
                if (value.isTextual()) out.add(fill(value.asText(), vars));
                else for (JsonNode v : value) out.add(fill(v.asText(), vars));
            }
        }
    }

    private static String fill(String text, Map<String, String> vars) {
        for (var e : vars.entrySet()) text = text.replace("${" + e.getKey() + "}", e.getValue());
        return text;
    }

    /** Mojang rules: last matching rule wins; rules that need launcher features are treated as not matching. */
    static boolean allowed(JsonNode rules) {
        if (!rules.isArray() || rules.isEmpty()) return true;
        boolean allow = false;
        for (JsonNode rule : rules) {
            if (rule.has("features")) continue;
            JsonNode os = rule.path("os");
            if (os.has("name") && !os.path("name").asText().equals(osName())) continue;
            if (os.has("arch") && !System.getProperty("os.arch").contains(os.path("arch").asText())) continue;
            allow = "allow".equals(rule.path("action").asText());
        }
        return allow;
    }

    private static String osName() {
        String os = System.getProperty("os.name").toLowerCase();
        return os.contains("win") ? "windows" : os.contains("mac") ? "osx" : "linux";
    }

    private static boolean isWindows() {
        return osName().equals("windows");
    }

    private static String key(String maven) {
        String[] p = maven.split(":");
        return p[0] + ":" + p[1] + (p.length > 3 ? ":" + p[3] : "");
    }

    static String mavenPath(String maven) {
        String[] p = maven.split(":");
        String file = p[1] + "-" + p[2] + (p.length > 3 ? "-" + p[3] : "") + ".jar";
        return p[0].replace('.', '/') + "/" + p[1] + "/" + p[2] + "/" + file;
    }

    static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
