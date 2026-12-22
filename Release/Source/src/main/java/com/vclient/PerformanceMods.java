package com.vclient;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.core.json.JsonReadFeature;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The mods/ folder of the Performance instance: which mods are there, on (.jar) or off (.jar.disabled), what each
 * one provides and needs (read from fabric.mod.json, including the mods bundled inside it), and who added it.
 */
final class PerformanceMods {
    static final String DISABLED = ".disabled";
    /** Ids Fabric Loader itself provides, never a mod in the folder. */
    private static final Set<String> BUILT_IN = Set.of("minecraft", "java", "fabricloader", "fabric-loader", "mixinextras");
    private static final ObjectMapper LENIENT = JsonMapper.builder()
            .enable(JsonReadFeature.ALLOW_JAVA_COMMENTS, JsonReadFeature.ALLOW_TRAILING_COMMA,
                    JsonReadFeature.ALLOW_UNESCAPED_CONTROL_CHARS)
            .build();
    private static final int MAX_NESTED_BYTES = 32 * 1024 * 1024;

    private PerformanceMods() {}

    /**
     * One mod file. {@code provides} holds its id, its "provides" aliases and the ids of every mod bundled inside it;
     * {@code depends} the mod ids it needs (Fabric itself and Minecraft left out).
     */
    record Mod(Path file, boolean enabled, String id, String name, String version, Set<String> provides,
               Set<String> depends, boolean managed, String key, String projectId, List<String> authors,
               String license, String homepage) {
        String fileName() {
            return file.getFileName().toString();
        }
    }

    static boolean isMod(String relativePath) {
        return relativePath.startsWith("mods/") && relativePath.endsWith(".jar");
    }

    static Path modsDirectory(Path instance) {
        return instance.resolve("mods");
    }

