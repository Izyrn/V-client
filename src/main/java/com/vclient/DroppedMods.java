package com.vclient;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Mods and modpacks the player drops on the Boost tab.
 * A mod goes to user-mods/&lt;version&gt;, next to the ones downloaded in game, and runs together with the Boost mods.
 * A Modrinth pack goes to packs/&lt;name&gt; and runs with the Boost mods too, minus those that clash with it. When that
 * combination does not start, the pack runs without the Boost mods from then on.
 */
final class DroppedMods {
    private static final String API = "https://api.modrinth.com/v2";
    private static final String FABRIC_API = "P7dR8mSH";
    private static final String PACK_FILE = "vyran-pack.json";
    private static final String REMOVED = ".vyran-removed";
    private static final String REMOVE_LIST = ".vyran-remove.txt";
    /** The only hosts the .mrpack format allows. */
    private static final Set<String> PACK_HOSTS = Set.of("cdn.modrinth.com", "github.com", "raw.githubusercontent.com", "gitlab.com");

    /** {@code boost}: the Boost mods run along with it. */
    record Pack(Path dir, String name, String game, boolean on, boolean boost) {
        Path mods() {
            return dir.resolve("mods");
        }
    }

    /** What happened to one dropped file. {@code game} is the version to play now, or null to leave it. */
    record Result(boolean ok, String message, String game) {}

    private final Path root;
    private final Consumer<String> log;

    DroppedMods(Path root, Consumer<String> log) {
        this.root = root;
        this.log = log;
    }

    /** True for files worth taking: mods, packs, and folders or zips that may hold them. */
    static boolean accepts(Path p) {
        String n = p.getFileName() == null ? "" : p.getFileName().toString().toLowerCase();
        return n.endsWith(".jar") || n.endsWith(".mrpack") || n.endsWith(".zip") || Files.isDirectory(p);
    }

    /** Adds every dropped file; mods go to {@code game}, packs bring their own version. Blocks: call it off the UI thread. */
    synchronized List<Result> add(List<Path> files, String game, List<String> knownVersions, Consumer<String> status) {
        List<Result> out = addAll(files, game, knownVersions, status);
        for (Result r : out) log.accept("Mods: " + r.message());
        return out;
    }

    private List<Result> addAll(List<Path> files, String game, List<String> knownVersions, Consumer<String> status) {
        List<Result> out = new ArrayList<>();
        for (Path file : files) {
            String name = String.valueOf(file.getFileName());
            status.accept("Adding " + name + "...");
            try {
                addOne(file, game, knownVersions, status, out);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return out;
            } catch (Exception e) {
                String why = e.getMessage() == null ? e.toString() : e.getMessage();
                out.add(new Result(false, name + ": " + why, null));
            }
        }
        return out;
    }

    private void addOne(Path file, String game, List<String> known, Consumer<String> status, List<Result> out)
            throws IOException, InterruptedException {
        String lower = file.getFileName().toString().toLowerCase();
        if (Files.isDirectory(file)) {
            List<Path> inside = new ArrayList<>();
            for (Path dir : List.of(file, file.resolve("mods"))) {
                if (!Files.isDirectory(dir)) continue;
                try (Stream<Path> s = Files.list(dir)) {
                    s.filter(p -> Files.isRegularFile(p) && accepts(p)).sorted().forEach(inside::add);
                }
            }
            if (inside.isEmpty()) throw new IOException("there are no mods in this folder");
            out.addAll(addAll(inside, game, known, status));
        } else if (lower.endsWith(".jar")) {
            out.add(new Result(true, addMod(file, game), null));
        } else if (lower.endsWith(".mrpack") || lower.endsWith(".zip")) {
            try (ZipFile zip = new ZipFile(file.toFile())) {
                if (zip.getEntry("modrinth.index.json") != null) out.add(addPack(zip, known, status));
                else if (isCurseForge(zip)) throw new IOException("this is a CurseForge pack. CurseForge does not let other "
                        + "launchers download its mods, so get the pack's Modrinth version (.mrpack)");
                else addZippedMods(zip, game, known, status, out);
            } catch (java.util.zip.ZipException e) {
                throw new IOException("the file is damaged or did not finish downloading", e);
            }
        } else {
            throw new IOException("drop a .jar mod or a .mrpack modpack");
        }
    }

