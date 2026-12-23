package com.vyran.mod;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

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
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

/** Modrinth search and downloads for the in-game browser. Every call blocks: run them off the render thread. */
public final class Modrinth {
    private static final String API = "https://api.modrinth.com/v2";
    private static final String FABRIC_API = "P7dR8mSH";
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();

    public enum Kind {
        MOD("mod", "fabric"), PACK("resourcepack", "minecraft");
        final String type, loader;
        Kind(String type, String loader) { this.type = type; this.loader = loader; }
    }

    public record Hit(String id, String slug, String title, String author, String description, long downloads) {}

    private Modrinth() {}

    public static String gameVersion() {
        return FabricLoader.getInstance().getModContainer("minecraft")
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("26.4");
    }

    /**
     * Where downloaded mods go. Under the VYRAN launcher that is user-mods/&lt;version&gt; (the launcher loads it for
     * that version only, since game/ is shared by every version); anywhere else it is the normal mods folder.
     */
    public static Path modsDir() {
        for (String p : System.getProperty("fabric.addMods", "").split(java.io.File.pathSeparator)) {
            if (p.replace('\\', '/').contains("/user-mods/")) return Path.of(p);
        }
        return FabricLoader.getInstance().getGameDir().resolve("mods");
    }

    public static List<Hit> search(Kind kind, String query, int offset, int limit) throws IOException {
        String facets = "[[\"project_type:" + kind.type + "\"],[\"versions:" + gameVersion() + "\"]"
                + (kind == Kind.MOD ? ",[\"categories:fabric\"]" : "") + "]";
        String url = API + "/search?limit=" + limit + "&offset=" + offset
                + "&index=" + (query.isBlank() ? "downloads" : "relevance")
                + "&query=" + enc(query) + "&facets=" + enc(facets);
        List<Hit> hits = new ArrayList<>();
        for (JsonElement e : get(url).getAsJsonObject().getAsJsonArray("hits")) {
            JsonObject o = e.getAsJsonObject();
            hits.add(new Hit(str(o, "project_id"), str(o, "slug"), str(o, "title"), str(o, "author"),
                    str(o, "description"), o.has("downloads") ? o.get("downloads").getAsLong() : 0));
        }
        return hits;
    }

    /** True when the mod is already running (a Boost mod, or one installed earlier). */
    public static boolean loaded(Hit hit) {
        FabricLoader f = FabricLoader.getInstance();
        return f.isModLoaded(hit.slug()) || f.isModLoaded(hit.slug().replace('-', '_'));
    }

    // ------------------------------------------------------------ installed list (projectId=filename)

    private static Path manifest(Kind kind) {
        Path dir = kind == Kind.MOD ? modsDir() : net.minecraft.client.Minecraft.getInstance().getResourcePackDirectory();
        return dir.resolve(".vyran-installed.properties");
    }

    public static synchronized Properties installed(Kind kind) {
        Properties p = new Properties();
        try (var in = Files.newInputStream(manifest(kind))) {
            p.load(in);
        } catch (IOException ignored) {
        }
        return p;
    }

    private static synchronized void saveInstalled(Kind kind, Properties p) throws IOException {
        Files.createDirectories(manifest(kind).getParent());
        try (var out = Files.newOutputStream(manifest(kind))) {
            p.store(out, "Installed from VYRAN's in-game browser");
        }
    }

    /**
     * Downloads the newest build of {@code projectId} for this game version, plus the mods it requires.
     * Returns the file name of the project itself.
     */
    public static String install(Kind kind, String projectId) throws IOException {
        Path dir = kind == Kind.MOD ? modsDir() : net.minecraft.client.Minecraft.getInstance().getResourcePackDirectory();
        Files.createDirectories(dir);
        return install(kind, projectId, dir, new HashSet<>());
    }

    private static String install(Kind kind, String projectId, Path dir, Set<String> seen) throws IOException {
        if (!seen.add(projectId)) return null;
        String url = API + "/project/" + projectId + "/version?loaders=" + enc("[\"" + kind.loader + "\"]")
                + "&game_versions=" + enc("[\"" + gameVersion() + "\"]");
        JsonArray versions = get(url).getAsJsonArray();
        if (versions.isEmpty()) throw new IOException("No build for Minecraft " + gameVersion());
        JsonObject version = versions.get(0).getAsJsonObject();
        JsonObject file = null;
        for (JsonElement f : version.getAsJsonArray("files")) {
            if (file == null || f.getAsJsonObject().get("primary").getAsBoolean()) file = f.getAsJsonObject();
        }
        if (file == null) throw new IOException("That build has no files");
        String name = Path.of(str(file, "filename")).getFileName().toString();

        Path tmp = dir.resolve(name + ".part");
        HttpResponse<Path> r;
        try {
            r = HTTP.send(request(str(file, "url")), HttpResponse.BodyHandlers.ofFile(tmp));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Cancelled");
        }
        if (r.statusCode() != 200) {
            Files.deleteIfExists(tmp);
            throw new IOException("Download failed (HTTP " + r.statusCode() + ")");
        }
        Files.move(tmp, dir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
        Properties p = installed(kind);
        p.setProperty(projectId, name);
        saveInstalled(kind, p);

        if (kind == Kind.MOD && version.has("dependencies")) {
            for (JsonElement d : version.getAsJsonArray("dependencies")) {
                JsonObject dep = d.getAsJsonObject();
                String id = str(dep, "project_id");
                if (!"required".equals(str(dep, "dependency_type")) || id.isEmpty() || FABRIC_API.equals(id)) continue;
                if (installed(kind).containsKey(id)) continue;
                JsonObject project = get(API + "/project/" + id).getAsJsonObject();
                String slug = str(project, "slug");
                if (FabricLoader.getInstance().isModLoaded(slug) || FabricLoader.getInstance().isModLoaded(slug.replace('-', '_'))) continue;
                install(kind, id, dir, seen);
            }
        }
        return name;
    }

    /** Takes a downloaded mod out. A running game keeps its jars open, so the launcher deletes what is left next start. */
    public static void uninstall(Kind kind, String projectId) throws IOException {
        Properties p = installed(kind);
        String name = p.getProperty(projectId);
        if (name == null) return;
        p.remove(projectId);
        saveInstalled(kind, p);
        Path dir = manifest(kind).getParent();
        try {
            Files.deleteIfExists(dir.resolve(name));
        } catch (IOException inUse) {
            Files.writeString(dir.resolve(".vyran-remove.txt"), name + "\n", StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        }
    }

    private static JsonElement get(String url) throws IOException {
        try {
            HttpResponse<String> r = HTTP.send(request(url), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) throw new IOException("Modrinth answered HTTP " + r.statusCode());
            return JsonParser.parseString(r.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Cancelled");
        }
    }

    private static HttpRequest request(String url) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60))
                .header("User-Agent", "VYRAN-client/2.0 (in-game browser)").build();
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }
}
