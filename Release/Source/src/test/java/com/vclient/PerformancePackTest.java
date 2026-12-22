package com.vclient;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PerformancePackTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path instance;

    @Test
    void rejectsPathsThatLeaveTheInstance() {
        for (String bad : List.of("../evil.jar", "mods/../../evil.jar", "/etc/passwd", "C:/Windows/evil.dll",
                "mods\\evil.jar", "mods//x.jar", "mods/./x.jar", "", "vyrn-performance.json", "mods/x.jar ")) {
            assertThrows(IOException.class, () -> PerformancePack.resolveInside(instance, bad), bad);
        }
    }

    @Test
    void acceptsNormalPackPaths() throws IOException {
        assertEquals(instance.resolve("mods").resolve("sodium.jar").toAbsolutePath().normalize(),
                PerformancePack.resolveInside(instance, "mods/sodium.jar"));
        PerformancePack.resolveInside(instance, "config/fabric_loader_dependencies.json");
        PerformancePack.resolveInside(instance, "mods/wWaypoints 0.9.2 Fabric 1.21.11.jar");
    }

    @Test
    void onlyMrpackHostsAreAllowed() {
        assertTrue(PerformancePack.allowedDownload("https://cdn.modrinth.com/data/AANobbMI/versions/x/sodium.jar"));
        assertTrue(PerformancePack.allowedDownload("https://github.com/Polyfrost/AutoText/releases/download/0.1.2/a.jar"));
        assertFalse(PerformancePack.allowedDownload("http://cdn.modrinth.com/data/x.jar"));
        assertFalse(PerformancePack.allowedDownload("https://evil.example/x.jar"));
        assertFalse(PerformancePack.allowedDownload("https://cdn.modrinth.com.evil.example/x.jar"));
    }

    @Test
    void parsesTheIndexAndSkipsServerOnlyFiles() throws IOException {
        PerformancePack.PackIndex index = PerformancePack.parseIndex(index("1.21.11", "0.20.1", ""), "1.21.11");
        assertEquals("1.21.11", index.minecraft());
        assertEquals("0.20.1", index.fabricLoader());
        assertEquals(List.of("mods/sodium.jar", "mods/autotext.jar"), index.files().stream().map(PerformancePack.PackFile::path).toList());
        assertEquals(List.of("mods/servercore.jar"), index.serverOnly());
        assertEquals("AANobbMI", index.files().getFirst().projectId());
        assertEquals("AANobbMI", index.files().getFirst().key());
        assertEquals("file:autotext", index.files().get(1).key());
    }

    @Test
    void refusesAPackForAnotherVersionOrLoader() {
        assertThrows(IOException.class, () -> PerformancePack.parseIndex(index("1.21.10", "0.20.1", ""), "1.21.11"));
        assertThrows(IOException.class, () -> PerformancePack.parseIndex(index("1.21.11", "0.20.1", "forge"), "1.21.11"));
    }

    @Test
    void picksTheNewestStableReleaseForExactlyThatVersion() throws IOException {
        String sha = "a".repeat(128);
        JsonNode versions = JSON.readTree("""
                [
                 {"id":"old","version_number":"v1","version_type":"release","loaders":["fabric"],"game_versions":["1.21.11"],
                  "date_published":"2026-01-01T00:00:00Z","files":[{"filename":"a.mrpack","primary":true,"url":"https://cdn.modrinth.com/a.mrpack","hashes":{"sha512":"%s"}}]},
                 {"id":"beta","version_number":"v3","version_type":"beta","loaders":["fabric"],"game_versions":["1.21.11"],
                  "date_published":"2026-03-01T00:00:00Z","files":[{"filename":"b.mrpack","primary":true,"url":"https://cdn.modrinth.com/b.mrpack","hashes":{"sha512":"%s"}}]},
                 {"id":"mixed","version_number":"v4","version_type":"release","loaders":["fabric"],"game_versions":["1.21.10","1.21.11"],
                  "date_published":"2026-04-01T00:00:00Z","files":[{"filename":"c.mrpack","primary":true,"url":"https://cdn.modrinth.com/c.mrpack","hashes":{"sha512":"%s"}}]},
                 {"id":"new","version_number":"v2","version_type":"release","loaders":["fabric"],"game_versions":["1.21.11"],
                  "date_published":"2026-02-01T00:00:00Z","files":[{"filename":"d.mrpack","primary":true,"url":"https://cdn.modrinth.com/d.mrpack","hashes":{"sha512":"%s"}}]}
                ]""".formatted(sha, sha, sha, sha));
        assertEquals("new", PerformancePack.pickNewestRelease(versions, "1.21.11").id());
        assertNull(PerformancePack.pickNewestRelease(versions, "1.20.1"));
    }

    @Test
    void updateKeepsTogglesOwnModsAndChangedConfigs() throws Exception {
        byte[] sodium = jar("sodium", Map.of());
        byte[] lithium = jar("lithium", Map.of());
        byte[] removed = jar("gone", Map.of());
        Path mods = instance.resolve("mods");
        Files.createDirectories(mods);
        Files.write(mods.resolve("sodium.jar"), sodium);
        Files.write(mods.resolve("lithium.jar.disabled"), lithium); // the player switched Lithium off
        Files.write(mods.resolve("gone.jar"), removed);
        Files.write(mods.resolve("my-own-mod.jar"), jar("mine", Map.of()));
        Files.createDirectories(instance.resolve("config"));
        Files.writeString(instance.resolve("config/changed.json"), "player edit");
        Files.writeString(instance.resolve("config/same.json"), "pack v1");

        PerformanceState state = new PerformanceState();
        state.packVersionId = "v1";
        state.files.put("mods/sodium.jar", managed("mods/sodium.jar", sodium, "AANobbMI"));
        state.files.put("mods/lithium.jar", managed("mods/lithium.jar", lithium, "gvQqBUqZ"));
        state.files.put("mods/gone.jar", managed("mods/gone.jar", removed, "goneGone"));
        state.disabled.add("gvQqBUqZ");
        state.overrides.put("config/changed.json", PerformancePack.sha512("pack v1".getBytes(StandardCharsets.UTF_8)));
        state.overrides.put("config/same.json", PerformancePack.sha512("pack v1".getBytes(StandardCharsets.UTF_8)));
        state.overrides.put("config/deleted.json", PerformancePack.sha512("pack v1".getBytes(StandardCharsets.UTF_8)));
        state.save(instance);

        PerformancePack.PackIndex index = new PerformancePack.PackIndex("OneClient", "v2", "1.21.11", "0.20.1", List.of(
                packFile("mods/sodium.jar", sodium, "AANobbMI"), packFile("mods/lithium.jar", lithium, "gvQqBUqZ")), List.of());
        Map<String, byte[]> overrides = new TreeMap<>();
        overrides.put("config/changed.json", "pack v2".getBytes(StandardCharsets.UTF_8));
        overrides.put("config/same.json", "pack v2".getBytes(StandardCharsets.UTF_8));
        overrides.put("config/deleted.json", "pack v2".getBytes(StandardCharsets.UTF_8));
        overrides.put("config/new.json", "pack v2".getBytes(StandardCharsets.UTF_8));
        PerformancePack.PackVersion version = new PerformancePack.PackVersion("v2", "v2", "1.21.11", "", "", "", -1);

        PerformancePack.Result result = PerformancePack.sync(instance, version, index, overrides, line -> {});

        assertEquals(0, result.downloaded());
        assertEquals(1, result.removed());
        assertTrue(Files.exists(mods.resolve("sodium.jar")));
        assertTrue(Files.exists(mods.resolve("lithium.jar.disabled")), "toggle kept");
        assertFalse(Files.exists(mods.resolve("lithium.jar")));
        assertFalse(Files.exists(mods.resolve("gone.jar")), "mod dropped from the pack is removed");
        assertTrue(Files.exists(mods.resolve("my-own-mod.jar")), "player's own mod untouched");
        assertEquals("player edit", Files.readString(instance.resolve("config/changed.json")));
        assertEquals("pack v2", Files.readString(instance.resolve("config/same.json")));
        assertFalse(Files.exists(instance.resolve("config/deleted.json")), "a config the player deleted stays deleted");
        assertEquals("pack v2", Files.readString(instance.resolve("config/new.json")));
        PerformanceState after = PerformanceState.load(instance);
        assertEquals("v2", after.packVersionId);
        assertTrue(after.disabled.contains("gvQqBUqZ"));
        assertEquals(2, after.files.size());
    }

    @Test
    void warnsBeforeSwitchingOffAModOthersNeed() throws Exception {
        Path mods = instance.resolve("mods");
        Files.createDirectories(mods);
        Files.write(mods.resolve("oneconfig.jar"), jar("oneconfig", Map.of()));
        Files.write(mods.resolve("polysprint.jar"), jar("polysprint", Map.of("oneconfig", "*", "minecraft", "*")));
        Files.write(mods.resolve("standalone.jar"), jar("standalone", Map.of("fabricloader", "*")));
        List<PerformanceMods.Mod> scanned = PerformanceMods.scan(instance, new PerformanceState());
        PerformanceMods.Mod oneconfig = find(scanned, "oneconfig");
        assertEquals(List.of("polysprint"), PerformanceMods.dependents(scanned, oneconfig).stream().map(PerformanceMods.Mod::id).toList());
        assertTrue(PerformanceMods.dependents(scanned, find(scanned, "standalone")).isEmpty());

        PerformanceMods.setEnabled(instance, new PerformanceState(), oneconfig, false);
        assertTrue(Files.exists(mods.resolve("oneconfig.jar.disabled")));
        scanned = PerformanceMods.scan(instance, new PerformanceState());
        assertEquals(List.of("oneconfig"), PerformanceMods.missingFor(scanned, find(scanned, "polysprint"))
                .stream().map(PerformanceMods.Mod::id).toList());
    }

    @Test
    void readsIdsOfBundledJars() throws Exception {
        Path mods = instance.resolve("mods");
        Files.createDirectories(mods);
        Files.write(mods.resolve("fabric-api.jar"), jar("fabric-api", Map.of(), Map.of("fabric-key-binding-api-v1",
                jar("fabric-key-binding-api-v1", Map.of()))));
        Files.write(mods.resolve("zoomify.jar"), jar("zoomify", Map.of("fabric-key-binding-api-v1", "*")));
        List<PerformanceMods.Mod> scanned = PerformanceMods.scan(instance, new PerformanceState());
        assertEquals(List.of("zoomify"), PerformanceMods.dependents(scanned, find(scanned, "fabric-api"))
                .stream().map(PerformanceMods.Mod::id).toList());
        assertTrue(PerformanceMods.unknownDependencies(scanned, find(scanned, "zoomify")).isEmpty());
    }

    @Test
    void addOwnModRejectsNonFabricJars() throws Exception {
        Path source = instance.resolve("plain.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(source))) {
            zip.putNextEntry(new ZipEntry("a.txt"));
            zip.write(1);
        }
        assertThrows(IOException.class, () -> PerformanceMods.addMod(instance, source));
        Path mod = instance.resolve("good.jar");
        Files.write(mod, jar("good", Map.of()));
        assertEquals("good.jar", PerformanceMods.addMod(instance, mod).getFileName().toString());
        assertThrows(IOException.class, () -> PerformanceMods.addMod(instance, mod), "no duplicates");
    }

    @Test
    void performanceProfilesAreHiddenFromTheHomeVersionList() throws Exception {
        Path versions = instance.resolve("versions");
        String id = PerformancePack.profileId("1.21.11", "0.20.1");
        Files.createDirectories(versions.resolve(id));
        Files.writeString(versions.resolve(id).resolve(id + ".json"), "{\"id\":\"" + id + "\",\"inheritsFrom\":\"1.21.11\"}");
        assertTrue(new MinecraftLauncher((major, output, downloads) -> Path.of("java")).findVersions(instance).isEmpty());
    }

    // ---- helpers -----------------------------------------------------------------------------------

    private static PerformanceMods.Mod find(List<PerformanceMods.Mod> mods, String id) {
        return mods.stream().filter(mod -> mod.id().equals(id)).findFirst().orElseThrow();
    }

    private static PerformanceState.Managed managed(String path, byte[] bytes, String project) {
        return new PerformanceState.Managed(path, PerformancePack.sha512(bytes), project, project);
    }

    private static PerformancePack.PackFile packFile(String path, byte[] bytes, String project) {
        return new PerformancePack.PackFile(path, "https://cdn.modrinth.com/data/" + project + "/x.jar",
                PerformancePack.sha512(bytes), "", bytes.length, project);
    }

    private static byte[] jar(String id, Map<String, String> depends) throws IOException {
        return jar(id, depends, Map.of());
    }

    private static byte[] jar(String id, Map<String, String> depends, Map<String, byte[]> nested) throws IOException {
        var out = new java.io.ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("fabric.mod.json"));
            var metadata = JSON.createObjectNode().put("schemaVersion", 1).put("id", id).put("name", id).put("version", "1.0");
            var dependencies = metadata.putObject("depends");
            depends.forEach(dependencies::put);
            zip.write(JSON.writeValueAsBytes(metadata));
            for (var entry : nested.entrySet()) {
                zip.putNextEntry(new ZipEntry("META-INF/jars/" + entry.getKey() + ".jar"));
                zip.write(entry.getValue());
            }
        }
        return out.toByteArray();
    }

    private static JsonNode index(String minecraft, String fabric, String extraLoader) throws IOException {
        String sha = "b".repeat(128);
        String extra = extraLoader.isEmpty() ? "" : ",\"" + extraLoader + "\":\"1.0\"";
        return JSON.readTree("""
                {"formatVersion":1,"game":"minecraft","versionId":"v2","name":"OneClient",
                 "dependencies":{"minecraft":"%s","fabric-loader":"%s"%s},
                 "files":[
                  {"path":"mods/sodium.jar","hashes":{"sha512":"%s"},"env":{"client":"required","server":"unsupported"},
                   "downloads":["https://cdn.modrinth.com/data/AANobbMI/versions/YDluZZCl/sodium.jar"],"fileSize":10},
                  {"path":"mods/servercore.jar","hashes":{"sha512":"%s"},"env":{"client":"unsupported","server":"required"},
                   "downloads":["https://cdn.modrinth.com/data/4WWQxlQP/versions/zg8VIycZ/servercore.jar"],"fileSize":10},
                  {"path":"mods/autotext.jar","hashes":{"sha512":"%s"},"env":{"client":"required","server":"unsupported"},
                   "downloads":["https://github.com/Polyfrost/AutoText/releases/download/0.1.2/autotext.jar"],"fileSize":10}
                 ]}""".formatted(minecraft, fabric, extra, sha, sha, sha));
    }

    @Test
    void stateRoundTrips() throws IOException {
        PerformanceState state = new PerformanceState();
        state.packVersionId = "KgJ1ywNu";
        state.memoryGb = 6;
        state.disabled.add("Iw9mZi4a");
        state.credits.add(new PerformancePack.Credit("Sodium", "CaffeineMC", "Polyform Shield", "https://modrinth.com/project/sodium", "mods/sodium.jar"));
        state.save(instance);
        PerformanceState loaded = PerformanceState.load(instance);
        assertEquals(6, loaded.memoryGb);
        assertEquals(state.disabled, loaded.disabled);
        assertEquals(state.credits, loaded.credits);
        assertArrayEquals(new byte[0], new byte[0]);
    }
}