    // ------------------------------------------------------------ single mods

    Path userMods(String game) {
        return root.resolve("user-mods").resolve(game);
    }

    private String addMod(Path file, String game) throws IOException, InterruptedException {
        ModJar jar = ModJar.read(file);
        String label = jar.own().name();
        Path dir = userMods(game);
        Files.createDirectories(dir);
        JsonNode version = null;
        String lookup = API + "/version_file/" + Http.sha1(file);
        try {
            version = Http.getJson(lookup + "?algorithm=sha1");
        } catch (IOException notOnModrinthOrOffline) {
            log.accept("Mods: " + label + " was not found on Modrinth, using the file as it is");
        }

        String note = "";
        boolean accepts = jar.accepts("minecraft", game);
        // Some mods never say which Minecraft they are for and crash on the wrong one. Modrinth knows.
        boolean listed = version == null;
        if (version != null) for (JsonNode v : version.path("game_versions")) listed |= v.asText().equals(game);
        JsonNode right = null;
        if (!accepts || !listed) {
            if (version != null) {
                try {
                    ObjectNode body = Http.JSON.createObjectNode();
                    body.putArray("loaders").add("fabric");
                    body.putArray("game_versions").add(game);
                    right = Http.postJson(lookup + "/update?algorithm=sha1", body);
                } catch (Http.HttpError none) {
                    // handled below
                }
            }
        }
        if (right == null) {
            if (!accepts) {
                throw new IOException(label + " is not for Minecraft " + game + " (it needs "
                        + String.join(" or ", jar.own().depends().getOrDefault("minecraft", List.of("another version")))
                        + "). Pick that version on the Play tab, then drop it again");
            }
            place(file, file.getFileName().toString(), dir);
            if (!listed) note = " (it is not listed for " + game + ", so take it out again if the game crashes)";
        } else {
            download(right, dir);
            version = right;
            note = " (your file was for another version, so VYRANS got the " + game + " build)";
        }
        List<String> extra = new ArrayList<>();
        if (version != null) addDependencies(version, game, dir, new HashSet<>(Set.of(version.path("project_id").asText())), extra);
        if (!extra.isEmpty()) note += ", with " + String.join(", ", extra) + " which it needs";

        // Anything still missing stops the game from starting, so say so now.
        List<ModJar> all = new ArrayList<>(jars(dir));
        Path boost = root.resolve("boost-mods").resolve(game);
        if (Files.isDirectory(boost)) {
            all.addAll(jars(boost));
            for (ModJar mine : jars(dir)) {
                if (!mine.own().id().equals(jar.own().id())) continue;
                for (var dep : mine.own().depends().entrySet()) {
                    if (Set.of("minecraft", "java", "fabricloader").contains(dep.getKey())) continue;
                    if (!ModJar.provided(all, dep.getKey(), List.of())) note += ". It also needs \"" + dep.getKey() + "\": drop that mod too";
                }
            }
        }
        return label + " added to " + game + note;
    }

    private void addDependencies(JsonNode version, String game, Path dir, Set<String> seen, List<String> added)
            throws IOException, InterruptedException {
        for (JsonNode dep : version.path("dependencies")) {
            String project = dep.path("project_id").asText("");
            if (!"required".equals(dep.path("dependency_type").asText()) || project.isEmpty() || project.equals("null")
                    || project.equals(FABRIC_API) || !seen.add(project)) continue;
            JsonNode pick = null;
            for (JsonNode v : Http.getJson(API + "/project/" + GameInstaller.encode(project) + "/version?loaders="
                    + GameInstaller.encode("[\"fabric\"]") + "&game_versions=" + GameInstaller.encode("[\"" + game + "\"]"))) {
                if ("release".equals(v.path("version_type").asText())) { pick = v; break; }
                if (pick == null) pick = v;
            }
            if (pick == null) {
                log.accept("Mods: dependency " + project + " has no build for " + game);
                continue;
            }
            added.add(download(pick, dir).own().name());
            addDependencies(pick, game, dir, seen, added);
        }
    }

