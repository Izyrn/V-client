package com.vclient;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The one-click Performance profile: the same mods and configs as OneClient's official Modrinth pack
 * ({@code oneclient-modpack}), installed into a separate instance folder that VYRN launches with its own game directory.
 *
 * <p>Everything is read from the pack's {@code modrinth.index.json}: the exact Minecraft and Fabric Loader versions, and
 * each file with its download address and sha512. Files are downloaded from those addresses on the player's PC, never
 * bundled with VYRN. An update keeps the player's toggles, the mods they added, and configs they changed.
 */
final class PerformancePack {
    static final String PROJECT = "oneclient-modpack";
    static final String PROJECT_URL = "https://modrinth.com/modpack/" + PROJECT;
    /** Loader profiles of this feature live in versions/ under this prefix and are hidden from the Home page. */
    static final String PROFILE_PREFIX = "vyrn-performance-";
    static final int DEFAULT_MEMORY_GB = 4;
    static final String STATE_FILE = "vyrn-performance.json";
    /** Polyfrost, who make OneClient, as a Modrinth organization. Their mods are listed on the page. */
    static final String POLYFROST_ORGANIZATION = "ej1CryYY";
    /**
     * Mods that talk to an online service by themselves. They start switched off unless another mod needs them.
     * Found by scanning the pack's jars for Polyfrost service addresses. OneConfig also reads data-v2.polyfrost.org
     * (category list, translations) but most Polyfrost mods need it, so it is listed on the page instead.
     */
    static final Map<String, String> ONLINE_SERVICE_PROJECTS = Map.of(
            "Iw9mZi4a", "PolyPlus: Polyfrost's world-hosting and friends service; reads data-v2.polyfrost.org/oneclient/.",
            "N5EQhK31", "SmartSearch downloads a machine-learning search index from data-v2.polyfrost.org.");

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final URI API = URI.create("https://api.modrinth.com/");
    private static final String USER_AGENT = AppInfo.NAME + "/" + AppInfo.VERSION + " (https://github.com/Izyrn/V-client)";
    /** Hosts the .mrpack format allows downloads from. */
    private static final Set<String> DOWNLOAD_HOSTS = Set.of(
            "cdn.modrinth.com", "github.com", "raw.githubusercontent.com", "gitlab.com");
    private static final Pattern GAME_VERSION = Pattern.compile("[A-Za-z0-9._+-]{1,40}");
    private static final Pattern LOADER_VERSION = Pattern.compile("[0-9][A-Za-z0-9._+-]{0,40}");
    private static final Pattern SHA512 = Pattern.compile("[0-9a-fA-F]{128}");
    private static final Pattern SHA1 = Pattern.compile("[0-9a-fA-F]{40}");
    private static final Pattern MODRINTH_FILE = Pattern.compile("^https://cdn\\.modrinth\\.com/data/([A-Za-z0-9]{8})/");
    private static final HttpClient HTTP = PlatformTls.httpClientBuilder(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    private PerformancePack() {}

    record PackVersion(String id, String number, String gameVersion, String published, String url, String sha512,
                       long size) {}

    /** One file of the pack. {@code projectId} is the Modrinth project, or empty for files hosted elsewhere. */
    record PackFile(String path, String url, String sha512, String sha1, long size, String projectId) {
        /** Stable across pack updates (a new mod version has a new file name): used to remember toggles. */
        String key() {
            if (!projectId.isEmpty()) return projectId;
            String name = path.substring(path.lastIndexOf('/') + 1).replaceFirst("\\.(jar|zip)$", "");
            return "file:" + name.replaceAll("[-_+ ]?v?[0-9].*$", "").toLowerCase(Locale.ROOT);
        }
    }

    record PackIndex(String name, String versionId, String minecraft, String fabricLoader, List<PackFile> files,
                     List<String> serverOnly) {}

    record Credit(String name, String authors, String license, String url, String path) {}

    /** The pack has no release for this Minecraft version; {@code supported} are the ones it has. */
    static final class UnsupportedVersionException extends IOException {
        final List<String> supported;

        UnsupportedVersionException(String gameVersion, List<String> supported) {
            super("OneClient's pack has no Fabric release for Minecraft " + gameVersion + ". It supports: "
                    + String.join(", ", supported) + ".");
            this.supported = List.copyOf(supported);
        }
    }

    static Path instanceDirectory(String gameVersion) throws IOException {
        if (!GAME_VERSION.matcher(gameVersion).matches()) throw new IOException("Invalid Minecraft version: " + gameVersion);
        return AppInfo.dataDir().resolve("instances").resolve("performance-" + gameVersion).toAbsolutePath().normalize();
    }

    static String profileId(String gameVersion, String fabricLoader) {
        return PROFILE_PREFIX + "fabric-" + fabricLoader + "-" + gameVersion;
    }

    // ---- Modrinth ------------------------------------------------------------------------------------

    /** The Minecraft versions the pack has Fabric releases for, newest first as Modrinth lists them. */
    static List<String> supportedVersions(Consumer<String> onOutput) throws IOException, InterruptedException {
        JsonNode project = getJson("v2/project/" + PROJECT, onOutput);
        if (!project.path("loaders").toString().contains("\"fabric\"")) return List.of();
        List<String> versions = new ArrayList<>();
        for (JsonNode version : project.path("game_versions")) {
            String id = version.asText("");
            if (GAME_VERSION.matcher(id).matches()) versions.add(id);
        }
        return versions.reversed();
    }

    /**
     * The newest stable ("release") Fabric version of the pack for exactly this Minecraft version. Throws
     * {@link UnsupportedVersionException} naming the supported versions when there is none.
     */
    static PackVersion newestRelease(String gameVersion, Consumer<String> onOutput)
            throws IOException, InterruptedException {
        if (!GAME_VERSION.matcher(gameVersion).matches()) throw new IOException("Invalid Minecraft version: " + gameVersion);
        String query = "v2/project/" + PROJECT + "/version?include_changelog=false&loaders="
                + encode("[\"fabric\"]") + "&game_versions=" + encode("[\"" + gameVersion + "\"]");
        onOutput.accept("Checking Modrinth for OneClient's pack for Minecraft " + gameVersion + "...");
        PackVersion best = pickNewestRelease(getJson(query, onOutput), gameVersion);
        if (best == null) throw new UnsupportedVersionException(gameVersion, supportedVersions(onOutput));
        onOutput.accept("Newest release: " + best.number() + " (" + best.published() + ").");
        return best;
    }

    /** Picks the newest release for exactly {@code gameVersion} out of a Modrinth version list. */
    static PackVersion pickNewestRelease(JsonNode versions, String gameVersion) throws IOException {
        if (!versions.isArray()) throw new IOException("Modrinth returned an invalid version list for " + PROJECT + ".");
        PackVersion best = null;
        for (JsonNode version : versions) {
            if (!"release".equals(version.path("version_type").asText(""))) continue;
            if (!contains(version.path("loaders"), "fabric") || !contains(version.path("game_versions"), gameVersion)) continue;
            // A version listing several Minecraft versions would mix mods from other versions.
            if (version.path("game_versions").size() != 1) continue;
            JsonNode file = null;
            for (JsonNode candidate : version.path("files")) {
                if (!candidate.path("filename").asText("").endsWith(".mrpack")) continue;
                if (file == null || candidate.path("primary").asBoolean(false)) file = candidate;
            }
            if (file == null) continue;
            String url = file.path("url").asText("");
            String sha512 = file.path("hashes").path("sha512").asText("");
            if (!url.startsWith("https://cdn.modrinth.com/") || !SHA512.matcher(sha512).matches()) continue;
            String published = version.path("date_published").asText("");
            if (best == null || published.compareTo(best.published()) > 0) {
                best = new PackVersion(version.path("id").asText(""), version.path("version_number").asText(""),
                        gameVersion, published, url, sha512.toLowerCase(Locale.ROOT), file.path("size").asLong(-1));
            }
        }
        return best;
    }

    private static boolean contains(JsonNode array, String value) {
        for (JsonNode item : array) if (value.equals(item.asText())) return true;
        return false;
    }

    // ---- .mrpack ---------------------------------------------------------------------------------------

    /** Downloads the .mrpack into the launcher's cache (kept so overrides can be re-read) and checks its sha512. */
    static Path downloadPack(PackVersion version, Consumer<String> onOutput) throws IOException, InterruptedException {
        Path cache = AppInfo.dataDir().resolve("cache").resolve("performance-packs");
        Files.createDirectories(cache);
        Path pack = cache.resolve(version.id().replaceAll("[^A-Za-z0-9]", "") + ".mrpack");
        if (Files.isRegularFile(pack) && version.sha512().equals(sha512(pack))) return pack;
        onOutput.accept("Downloading OneClient pack " + version.number() + "...");
        download(version.url(), pack, version.sha512(), "", version.size(), onOutput);
        return pack;
    }

    /**
     * Reads and validates modrinth.index.json. The pack must be for {@code expectedMinecraft} on Fabric and nothing
     * else; files the client does not use ({@code env.client = unsupported}) are left out.
     */
    static PackIndex readIndex(Path mrpack, String expectedMinecraft) throws IOException {
        try (ZipFile zip = new ZipFile(mrpack.toFile())) {
            ZipEntry entry = zip.getEntry("modrinth.index.json");
            if (entry == null) throw new IOException("The pack has no modrinth.index.json.");
            JsonNode index;
            try (var input = zip.getInputStream(entry)) {
                index = JSON.readTree(input);
            }
            return parseIndex(index, expectedMinecraft);
        }
    }

    static PackIndex parseIndex(JsonNode index, String expectedMinecraft) throws IOException {
        if (index.path("formatVersion").asInt(0) != 1 || !"minecraft".equals(index.path("game").asText(""))) {
            throw new IOException("The pack is not a Minecraft .mrpack (format 1).");
        }
        JsonNode dependencies = index.path("dependencies");
        String minecraft = dependencies.path("minecraft").asText("");
        String fabric = dependencies.path("fabric-loader").asText("");
        for (var names = dependencies.fieldNames(); names.hasNext();) {
            String name = names.next();
            if (!name.equals("minecraft") && !name.equals("fabric-loader")) {
                throw new IOException("The pack needs " + name + ", which this profile does not install.");
            }
        }
        if (!GAME_VERSION.matcher(minecraft).matches() || !LOADER_VERSION.matcher(fabric).matches()) {
            throw new IOException("The pack does not name a valid Minecraft and Fabric Loader version.");
        }
        if (!minecraft.equals(expectedMinecraft)) {
            throw new IOException("The pack is for Minecraft " + minecraft + ", not " + expectedMinecraft + ".");
        }
        List<PackFile> files = new ArrayList<>();
        List<String> serverOnly = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode file : index.path("files")) {
            String path = file.path("path").asText("");
            checkRelativePath(path);
            if (!seen.add(path.toLowerCase(Locale.ROOT))) throw new IOException("The pack lists " + path + " twice.");
            if ("unsupported".equals(file.path("env").path("client").asText(""))) {
                serverOnly.add(path);
                continue;
            }
            String sha512 = file.path("hashes").path("sha512").asText("");
            if (!SHA512.matcher(sha512).matches()) throw new IOException("The pack has no sha512 for " + path + ".");
            String sha1 = file.path("hashes").path("sha1").asText("");
            String url = "";
            for (JsonNode download : file.path("downloads")) {
                String candidate = download.asText("");
                if (allowedDownload(candidate)) {
                    url = candidate;
                    break;
                }
            }
            if (url.isEmpty()) throw new IOException("The pack has no allowed download address for " + path + ".");
            var modrinth = MODRINTH_FILE.matcher(url);
            files.add(new PackFile(path, url, sha512.toLowerCase(Locale.ROOT),
                    SHA1.matcher(sha1).matches() ? sha1.toLowerCase(Locale.ROOT) : "",
                    file.path("fileSize").asLong(-1), modrinth.find() ? modrinth.group(1) : ""));
        }
        if (files.isEmpty()) throw new IOException("The pack lists no client files.");
        return new PackIndex(index.path("name").asText("OneClient"), index.path("versionId").asText(""),
                minecraft, fabric, List.copyOf(files), List.copyOf(serverOnly));
    }

