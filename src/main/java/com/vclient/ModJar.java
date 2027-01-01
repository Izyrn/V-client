package com.vclient;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/** What a Fabric mod jar says about itself (fabric.mod.json), including the mods packed inside it. */
record ModJar(Path file, List<Meta> mods) {
    /** {@code depends} and {@code breaks}: mod id -> version ranges, any of which may match. */
    record Meta(String id, String name, String version, List<String> provides,
                Map<String, List<String>> depends, Map<String, List<String>> breaks) {}

    /** Mods write raw line breaks inside JSON strings; Fabric accepts that, so this does too. */
    private static final ObjectMapper LENIENT = JsonMapper.builder()
            .enable(JsonReadFeature.ALLOW_UNESCAPED_CONTROL_CHARS).build();

    private record Seen(long size, long modified, ModJar jar) {}

    /** Jars read before: the Boost set is over a hundred files and is looked at on every launch. */
    private static final Map<Path, Seen> CACHE = new ConcurrentHashMap<>();

    /** Reads {@code file}; throws with a message for the player when it is not a Fabric mod. */
    static ModJar read(Path file) throws IOException {
        long size = Files.size(file), modified = Files.getLastModifiedTime(file).toMillis();
        Seen seen = CACHE.get(file);
        if (seen != null && seen.size() == size && seen.modified() == modified) return seen.jar();
        List<Meta> mods = new ArrayList<>();
        try (ZipFile zip = new ZipFile(file.toFile())) {
            ZipEntry own = zip.getEntry("fabric.mod.json");
            if (own == null) {
                String other = zip.getEntry("META-INF/neoforge.mods.toml") != null ? "NeoForge"
                        : zip.getEntry("META-INF/mods.toml") != null || zip.getEntry("mcmod.info") != null ? "Forge"
                        : zip.getEntry("quilt.mod.json") != null ? "Quilt" : null;
                throw new IOException(other == null ? "this is not a Minecraft mod"
                        : "this is a " + other + " mod, and VYRANS runs Fabric mods. Download its Fabric version");
            }
            JsonNode json = LENIENT.readTree(zip.getInputStream(own).readAllBytes());
            mods.add(parse(json));
            for (JsonNode j : json.path("jars")) {
                ZipEntry e = zip.getEntry(j.path("file").asText());
                if (e != null) readNested(zip.getInputStream(e).readAllBytes(), mods, 1);
            }
        } catch (ZipException | JsonProcessingException e) {
            throw new IOException("the file is damaged or did not finish downloading", e);
        }
        ModJar jar = new ModJar(file, mods);
        CACHE.put(file, new Seen(size, modified, jar));
        return jar;
    }