    /** Downloads the main file of a Modrinth version into {@code dir}. */
    private ModJar download(JsonNode version, Path dir) throws IOException, InterruptedException {
        JsonNode file = version.path("files").path(0);
        for (JsonNode f : version.path("files")) if (f.path("primary").asBoolean()) file = f;
        String name = fileName(file.path("filename").asText());
        Path tmp = Files.createTempDirectory("vyran-mod");
        try {
            Path jar = tmp.resolve(name);
            Http.download(file.path("url").asText(), jar, file.path("hashes").path("sha1").asText(""));
            return place(jar, name, dir);
        } finally {
            deleteTree(tmp);
        }
    }

    /** Copies a mod into {@code dir}, replacing any other version of the same mod there. */
    private ModJar place(Path source, String name, Path dir) throws IOException {
        ModJar jar = ModJar.read(source);
        Path target = dir.resolve(name);
        if (!Files.exists(target) || !Http.sha1(source).equals(Http.sha1(target))) {
            Path part = dir.resolve(name + ".part");
            Files.copy(source, part, StandardCopyOption.REPLACE_EXISTING);
            try {
                Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException inUse) {
                Files.deleteIfExists(part);
                throw new IOException("Minecraft is using the old copy. Close the game, then drop it again", inUse);
            }
        }
        // It may have been queued for deletion earlier; it is wanted again now.
        Path list = dir.resolve(REMOVE_LIST);
        if (Files.isRegularFile(list)) {
            List<String> names = new ArrayList<>(Files.readAllLines(list));
            if (names.removeIf(n -> n.trim().equals(name))) Files.write(list, names);
        }
        for (ModJar old : jars(dir)) {
            if (old.own().id().equals(jar.own().id()) && !old.file().equals(target)) removeMod(old.file());
        }
        return jar;
    }

    /** The player's own mods for {@code game}, without the ones waiting to be deleted. */
    List<ModJar> mods(String game) {
        return jars(userMods(game));
    }