    /** Every .jar and .jar.disabled in mods/, sorted by name. */
    static List<Mod> scan(Path instance, PerformanceState state) throws IOException {
        Path folder = modsDirectory(instance);
        List<Mod> mods = new ArrayList<>();
        if (!Files.isDirectory(folder)) return mods;
        Map<String, Set<String>> removedDepends = removedDependencies(instance);
        try (var files = Files.list(folder)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String name = file.getFileName().toString();
                boolean enabled = name.endsWith(".jar");
                if (!enabled && !name.endsWith(".jar" + DISABLED)) continue;
                String jarName = enabled ? name : name.substring(0, name.length() - DISABLED.length());
                PerformanceState.Managed managed = state.files.get("mods/" + jarName);
                mods.add(read(file, enabled, managed, removedDepends));
            }
        }
        mods.sort(Comparator.comparing(mod -> mod.name().toLowerCase(Locale.ROOT)));
        return mods;
    }

    private static Mod read(Path file, boolean enabled, PerformanceState.Managed managed,
                            Map<String, Set<String>> removedDepends) {
        Set<String> provides = new LinkedHashSet<>();
        Set<String> depends = new LinkedHashSet<>();
        String id = "";
        String name = file.getFileName().toString().replaceFirst("\\.jar(\\.disabled)?$", "");
        String version = "";
        List<String> authors = new ArrayList<>();
        String license = "";
        String homepage = "";
        try (InputStream input = Files.newInputStream(file)) {
            JsonNode metadata = readJar(input, provides, 0);
            if (metadata != null) {
                id = metadata.path("id").asText("");
                name = metadata.path("name").asText(id.isEmpty() ? name : id);
                version = metadata.path("version").asText("");
                metadata.path("depends").fieldNames().forEachRemaining(depends::add);
                for (JsonNode author : metadata.path("authors")) {
                    String authorName = author.isTextual() ? author.asText() : author.path("name").asText("");
                    if (!authorName.isBlank()) authors.add(authorName);
                }
                JsonNode licenseNode = metadata.path("license");
                if (licenseNode.isArray()) {
                    List<String> names = new ArrayList<>();
                    licenseNode.forEach(item -> names.add(item.asText()));
                    license = String.join(", ", names);
                } else {
                    license = licenseNode.asText("");
                }
                homepage = metadata.path("contact").path("homepage").asText(
                        metadata.path("contact").path("sources").asText(""));
            }
        } catch (IOException | RuntimeException e) {
            // An unreadable jar still shows in the list; it just has no dependency information.
        }
        depends.removeAll(BUILT_IN);
        depends.removeAll(removedDepends.getOrDefault(id, Set.of()));
        return new Mod(file, enabled, id, name, version, Set.copyOf(provides), Set.copyOf(depends), managed != null,
                managed == null ? "" : managed.key(), managed == null ? "" : managed.projectId(), List.copyOf(authors),
                license, homepage);
    }

    /**
     * Reads fabric.mod.json from a jar stream and adds the ids it provides (its own, "provides", and those of the
     * jars bundled in META-INF/jars) to {@code provides}. Returns the top-level metadata, or null for a non-Fabric jar.
     */
    private static JsonNode readJar(InputStream input, Set<String> provides, int depth) throws IOException {
        JsonNode metadata = null;
        List<byte[]> nested = new ArrayList<>();
        ZipInputStream zip = new ZipInputStream(input);
        ZipEntry entry;
        while ((entry = zip.getNextEntry()) != null) {
            if (entry.getName().equals("fabric.mod.json")) {
                metadata = LENIENT.readTree(zip.readNBytes(4 * 1024 * 1024));
            } else if (depth < 2 && entry.getName().startsWith("META-INF/jars/") && entry.getName().endsWith(".jar")) {
                nested.add(zip.readNBytes(MAX_NESTED_BYTES));
            }
        }
        if (metadata != null) {
            String id = metadata.path("id").asText("");
            if (!id.isEmpty()) provides.add(id);
            metadata.path("provides").forEach(alias -> provides.add(alias.asText()));
        }
        for (byte[] jar : nested) readJar(new ByteArrayInputStream(jar), provides, depth + 1);
        return metadata;
    }

    /** The pack's config/fabric_loader_dependencies.json "-depends" entries: dependencies OneClient removes. */
    private static Map<String, Set<String>> removedDependencies(Path instance) {
        Map<String, Set<String>> removed = new TreeMap<>();
        Path file = instance.resolve("config").resolve("fabric_loader_dependencies.json");
        if (!Files.isRegularFile(file)) return removed;
        try {
            JsonNode overrides = LENIENT.readTree(file.toFile()).path("overrides");
            overrides.fields().forEachRemaining(entry -> {
                Set<String> ids = new LinkedHashSet<>();
                entry.getValue().path("-depends").fieldNames().forEachRemaining(ids::add);
                if (!ids.isEmpty()) removed.put(entry.getKey(), ids);
            });
        } catch (IOException | RuntimeException e) {
            // Without the file every dependency counts, which only means more warnings.
        }
        return removed;
    }

    /** Enabled mods that would lose something they need if {@code target} were switched off. */
    static List<Mod> dependents(List<Mod> mods, Mod target) {
        List<Mod> result = new ArrayList<>();
        for (Mod mod : mods) {
            if (!mod.enabled() || mod.file().equals(target.file())) continue;
            for (String dependency : mod.depends()) {
                if (!target.provides().contains(dependency)) continue;
                boolean otherProvider = mods.stream().anyMatch(other -> other.enabled()
                        && !other.file().equals(target.file()) && other.provides().contains(dependency));
                if (!otherProvider) {
                    result.add(mod);
                    break;
                }
            }
        }
        return result;
    }

    /** Switched-off mods that {@code target} needs, so turning it on alone would not be enough. */
    static List<Mod> missingFor(List<Mod> mods, Mod target) {
        List<Mod> result = new ArrayList<>();
        for (String dependency : target.depends()) {
            boolean enabledProvider = mods.stream().anyMatch(mod -> mod.enabled() && mod.provides().contains(dependency));
            if (enabledProvider) continue;
            mods.stream().filter(mod -> !mod.enabled() && mod.provides().contains(dependency)).findFirst()
                    .filter(mod -> !result.contains(mod)).ifPresent(result::add);
        }
        return result;
    }

    /** Dependencies that no mod in the folder provides at all (on or off). */
    static List<String> unknownDependencies(List<Mod> mods, Mod target) {
        List<String> result = new ArrayList<>();
        for (String dependency : target.depends()) {
            if (mods.stream().noneMatch(mod -> mod.provides().contains(dependency))) result.add(dependency);
        }
        return result;
    }

    /** Renames {@code mod} to .jar or .jar.disabled and remembers the choice for pack mods. */
    static Path setEnabled(Path instance, PerformanceState state, Mod mod, boolean enabled) throws IOException {
        if (GameSession.running()) throw new IOException("Close Minecraft before switching mods on or off.");
        Path folder = modsDirectory(instance).toAbsolutePath().normalize();
        Path current = mod.file().toAbsolutePath().normalize();
        if (!folder.equals(current.getParent())) throw new IOException("That mod is not in the Performance mods folder.");
        String name = current.getFileName().toString();
        String jarName = name.endsWith(DISABLED) ? name.substring(0, name.length() - DISABLED.length()) : name;
        Path target = folder.resolve(enabled ? jarName : jarName + DISABLED);
        if (!target.equals(current)) {
            if (Files.exists(target)) throw new IOException(target.getFileName() + " already exists in the mods folder.");
            Files.move(current, target);
        }
        if (mod.managed()) {
            if (enabled) state.disabled.remove(mod.key());
            else state.disabled.add(mod.key());
            state.save(instance);
        }
        return target;
    }

    /** Copies a player's own mod into mods/. It is never touched by a pack update. */
    static Path addMod(Path instance, Path source) throws IOException {
        String name = source.getFileName().toString();
        if (!name.toLowerCase(Locale.ROOT).endsWith(".jar") || name.contains("..") || name.startsWith(".")) {
            throw new IOException("Pick a mod .jar file.");
        }
        boolean fabric = false;
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(source))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().equals("fabric.mod.json")) fabric = true;
            }
        } catch (IOException e) {
            throw new IOException(name + " is not a valid .jar file.", e);
        }
        if (!fabric) throw new IOException(name + " is not a Fabric mod (it has no fabric.mod.json).");
        Path folder = modsDirectory(instance);
        Files.createDirectories(folder);
        Path target = folder.resolve(name).normalize();
        if (!target.getParent().equals(folder.normalize())) throw new IOException("Invalid mod file name.");
        if (Files.exists(target) || Files.exists(folder.resolve(name + DISABLED))) {
            throw new IOException(name + " is already in the mods folder.");
        }
        Files.copy(source, target, StandardCopyOption.COPY_ATTRIBUTES);
        return target;
    }

    /** Credit for a file not hosted on Modrinth, from its own fabric.mod.json. */
    static PerformancePack.Credit creditFromJar(Path instance, String relativePath, String downloadUrl) {
        Path file = instance.resolve(relativePath);
        if (!Files.isRegularFile(file)) file = file.resolveSibling(file.getFileName() + DISABLED);
        String link = downloadUrl.replaceFirst("/releases/download/.*$", "");
        if (isMod(relativePath) && Files.isRegularFile(file)) {
            Mod mod = read(file, true, null, Map.of());
            return new PerformancePack.Credit(mod.name(), mod.authors().isEmpty() ? "Unknown" : String.join(", ", mod.authors()),
                    mod.license().isBlank() ? "Not stated" : mod.license(), mod.homepage().isBlank() ? link : mod.homepage(),
                    relativePath);
        }
        return new PerformancePack.Credit(relativePath.substring(relativePath.lastIndexOf('/') + 1), "Unknown",
                "Not stated", link, relativePath);
    }
}