    private static void readNested(byte[] bytes, List<Meta> out, int depth) throws IOException {
        JsonNode json = null;
        Map<String, byte[]> jars = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                if (e.getName().equals("fabric.mod.json")) {
                    json = LENIENT.readTree(zip.readAllBytes());
                    if (json.path("jars").isEmpty()) break; // nothing more to find: skip unpacking the rest
                } else if (e.getName().endsWith(".jar")) {
                    jars.put(e.getName(), zip.readAllBytes());
                }
            }
        }
        if (json == null) return;
        out.add(parse(json));
        if (depth < 4) for (JsonNode j : json.path("jars")) {
            byte[] inner = jars.get(j.path("file").asText());
            if (inner != null) readNested(inner, out, depth + 1);
        }
    }

    private static Meta parse(JsonNode n) {
        List<String> provides = new ArrayList<>();
        n.path("provides").forEach(p -> provides.add(p.asText()));
        String id = n.path("id").asText();
        return new Meta(id, n.path("name").asText(id), n.path("version").asText(), provides,
                ranges(n.path("depends")), ranges(n.path("breaks")));
    }

    private static Map<String, List<String>> ranges(JsonNode n) {
        Map<String, List<String>> out = new HashMap<>();
        n.fields().forEachRemaining(e -> {
            List<String> any = new ArrayList<>();
            if (e.getValue().isArray()) e.getValue().forEach(v -> any.add(v.asText()));
            else any.add(e.getValue().asText());
            out.put(e.getKey(), any);
        });
        return out;
    }

    Meta own() {
        return mods.get(0);
    }

    /** The jar's own mod plus the nested mods it cannot start without. */
    List<Meta> needed() {
        List<Meta> out = new ArrayList<>(List.of(own()));
        for (int i = 0; i < out.size(); i++) {
            for (Meta m : mods) if (!out.contains(m) && out.get(i).depends().containsKey(m.id())) out.add(m);
        }
        return out;
    }

    /** True when every needed mod in the jar accepts {@code version} of {@code id} ("minecraft" or "java"). */
    boolean accepts(String id, String version) {
        return needed().stream().allMatch(m -> !m.depends().containsKey(id) || matches(m.depends().get(id), version));
    }

    // ------------------------------------------------------------ clashes

    /**
     * Mods that cannot run with another renderer but do not declare it themselves:
     * with the first mod present, the others have to go.
     */
    private static final Map<String, Set<String>> KNOWN_CLASHES = Map.of(
            "vulkanmod", Set.of("sodium", "sodium-extra", "polydium", "wwaypoints"));

    /**
     * Which jars of {@code base} have to stay out so Fabric accepts {@code chosen}: other copies of the same mod,
     * mods either side says it breaks, and then whatever needed one of those.
     */
    static Set<Path> clashing(List<ModJar> base, List<ModJar> chosen) {
        Set<Path> out = new HashSet<>();
        for (ModJar b : base) for (ModJar c : chosen) {
            if (b.own().id().equals(c.own().id()) || breaks(b, c) || breaks(c, b)
                    || KNOWN_CLASHES.getOrDefault(c.own().id(), Set.of()).contains(b.own().id())) out.add(b.file());
        }
        if (out.isEmpty()) return out;
        for (boolean changed = true; changed; ) {
            changed = false;
            List<ModJar> left = new ArrayList<>(chosen);
            for (ModJar b : base) if (!out.contains(b.file())) left.add(b);
            for (ModJar b : base) {
                if (out.contains(b.file())) continue;
                // Only what was fine before and is not now: a range this class misreads must not cost the player a mod.
                for (Meta m : b.needed()) for (var dep : m.depends().entrySet()) {
                    if (provided(base, dep.getKey(), dep.getValue()) && !provided(left, dep.getKey(), dep.getValue())) {
                        changed |= out.add(b.file());
                    }
                }
            }
        }
        return out;
    }

    private static boolean breaks(ModJar a, ModJar b) {
        for (Meta m : a.needed()) for (var e : m.breaks().entrySet()) {
            if (provided(List.of(b), e.getKey(), e.getValue())) return true;
        }
        return false;
    }

    static boolean provided(List<ModJar> jars, String id, List<String> ranges) {
        for (ModJar j : jars) for (Meta m : j.mods()) {
            if ((m.id().equals(id) || m.provides().contains(id)) && matches(ranges, m.version())) return true;
        }
        return false;
    }

    // ------------------------------------------------------------ Fabric version ranges

    static boolean matches(List<String> anyOf, String version) {
        return anyOf.isEmpty() || anyOf.stream().anyMatch(range -> {
            for (String term : range.trim().split("\\s+")) if (!term.isEmpty() && !matchesTerm(term, version)) return false;
            return true;
        });
    }

    private static boolean matchesTerm(String term, String version) {
        if (term.equals("*")) return true;
        String op = term.startsWith(">=") || term.startsWith("<=") ? term.substring(0, 2)
                : "><=~^".indexOf(term.charAt(0)) >= 0 ? term.substring(0, 1) : "=";
        String want = term.startsWith(op) ? term.substring(op.length()) : term;
        if (op.equals("=") && want.matches(".*\\.[xX*]")) { // 1.21.x
            String prefix = want.replaceAll("(\\.[xX*])+$", "");
            return compare(version, prefix + "-") >= 0 && compare(version, bump(prefix, parts(prefix).length - 1)) < 0;
        }
        int c = compare(version, want);
        return switch (op) {
            case ">=" -> c >= 0;
            case "<=" -> c <= 0;
            case ">" -> c > 0;
            case "<" -> c < 0;
            case "~" -> c >= 0 && compare(version, bump(want, 1)) < 0;
            case "^" -> c >= 0 && compare(version, bump(want, 0)) < 0;
            default -> c == 0;
        };
    }

    /** The first version after every version sharing {@code v}'s numbers up to {@code index}: bump("1.21.11", 1) is "1.22-". */
    private static String bump(String v, int index) {
        String[] p = parts(v);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < index; i++) out.append(i < p.length ? p[i] : "0").append('.');
        BigInteger last = index < p.length && p[index].matches("\\d+") ? new BigInteger(p[index]) : BigInteger.ZERO;
        return out.append(last.add(BigInteger.ONE)).append('-').toString();
    }

    private static String[] parts(String v) {
        return v.split("\\+", 2)[0].split("-", 2)[0].split("\\.");
    }

    /** Semantic version order: build text after + is ignored, and 1.0-beta comes before 1.0. */
    static int compare(String a, String b) {
        int c = compareDotted(parts(a), parts(b), "0");
        if (c != 0) return c;
        String[] pa = a.split("\\+", 2)[0].split("-", 2), pb = b.split("\\+", 2)[0].split("-", 2);
        if (pa.length == 1 || pb.length == 1) return Integer.compare(pb.length, pa.length);
        return compareDotted(pa[1].split("\\."), pb[1].split("\\."), "");
    }

    private static int compareDotted(String[] a, String[] b, String missing) {
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            String x = i < a.length ? a[i] : missing, y = i < b.length ? b[i] : missing;
            boolean nx = x.matches("\\d+"), ny = y.matches("\\d+");
            int c = nx && ny ? new BigInteger(x).compareTo(new BigInteger(y))
                    : x.isEmpty() || y.isEmpty() ? Integer.compare(x.length(), y.length())
                    : nx != ny ? (nx ? -1 : 1) : x.compareTo(y);
            if (c != 0) return c;
        }
        return 0;
    }
}