    /** Takes a mod out. A running game keeps its jars open; those are deleted at the next start. */
    synchronized void removeMod(Path jar) throws IOException {
        Path dir = jar.getParent();
        String name = jar.getFileName().toString();
        Path installed = dir.resolve(".vyran-installed.properties"); // the in-game browser's list
        if (Files.isRegularFile(installed)) {
            Properties p = new Properties();
            try (InputStream in = Files.newInputStream(installed)) {
                p.load(in);
            }
            if (p.values().removeIf(name::equals)) {
                try (var o = Files.newOutputStream(installed)) {
                    p.store(o, "Installed from VYRANS's in-game browser");
                }
            }
        }
        try {
            Files.deleteIfExists(jar);
        } catch (IOException inUse) {
            Files.writeString(dir.resolve(REMOVE_LIST), name + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }

    // ------------------------------------------------------------ packs

    /** Installed packs, by name. */
    List<Pack> packs() {
        List<Pack> out = new ArrayList<>();
        Path dir = root.resolve("packs");
        if (!Files.isDirectory(dir)) return out;
        try (Stream<Path> s = Files.list(dir)) {
            for (Path p : (Iterable<Path>) s.sorted()::iterator) {
                Path f = p.resolve(PACK_FILE);
                if (!Files.isRegularFile(f) || Files.exists(p.resolve(REMOVED))) continue;
                JsonNode n = Http.JSON.readTree(Files.readString(f));
                out.add(new Pack(p, n.path("name").asText(), n.path("game").asText(), n.path("on").asBoolean(),
                        n.path("boost").asBoolean(boostByDefault(n.path("game").asText()))));
            }
        } catch (IOException e) {
            log.accept("Mods: could not read the pack list: " + e.getMessage());
        }
        return out;
    }

    Pack activePack(String game) {
        return packs().stream().filter(p -> p.on() && p.game().equals(game)).findFirst().orElse(null);
    }

    /** Turns a pack on or off. Only one pack per Minecraft version is on at a time. */
    synchronized void setOn(Pack pack, boolean on) throws IOException {
        if (on) for (Pack p : packs()) if (p.on() && p.game().equals(pack.game())) save(p, false, p.boost());
        save(pack, on, pack.boost());
    }

    /** Runs a pack on its own from now on, for when it does not start together with the Boost mods. */
    synchronized void withoutBoost(Pack pack) throws IOException {
        save(pack, pack.on(), false);
    }

    /** Only where the VYRAN mod reports whether the game loaded; elsewhere a clash could not be noticed and undone. */
    private static boolean boostByDefault(String game) {
        return GameInstaller.vyranModSupports(game);
    }

    private static void save(Pack p, boolean on, boolean boost) throws IOException {
        Files.writeString(p.dir().resolve(PACK_FILE), Http.JSON.createObjectNode().put("name", p.name())
                .put("game", p.game()).put("on", on).put("boost", boost).toPrettyString());
    }

    synchronized void removePack(Pack pack) throws IOException {
        Files.writeString(pack.dir().resolve(REMOVED), "");
        deleteTree(pack.dir());
    }

    /** Finishes removing packs whose files a running game still had open. */
    synchronized void finishRemovals() {
        Path dir = root.resolve("packs");
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(p -> Files.exists(p.resolve(REMOVED))).toList().forEach(DroppedMods::deleteTree);
        } catch (IOException ignored) {
        }
    }

    private Result addPack(ZipFile zip, List<String> known, Consumer<String> status) throws IOException, InterruptedException {
        JsonNode index;
        try (InputStream in = zip.getInputStream(zip.getEntry("modrinth.index.json"))) {
            index = Http.JSON.readTree(in);
        }
        String name = index.path("name").asText("Modpack");
        JsonNode needs = index.path("dependencies");
        String game = needs.path("minecraft").asText();
        if (!needs.has("fabric-loader")) {
            String other = needs.has("neoforge") ? "NeoForge" : needs.has("forge") ? "Forge" : needs.has("quilt-loader") ? "Quilt" : "no mod loader";
            throw new IOException(name + " is made for " + other + ", and VYRANS runs Fabric packs. Look for its Fabric version");
        }
        if (!game.matches("[A-Za-z0-9._-]+") || (!known.isEmpty() && !known.contains(game))) {
            throw new IOException(name + " needs Minecraft " + game + ", which VYRANS cannot run");
        }

        String slug = (name + "-" + game).toLowerCase().replaceAll("[^a-z0-9.]+", "-").replaceAll("^[-.]+|[-.]+$", "");
        Path dir = root.resolve("packs").resolve(slug);
        Path modsDir = dir.resolve("mods");
        Path gameDir = root.resolve("game");
        Files.createDirectories(modsDir);
        Files.deleteIfExists(dir.resolve(REMOVED));
        // Written again once everything is in place, so half a pack is never launched.
        Files.deleteIfExists(dir.resolve(PACK_FILE));

        Map<Path, JsonNode> downloads = new LinkedHashMap<>();
        Set<String> wanted = new HashSet<>();
        int kept = 0;
        for (JsonNode f : index.path("files")) {
            if ("unsupported".equals(f.path("env").path("client").asText())) continue;
            Path target = target(f.path("path").asText(), modsDir, gameDir);
            if (target == null) continue;
            if (target.startsWith(modsDir)) wanted.add(target.getFileName().toString());
            else if (Files.exists(target)) { kept++; continue; }
            downloads.put(target, f);
        }

        ExecutorService pool = Executors.newFixedThreadPool(6, r -> {
            Thread t = new Thread(r, "vyran-pack");
            t.setDaemon(true);
            return t;
        });
        try {
            List<Future<?>> jobs = new ArrayList<>();
            for (var e : downloads.entrySet()) {
                jobs.add(pool.submit(() -> {
                    fetch(e.getValue(), e.getKey());
                    return null;
                }));
            }
            for (int i = 0; i < jobs.size(); i++) {
                status.accept("Downloading " + name + ": " + i + " of " + jobs.size());
                try {
                    jobs.get(i).get();
                } catch (ExecutionException e) {
                    throw new IOException("could not download all of " + name + " (" + e.getCause().getMessage()
                            + "). Drop it again to continue", e.getCause());
                }
            }
        } finally {
            pool.shutdownNow();
        }

        // The client's own overrides win over the shared ones; neither replaces a file the player already has.
        Set<Path> written = new HashSet<>();
        for (String prefix : List.of("client-overrides/", "overrides/")) {
            for (ZipEntry e : (Iterable<ZipEntry>) zip.stream().map(z -> (ZipEntry) z)::iterator) {
                if (e.isDirectory() || !e.getName().startsWith(prefix)) continue;
                Path target = target(e.getName().substring(prefix.length()), modsDir, gameDir);
                if (target == null || written.contains(target)) continue;
                boolean mod = target.startsWith(modsDir);
                if (mod) wanted.add(target.getFileName().toString());
                else if (Files.exists(target)) { kept++; continue; }
                Files.createDirectories(target.getParent());
                try (InputStream in = zip.getInputStream(e)) {
                    if (mod && Files.exists(target)) {
                        byte[] bytes = in.readAllBytes();
                        if (!java.util.Arrays.equals(bytes, Files.readAllBytes(target))) Files.write(target, bytes);
                    } else {
                        Files.copy(in, target);
                    }
                }
                written.add(target);
            }
        }
        // An older version of the same pack leaves jars behind.
        try (Stream<Path> s = Files.list(modsDir)) {
            for (Path old : s.filter(p -> !wanted.contains(p.getFileName().toString())).toList()) Files.delete(old);
        } catch (java.nio.file.FileSystemException inUse) {
            throw new IOException("Minecraft is using the old version of " + name + ". Close the game, then drop it again", inUse);
        }
        if (kept > 0) log.accept("Mods: " + name + ": kept " + kept + " settings or resource files you already had");
        setOn(new Pack(dir, name, game, true, boostByDefault(game)), true);
        return new Result(true, name + " is ready (" + wanted.size() + " mods). Press Launch on the Play tab to play it on " + game, game);
    }

    private static void fetch(JsonNode file, Path target) throws IOException, InterruptedException {
        IOException last = new IOException("no allowed download link for " + target.getFileName());
        for (JsonNode link : file.path("downloads")) {
            URI uri = URI.create(link.asText());
            if (!"https".equals(uri.getScheme()) || !PACK_HOSTS.contains(uri.getHost())) continue;
            try {
                Http.download(link.asText(), target, file.path("hashes").path("sha1").asText(""));
                return;
            } catch (IOException e) {
                last = e;
            }
        }
        throw last;
    }

    /** Where a pack's file goes: mods to the pack's own folder, the rest to the game folder. Null: skip it. */
    private static Path target(String path, Path modsDir, Path gameDir) throws IOException {
        String p = path.replace('\\', '/');
        if (p.startsWith("mods/")) return p.toLowerCase().endsWith(".jar") ? modsDir.resolve(fileName(p)) : null;
        Path out;
        try {
            out = gameDir.resolve(p).normalize();
        } catch (java.nio.file.InvalidPathException e) {
            throw new IOException("the pack contains an invalid file name: " + path);
        }
        if (!out.startsWith(gameDir) || out.equals(gameDir)) throw new IOException("the pack tries to write outside the game folder");
        return out;
    }

    // ------------------------------------------------------------ zips of mods

    private static boolean isCurseForge(ZipFile zip) throws IOException {
        ZipEntry e = zip.getEntry("manifest.json");
        if (e == null) return false;
        try (InputStream in = zip.getInputStream(e)) {
            return "minecraftModpack".equals(Http.JSON.readTree(in).path("manifestType").asText());
        } catch (com.fasterxml.jackson.core.JsonProcessingException notOurs) {
            return false;
        }
    }

    private void addZippedMods(ZipFile zip, String game, List<String> known, Consumer<String> status, List<Result> out)
            throws IOException {
        if (zip.getEntry("fabric.mod.json") != null) throw new IOException("this is a mod saved as .zip. Rename it to .jar and drop it again");
        List<? extends ZipEntry> jars = zip.stream().filter(e -> !e.isDirectory() && e.getName().toLowerCase().endsWith(".jar")).toList();
        if (jars.isEmpty()) throw new IOException(zip.getEntry("pack.mcmeta") != null
                ? "this is a resource pack, not a mod. Add it in the game under Options > Resource Packs" : "there are no mods in this zip");
        Path tmp = Files.createTempDirectory("vyran-zip");
        try {
            List<Path> files = new ArrayList<>();
            for (ZipEntry e : jars) {
                Path f = tmp.resolve(fileName(e.getName()));
                try (InputStream in = zip.getInputStream(e)) {
                    Files.copy(in, f, StandardCopyOption.REPLACE_EXISTING);
                }
                if (!files.contains(f)) files.add(f);
            }
            out.addAll(addAll(files, game, known, status));
        } finally {
            deleteTree(tmp);
        }
    }

    // ------------------------------------------------------------ launching

    /** The fabric.addMods value for one launch: the base mods, the pack and the player's own, minus what clashes. */
    String addMods(Path baseDir, Pack pack, String game) throws IOException {
        List<ModJar> mine = mods(game);
        List<ModJar> chosen = new ArrayList<>(mine);
        List<String> entries = new ArrayList<>();
        if (pack != null) {
            List<ModJar> packJars = jars(pack.mods());
            entries.add(without(pack.mods(), ModJar.clashing(packJars, mine), pack.dir().resolve("active-mods.txt")));
            chosen.addAll(packJars);
        }
        if (!chosen.isEmpty()) {
            entries.add(0, without(baseDir, ModJar.clashing(jars(baseDir), chosen), baseDir.resolve(".vyran-active.txt")));
        } else {
            entries.add(0, baseDir.toString());
        }
        entries.add(userMods(game).toString());
        return String.join(java.io.File.pathSeparator, entries);
    }

    /** {@code dir} itself, or an @list of its jars when some have to stay out. */
    private String without(Path dir, Set<Path> out, Path list) throws IOException {
        if (out.isEmpty()) return dir.toString();
        List<String> lines = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(p -> p.toString().endsWith(".jar") && !out.contains(p)).sorted().forEach(p -> lines.add(p.toString()));
        }
        Files.write(list, lines);
        for (Path p : out) log.accept("Mods: " + p.getFileName() + " is off this time, because of the mods you added");
        return "@" + list;
    }