    static boolean allowedDownload(String url) {
        try {
            URI uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && DOWNLOAD_HOSTS.contains(uri.getHost().toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Rejects any pack path that is absolute, goes up a folder, or names VYRN's own state file. */
    static void checkRelativePath(String path) throws IOException {
        if (path.isBlank() || path.length() > 260 || path.startsWith("/") || path.startsWith("\\")
                || path.contains("\\") || path.contains(":") || path.contains("\0")) {
            throw new IOException("The pack contains an unsafe path: " + path);
        }
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.endsWith(".") || part.endsWith(" ")) {
                throw new IOException("The pack contains an unsafe path: " + path);
            }
        }
        if (path.equalsIgnoreCase(STATE_FILE)) throw new IOException("The pack contains an unsafe path: " + path);
    }

    /** {@code relative} inside {@code root}, or an exception when it would land outside it. */
    static Path resolveInside(Path root, String relative) throws IOException {
        checkRelativePath(relative);
        Path base = root.toAbsolutePath().normalize();
        Path target = base.resolve(relative).normalize();
        if (!target.startsWith(base) || target.equals(base)) {
            throw new IOException("The pack path escapes the instance folder: " + relative);
        }
        return target;
    }

    /** Overrides then client-overrides (which win), as instance-relative path to file contents. */
    static Map<String, byte[]> readOverrides(Path mrpack) throws IOException {
        Map<String, byte[]> files = new TreeMap<>();
        try (ZipFile zip = new ZipFile(mrpack.toFile())) {
            for (String folder : List.of("overrides/", "client-overrides/")) {
                for (var entries = zip.entries(); entries.hasMoreElements();) {
                    ZipEntry entry = entries.nextElement();
                    if (entry.isDirectory() || !entry.getName().startsWith(folder)) continue;
                    String relative = entry.getName().substring(folder.length());
                    checkRelativePath(relative);
                    if (entry.getSize() > 64L * 1024 * 1024) throw new IOException("An override is too large: " + relative);
                    try (var input = zip.getInputStream(entry)) {
                        files.put(relative, input.readNBytes(64 * 1024 * 1024));
                    }
                }
            }
        }
        return files;
    }

    // ---- install / update --------------------------------------------------------------------------------

    /**
     * The whole one-click install or update for {@code gameVersion}: newest stable pack release, its exact Minecraft and
     * Fabric Loader, the Java that Minecraft release needs, every client file, the overrides, and credits.
     */
    static Result install(MinecraftLauncher launcher, Path minecraftDirectory, String gameVersion,
                          Consumer<String> onOutput) throws Exception {
        if (GameSession.running()) throw new IOException("Close Minecraft before installing or updating the Performance profile.");
        PackVersion version = newestRelease(gameVersion, onOutput);
        Path mrpack = downloadPack(version, onOutput);
        PackIndex index = readIndex(mrpack, gameVersion);
        onOutput.accept(index.name() + " " + index.versionId() + ": Minecraft " + index.minecraft() + ", Fabric Loader "
                + index.fabricLoader() + ", " + index.files().size() + " client files ("
                + index.serverOnly().size() + " server-only files skipped).");

        MinecraftLauncher.VersionCatalog catalog = launcher.fetchVersionCatalog(onOutput);
        MinecraftLauncher.AvailableVersion available = catalog.versions().stream()
                .filter(candidate -> candidate.id().equals(index.minecraft())).findFirst()
                .orElseThrow(() -> new IOException("Mojang does not list Minecraft " + index.minecraft() + "."));
        launcher.installVersionMetadata(minecraftDirectory, available, onOutput);
        MinecraftLauncher.InstalledVersion profile =
                installFabricProfile(minecraftDirectory, index.minecraft(), index.fabricLoader(), onOutput);
        launcher.prepareProfile(minecraftDirectory, profile, onOutput);

        Path instance = instanceDirectory(gameVersion);
        Result result = sync(instance, version, index, readOverrides(mrpack), onOutput);
        try {
            PerformanceState state = PerformanceState.load(instance);
            state.credits.clear();
            state.credits.addAll(credits(instance, index, onOutput));
            state.save(instance);
        } catch (IOException e) {
            onOutput.accept("Could not load the credits from Modrinth (the profile still works): " + e.getMessage());
        }
        onOutput.accept("Performance profile ready: " + result.downloaded() + " downloaded, " + result.kept()
                + " already up to date, " + result.removed() + " removed. Folder: " + instance);
        return result;
    }

    record Result(String packVersion, int downloaded, int kept, int removed, List<String> keptConfigs,
                  List<String> switchedOff, String profileId) {}

    /**
     * Installs the pack's files into {@code instance}, or updates them. On update: files whose sha512 already
     * matches stay as they are (on or off), mods the player switched off stay off in their new version, mods the
     * player added are never touched, and a config the player changed is kept (only an unchanged one is replaced).
     */
    static Result sync(Path instance, PackVersion version, PackIndex index, Map<String, byte[]> overrides,
                       Consumer<String> onOutput) throws IOException, InterruptedException {
        Files.createDirectories(instance);
        PerformanceState old = PerformanceState.load(instance);
        boolean fresh = old.files.isEmpty();
        PerformanceState state = old.copy();
        state.files.clear();
        Set<String> newPaths = new LinkedHashSet<>();
        int downloaded = 0;
        int kept = 0;
        int count = 0;
        for (PackFile file : index.files()) {
            count++;
            newPaths.add(file.path());
            Path target = resolveInside(instance, file.path());
            Path disabled = target.resolveSibling(target.getFileName() + PerformanceMods.DISABLED);
            boolean off = state.disabled.contains(file.key());
            if (matches(target, file.sha512()) || matches(disabled, file.sha512())) {
                kept++;
            } else {
                onOutput.accept("Downloading (" + count + "/" + index.files().size() + ") " + file.path());
                Path destination = off && PerformanceMods.isMod(file.path()) ? disabled : target;
                download(file.url(), destination, file.sha512(), file.sha1(), file.size(), onOutput);
                Files.deleteIfExists(destination.equals(target) ? disabled : target);
                downloaded++;
            }
            state.files.put(file.path(), new PerformanceState.Managed(file.path(), file.sha512(), file.key(), file.projectId()));
        }
        int removed = 0;
        for (PerformanceState.Managed previous : old.files.values()) {
            if (newPaths.contains(previous.path())) continue;
            Path target = resolveInside(instance, previous.path());
            for (Path candidate : List.of(target, target.resolveSibling(target.getFileName() + PerformanceMods.DISABLED))) {
                // Only delete what the pack put there; a file the player swapped in at the same path stays.
                if (matches(candidate, previous.sha512())) {
                    Files.delete(candidate);
                    removed++;
                    onOutput.accept("Removed " + previous.path() + " (no longer in the pack).");
                }
            }
        }
        List<String> keptConfigs = new ArrayList<>();
        Map<String, String> writtenOverrides = new TreeMap<>();
        for (var override : overrides.entrySet()) {
            String relative = override.getKey();
            Path target = resolveInside(instance, relative);
            String packHash = sha512(override.getValue());
            String recorded = old.overrides.get(relative);
            writtenOverrides.put(relative, packHash);
            if (!Files.exists(target)) {
                if (!fresh && recorded != null) {
                    keptConfigs.add(relative + " (you deleted it)");
                    continue;
                }
            } else {
                String current = sha512(target);
                if (current.equals(packHash)) continue;
                if (!fresh && (recorded == null || !current.equals(recorded))) {
                    keptConfigs.add(relative);
                    continue;
                }
            }
            Files.createDirectories(target.getParent());
            Path temporary = Files.createTempFile(target.getParent(), ".vyrn-", ".tmp");
            try {
                Files.write(temporary, override.getValue());
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
        }
        state.overrides.clear();
        state.overrides.putAll(writtenOverrides);
        state.packVersionId = version.id();
        state.packVersion = version.number();
        state.minecraft = index.minecraft();
        state.fabricLoader = index.fabricLoader();
        if (state.memoryGb <= 0) state.memoryGb = DEFAULT_MEMORY_GB;

        List<String> switchedOff = new ArrayList<>();
        if (fresh) switchedOff = switchOffOnlineServices(instance, state, onOutput);
        state.save(instance);
        for (String config : keptConfigs) onOutput.accept("Kept your changed config: " + config);
        return new Result(version.number(), downloaded, kept, removed, List.copyOf(keptConfigs),
                List.copyOf(switchedOff), profileId(index.minecraft(), index.fabricLoader()));
    }

    /** First install only: online-service mods start off when no other mod needs them. */
    static List<String> switchOffOnlineServices(Path instance, PerformanceState state, Consumer<String> onOutput)
            throws IOException {
        List<String> switchedOff = new ArrayList<>();
        List<PerformanceMods.Mod> mods = PerformanceMods.scan(instance, state);
        for (PerformanceMods.Mod mod : mods) {
            if (!mod.enabled() || !ONLINE_SERVICE_PROJECTS.containsKey(mod.projectId())) continue;
            List<PerformanceMods.Mod> needed = PerformanceMods.dependents(mods, mod);
            if (!needed.isEmpty()) {
                onOutput.accept(mod.name() + " stays on: needed by "
                        + String.join(", ", needed.stream().map(PerformanceMods.Mod::name).toList()) + ".");
                continue;
            }
            PerformanceMods.setEnabled(instance, state, mod, false);
            switchedOff.add(mod.name());
            onOutput.accept(mod.name() + " is off by default (online service, nothing needs it). Turn it on in the mod list.");
        }
        return switchedOff;
    }

    // ---- Fabric loader profile ------------------------------------------------------------------------------

    /**
     * Writes Fabric's own launcher profile for exactly this Minecraft + Loader pair (from meta.fabricmc.net) into
     * versions/, under a VYRN Performance id so the Home page does not list it.
     */
    static MinecraftLauncher.InstalledVersion installFabricProfile(Path minecraftDirectory, String minecraft,
                                                                   String loader, Consumer<String> onOutput)
            throws IOException, InterruptedException {
        String id = profileId(minecraft, loader);
        Path directory = minecraftDirectory.resolve("versions").resolve(id);
        Path file = directory.resolve(id + ".json");
        if (!Files.isRegularFile(file)) {
            onOutput.accept("Getting Fabric Loader " + loader + " for Minecraft " + minecraft + " from fabricmc.net...");
            URI uri = URI.create("https://meta.fabricmc.net/v2/versions/loader/" + minecraft + "/" + loader + "/profile/json");
            JsonNode profile = getJson(uri, onOutput);
            if (!(profile instanceof ObjectNode object) || !minecraft.equals(profile.path("inheritsFrom").asText(""))
                    || !profile.path("mainClass").asText("").startsWith("net.fabricmc.")
                    || !profile.path("libraries").toString().contains("net.fabricmc:fabric-loader:" + loader + "\"")) {
                throw new IOException("fabricmc.net returned an unexpected profile for Fabric Loader " + loader + ".");
            }
            object.put("id", id);
            Files.createDirectories(directory);
            Path temporary = Files.createTempFile(directory, id, ".tmp");
            try {
                JSON.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), object);
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
        }
        return new MinecraftLauncher.InstalledVersion(id, "release", file, "Fabric");
    }

    static MinecraftLauncher.InstalledVersion installedProfile(Path minecraftDirectory, PerformanceState state) {
        if (state.minecraft.isEmpty() || state.fabricLoader.isEmpty()) return null;
        String id = profileId(state.minecraft, state.fabricLoader);
        Path file = minecraftDirectory.resolve("versions").resolve(id).resolve(id + ".json");
        return Files.isRegularFile(file) ? new MinecraftLauncher.InstalledVersion(id, "release", file, "Fabric") : null;
    }

    // ---- credits --------------------------------------------------------------------------------------------

    /**
     * Name, authors, license and link for every file of the pack: from Modrinth for Modrinth projects, and from the
     * mod's own fabric.mod.json for files hosted elsewhere.
     */
    static List<Credit> credits(Path instance, PackIndex index, Consumer<String> onOutput)
            throws IOException, InterruptedException {
        Set<String> projectIds = new LinkedHashSet<>();
        for (PackFile file : index.files()) if (!file.projectId().isEmpty()) projectIds.add(file.projectId());
        Map<String, JsonNode> projects = new LinkedHashMap<>();
        Map<String, String> teamAuthors = new LinkedHashMap<>();
        Map<String, String> organizations = new LinkedHashMap<>();
        if (!projectIds.isEmpty()) {
            for (JsonNode project : getJson("v2/projects?ids=" + encode(jsonArray(projectIds)), onOutput)) {
                projects.put(project.path("id").asText(""), project);
            }
            Set<String> teams = new LinkedHashSet<>();
            Set<String> orgs = new LinkedHashSet<>();
            for (JsonNode project : projects.values()) {
                teams.add(project.path("team").asText(""));
                if (project.hasNonNull("organization")) orgs.add(project.path("organization").asText(""));
            }
            teams.remove("");
            orgs.remove("");
            for (JsonNode team : getJson("v2/teams?ids=" + encode(jsonArray(teams)), onOutput)) {
                List<String> names = new ArrayList<>();
                String teamId = "";
                List<JsonNode> members = new ArrayList<>();
                team.forEach(members::add);
                members.sort(Comparator.comparing((JsonNode member) -> !"Owner".equals(member.path("role").asText(""))));
                for (JsonNode member : members) {
                    teamId = member.path("team_id").asText(teamId);
                    names.add(member.path("user").path("username").asText(""));
                }
                teamAuthors.put(teamId, String.join(", ", names.stream().filter(name -> !name.isBlank()).toList()));
            }
            if (!orgs.isEmpty()) {
                for (JsonNode organization : getJson("v3/organizations?ids=" + encode(jsonArray(orgs)), onOutput)) {
                    organizations.put(organization.path("id").asText(""), organization.path("name").asText(""));
                }
            }
        }
        List<Credit> credits = new ArrayList<>();
        for (PackFile file : index.files()) {
            JsonNode project = projects.get(file.projectId());
            if (project != null) {
                String authors = organizations.getOrDefault(project.path("organization").asText(""), "");
                String members = teamAuthors.getOrDefault(project.path("team").asText(""), "");
                if (authors.isBlank()) authors = members;
                else if (!members.isBlank()) authors = authors + " (" + members + ")";
                JsonNode license = project.path("license");
                String licenseName = license.path("id").asText("");
                if (licenseName.startsWith("LicenseRef-") && !license.path("name").asText("").isBlank()) {
                    licenseName = license.path("name").asText();
                }
                credits.add(new Credit(project.path("title").asText(file.path()), authors.isBlank() ? "Unknown" : authors,
                        licenseName.isBlank() ? "Not stated" : licenseName,
                        "https://modrinth.com/project/" + project.path("slug").asText(file.projectId()), file.path()));
            } else {
                credits.add(PerformanceMods.creditFromJar(instance, file.path(), file.url()));
            }
        }
        credits.sort(Comparator.comparing(credit -> credit.name().toLowerCase(Locale.ROOT)));
        return credits;
    }

    private static String jsonArray(Set<String> values) {
        ArrayNode array = JSON.createArrayNode();
        values.forEach(array::add);
        return array.toString();
    }

    // ---- HTTP / hashing ------------------------------------------------------------------------------------------

    private static JsonNode getJson(String relative, Consumer<String> onOutput) throws IOException, InterruptedException {
        return getJson(API.resolve(relative), onOutput);
    }

    private static JsonNode getJson(URI uri, Consumer<String> onOutput) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json").header("User-Agent", USER_AGENT).GET().build();
        HttpResponse<String> response;
        try {
            response = PlatformTls.sendWithRetries(HTTP, request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8), onOutput);
        } catch (IOException e) {
            throw JavaRuntimeManager.explainTlsFailure(uri.toString(), e);
        }
        if (response.statusCode() == 404) throw new IOException(uri.getHost() + " has no such entry: " + uri.getPath());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException(uri.getHost() + " answered HTTP " + response.statusCode() + ".");
        }
        return JSON.readTree(response.body());
    }

    /** Downloads to a temporary file next to {@code target}, checks size and hashes, then moves it into place. */
    private static void download(String url, Path target, String sha512, String sha1, long size, Consumer<String> onOutput)
            throws IOException, InterruptedException {
        if (!allowedDownload(url)) throw new IOException("Refusing a download from " + url);
        Files.createDirectories(target.getParent());
        Path temporary = Files.createTempFile(target.getParent(), ".vyrn-", ".part");
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(5))
                    .header("User-Agent", USER_AGENT).GET().build();
            HttpResponse<Path> response;
            try {
                response = PlatformTls.sendWithRetries(HTTP, request,
                        HttpResponse.BodyHandlers.ofFile(temporary), onOutput);
            } catch (IOException e) {
                throw JavaRuntimeManager.explainTlsFailure(url, e);
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IOException("Download failed (HTTP " + response.statusCode() + "): " + url);
            }
            if (size >= 0 && Files.size(temporary) != size) {
                throw new IOException("Downloaded file has the wrong size: " + target.getFileName());
            }
            if (!sha512.equalsIgnoreCase(sha512(temporary))) {
                throw new IOException("Downloaded file failed its sha512 check: " + target.getFileName());
            }
            if (!sha1.isEmpty() && !sha1.equalsIgnoreCase(hash(temporary, "SHA-1"))) {
                throw new IOException("Downloaded file failed its sha1 check: " + target.getFileName());
            }
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            DownloadStats.addBytes(Files.size(target));
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static boolean matches(Path file, String sha512) throws IOException {
        return Files.isRegularFile(file) && sha512.equalsIgnoreCase(sha512(file));
    }

    static String sha512(Path file) throws IOException {
        return hash(file, "SHA-512");
    }

    static String sha512(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hash(Path file, String algorithm) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            try (var input = Files.newInputStream(file)) {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
