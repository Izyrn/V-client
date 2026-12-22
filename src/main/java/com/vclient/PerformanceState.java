package com.vclient;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What the Performance profile installed into its instance folder ({@value PerformancePack#STATE_FILE}): the pack
 * version, every pack-managed file with the sha512 it was installed with, the configs as the pack wrote them, the
 * mods the player switched off (by Modrinth project, so the choice survives a mod update), memory, and credits.
 */
final class PerformanceState {
    private static final ObjectMapper JSON = new ObjectMapper();

    record Managed(String path, String sha512, String key, String projectId) {}

    String packVersionId = "";
    String packVersion = "";
    String minecraft = "";
    String fabricLoader = "";
    int memoryGb = PerformancePack.DEFAULT_MEMORY_GB;
    final Map<String, Managed> files = new LinkedHashMap<>();
    final Map<String, String> overrides = new TreeMap<>();
    final Set<String> disabled = new LinkedHashSet<>();
    final List<PerformancePack.Credit> credits = new ArrayList<>();

    boolean installed() {
        return !files.isEmpty() && !packVersionId.isEmpty();
    }

    PerformanceState copy() {
        PerformanceState copy = new PerformanceState();
        copy.packVersionId = packVersionId;
        copy.packVersion = packVersion;
        copy.minecraft = minecraft;
        copy.fabricLoader = fabricLoader;
        copy.memoryGb = memoryGb;
        copy.files.putAll(files);
        copy.overrides.putAll(overrides);
        copy.disabled.addAll(disabled);
        copy.credits.addAll(credits);
        return copy;
    }

    static PerformanceState load(Path instance) throws IOException {
        PerformanceState state = new PerformanceState();
        Path file = instance.resolve(PerformancePack.STATE_FILE);
        if (!Files.isRegularFile(file)) return state;
        JsonNode root = JSON.readTree(file.toFile());
        state.packVersionId = root.path("packVersionId").asText("");
        state.packVersion = root.path("packVersion").asText("");
        state.minecraft = root.path("minecraft").asText("");
        state.fabricLoader = root.path("fabricLoader").asText("");
        state.memoryGb = Math.clamp(root.path("memoryGb").asInt(PerformancePack.DEFAULT_MEMORY_GB), 1,
                LauncherSettings.maxMemory());
        for (JsonNode managed : root.path("files")) {
            String path = managed.path("path").asText("");
            state.files.put(path, new Managed(path, managed.path("sha512").asText(""),
                    managed.path("key").asText(""), managed.path("projectId").asText("")));
        }
        root.path("overrides").fields().forEachRemaining(entry -> state.overrides.put(entry.getKey(), entry.getValue().asText("")));
        root.path("disabled").forEach(key -> state.disabled.add(key.asText()));
        for (JsonNode credit : root.path("credits")) {
            state.credits.add(new PerformancePack.Credit(credit.path("name").asText(""), credit.path("authors").asText(""),
                    credit.path("license").asText(""), credit.path("url").asText(""), credit.path("path").asText("")));
        }
        return state;
    }

    void save(Path instance) throws IOException {
        ObjectNode root = JSON.createObjectNode();
        root.put("packVersionId", packVersionId);
        root.put("packVersion", packVersion);
        root.put("minecraft", minecraft);
        root.put("fabricLoader", fabricLoader);
        root.put("memoryGb", memoryGb);
        ArrayNode managed = root.putArray("files");
        for (Managed file : files.values()) {
            managed.addObject().put("path", file.path()).put("sha512", file.sha512()).put("key", file.key())
                    .put("projectId", file.projectId());
        }
        ObjectNode written = root.putObject("overrides");
        overrides.forEach(written::put);
        ArrayNode off = root.putArray("disabled");
        disabled.forEach(off::add);
        ArrayNode credited = root.putArray("credits");
        for (PerformancePack.Credit credit : credits) {
            credited.addObject().put("name", credit.name()).put("authors", credit.authors())
                    .put("license", credit.license()).put("url", credit.url()).put("path", credit.path());
        }
        Files.createDirectories(instance);
        Path file = instance.resolve(PerformancePack.STATE_FILE);
        Path temporary = Files.createTempFile(instance, ".vyrn-state-", ".tmp");
        try {
            JSON.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), root);
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