    /** The oldest Java that is at least {@code major} and that every added mod accepts. */
    int javaFor(int major, Pack pack, String game) {
        List<ModJar> chosen = new ArrayList<>(mods(game));
        if (pack != null) chosen.addAll(jars(pack.mods()));
        for (int v : new int[]{major, 21, 25}) {
            if (v >= major && chosen.stream().allMatch(j -> j.accepts("java", String.valueOf(v)))) return v;
        }
        return major;
    }

    // ------------------------------------------------------------ files

    /** Every Fabric mod directly in {@code dir}, skipping what is not one and what is waiting to be deleted. */
    static List<ModJar> jars(Path dir) {
        List<ModJar> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) return out;
        try (Stream<Path> s = Files.list(dir)) {
            Path list = dir.resolve(REMOVE_LIST);
            Set<String> leaving = new HashSet<>(Files.isRegularFile(list) ? Files.readAllLines(list) : List.of());
            for (Path p : s.filter(f -> f.toString().endsWith(".jar") && !leaving.contains(f.getFileName().toString()))
                    .sorted(Comparator.comparing(f -> f.getFileName().toString().toLowerCase())).toList()) {
                try {
                    out.add(ModJar.read(p));
                } catch (IOException notAMod) {
                    // Fabric skips it as well
                }
            }
        } catch (IOException ignored) {
        }
        return out;
    }

    private static String fileName(String path) throws IOException {
        String name = path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1);
        if (name.isBlank() || name.startsWith(".") || name.matches(".*[:*?\"<>|].*")) throw new IOException("bad file name: " + path);
        return name;
    }

    private static void deleteTree(Path dir) {
        try (Stream<Path> s = Files.walk(dir)) {
            // The removal marker goes last, so a pack that is still open gets finished at the next start.
            List<Path> all = s.sorted(Comparator.reverseOrder()).toList();
            boolean clean = true;
            for (Path p : all) {
                if (p.equals(dir) || p.equals(dir.resolve(REMOVED))) continue;
                try {
                    Files.delete(p);
                } catch (IOException inUse) {
                    clean = false;
                }
            }
            if (clean) {
                Files.deleteIfExists(dir.resolve(REMOVED));
                Files.delete(dir);
            }
        } catch (IOException ignored) {
        }
    }
}
