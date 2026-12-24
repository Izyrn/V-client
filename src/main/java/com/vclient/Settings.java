package com.vclient;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Launcher settings, saved as settings.json in the VYRAN folder. */
record Settings(String version, int memoryGb, List<String> enabledMods, boolean uncapFps, boolean dedicatedGpu) {
    static Settings defaults() {
        int ram = (int) (((com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory
                .getOperatingSystemMXBean()).getTotalMemorySize() >> 30);
        int memory = ram >= 16 ? 6 : ram >= 8 ? 4 : 2;
        return new Settings("", memory, Boost.MODS.stream().map(Boost.Mod::slug).toList(), true, true);
    }

    Settings withVersion(String v) { return new Settings(v, memoryGb, enabledMods, uncapFps, dedicatedGpu); }
    Settings withMemory(int m) { return new Settings(version, m, enabledMods, uncapFps, dedicatedGpu); }
    Settings withMods(List<String> m) { return new Settings(version, memoryGb, List.copyOf(m), uncapFps, dedicatedGpu); }
    Settings withUncap(boolean u) { return new Settings(version, memoryGb, enabledMods, u, dedicatedGpu); }
    Settings withGpu(boolean g) { return new Settings(version, memoryGb, enabledMods, uncapFps, g); }

    static Settings load(Path file) {
        Settings d = defaults();
        try {
            if (!Files.isRegularFile(file)) return d;
            JsonNode n = Http.JSON.readTree(Files.readString(file));
            List<String> mods = new ArrayList<>();
            if (n.has("mods")) {
                n.path("mods").forEach(m -> mods.add(m.asText()));
                Set<String> current = Boost.MODS.stream().map(Boost.Mod::slug).collect(java.util.stream.Collectors.toSet());
                for (Boost.Mod m : Boost.MODS) if (!mods.contains(m.slug())) mods.add(m.slug());
                mods.removeIf(s -> !current.contains(s));
            } else mods.addAll(d.enabledMods());
            return new Settings(n.path("version").asText(""), Math.max(1, n.path("memoryGb").asInt(d.memoryGb())),
                    mods, n.path("uncapFps").asBoolean(true), n.path("dedicatedGpu").asBoolean(true));
        } catch (IOException e) {
            return d;
        }
    }

    void save(Path file) throws IOException {
        ObjectNode n = Http.JSON.createObjectNode().put("version", version).put("memoryGb", memoryGb)
                .put("uncapFps", uncapFps).put("dedicatedGpu", dedicatedGpu);
        enabledMods.forEach(n.putArray("mods")::add);
        Files.createDirectories(file.getParent());
        Files.writeString(file, n.toPrettyString());
    }
}
