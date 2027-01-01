package com.vclient;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/** Everything about dropped files that works without the network. */
class DroppedModsTest {
    @TempDir Path tmp;
    private Path root;
    private DroppedMods dropped;

    @BeforeEach
    void setUp() {
        root = tmp.resolve("VYRAN");
        dropped = new DroppedMods(root, s -> {});
    }

    private static Path zip(Path file, Map<String, byte[]> entries) throws IOException {
        Files.createDirectories(file.getParent());
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(file))) {
            for (var e : entries.entrySet()) {
                z.putNextEntry(new ZipEntry(e.getKey()));
                z.write(e.getValue());
            }
        }
        return file;
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static Path mod(Path file, String id, String version, String rest) throws IOException {
        return zip(file, Map.of("fabric.mod.json", utf8("{\"schemaVersion\":1,\"id\":\"" + id + "\",\"version\":\"" + version + "\"" + rest + "}")));
    }

    private Path pack(String loader, Map<String, byte[]> extra) throws IOException {
        Map<String, byte[]> all = new LinkedHashMap<>(extra);
        all.put("modrinth.index.json", utf8("{\"name\":\"Test Pack!\",\"files\":[],\"dependencies\":{\"minecraft\":\"1.21.11\",\"" + loader + "\":\"1\"}}"));
        return zip(tmp.resolve("p.mrpack"), all);
    }

    private DroppedMods.Result drop(Path file) {
        List<DroppedMods.Result> r = dropped.add(List.of(file), "1.21.11", List.of("26.4", "1.21.11"), s -> {});
        assertEquals(1, r.size(), r.toString());
        return r.get(0);
    }

    @Test
    void fabricVersionRanges() {
        String[][] yes = {{"*", "1"}, {"1.21.x", "1.21.11"}, {"~1.21.9", "1.21.11"}, {">=1.21.11- <1.21.12-", "1.21.11"},
                {">1.21.10", "1.21.11"}, {">=1.21.6-rc.1", "1.21.6"}, {"^2.1", "2.9"}, {"1.21", "1.21.0"},
                {">=0.140.0+1.21.11", "0.141.2+1.21.11"}, {"<=0.6.6", "0.6.6+mc1.21"}, {">=21", "25"}};
        String[][] no = {{"1.21.x", "1.22"}, {"~1.21.9", "1.22"}, {"~1.21.11", "26.4"}, {">=1.21.11 <1.22", "26.4"},
                {"^2.1", "3.0"}, {"1.21.11", "1.21.1"}, {">=22", "21"}, {">=1.0", "1.0-beta.1"}, {"<1.22-", "1.22-pre1"}};
        for (String[] t : yes) assertTrue(ModJar.matches(List.of(t[0]), t[1]), t[0] + " should accept " + t[1]);
        for (String[] t : no) assertFalse(ModJar.matches(List.of(t[0]), t[1]), t[0] + " should refuse " + t[1]);
        assertTrue(ModJar.matches(List.of("1.20", "1.21"), "1.21"));
    }

    @Test
    void vulkanModTurnsOffSodiumAndWhatNeedsIt() throws IOException {
        Path base = root.resolve("base");
        Path sodium = mod(base.resolve("sodium.jar"), "sodium", "0.8.0", "");
        Path extra = mod(base.resolve("extra.jar"), "sodium-extra", "1", ",\"depends\":{\"sodium\":\">=0.8\"}");
        Path paths = mod(base.resolve("paths.jar"), "paths", "1", ",\"depends\":{\"sodium\":\"*\"}");
        mod(base.resolve("lithium.jar"), "lithium", "1", ",\"depends\":{\"never-there\":\"*\"}");
        Path vulkan = mod(tmp.resolve("v.jar"), "vulkanmod", "1", "");
        assertEquals(Set.of(sodium, extra, paths), ModJar.clashing(DroppedMods.jars(base), List.of(ModJar.read(vulkan))));
    }

    @Test
    void declaredBreaksAndDuplicatesStayOut() throws IOException {
        Path base = root.resolve("base");
        Path a = mod(base.resolve("a.jar"), "a", "1.0", "");
        Path b = mod(base.resolve("b.jar"), "b", "1.0", ",\"breaks\":{\"mine\":\"<3\"}");
        mod(base.resolve("c.jar"), "c", "1.0", ",\"breaks\":{\"mine\":\"<1\"}");
        Path same = mod(base.resolve("old-mine.jar"), "mine", "1.0", "");
        Path mine = mod(tmp.resolve("mine.jar"), "mine", "2.0", ",\"breaks\":{\"a\":\"*\"}");
        assertEquals(Set.of(a, b, same), ModJar.clashing(DroppedMods.jars(base), List.of(ModJar.read(mine))));
    }

    @Test
    void launchListKeepsTheUserModsFolderAndLeavesOutClashes() throws IOException {
        Path base = root.resolve("boost-mods/1.21.11");
        mod(base.resolve("sodium.jar"), "sodium", "1", "");
        Path ok = mod(base.resolve("ok.jar"), "ok", "1", "");
        assertEquals(base + java.io.File.pathSeparator + dropped.userMods("1.21.11"), dropped.addMods(base, null, "1.21.11"));
        mod(dropped.userMods("1.21.11").resolve("v.jar"), "vulkanmod", "1", "");
        String[] entries = dropped.addMods(base, null, "1.21.11").split(java.io.File.pathSeparator);
        assertEquals(dropped.userMods("1.21.11").toString(), entries[1]);
        assertEquals(List.of(ok.toString()), Files.readAllLines(Path.of(entries[0].substring(1))));
    }

    @Test
    void packInstallsSwitchesAndIsRemoved() throws IOException {
        Path options = root.resolve("game/options.txt");
        Files.createDirectories(options.getParent());
        Files.writeString(options, "mine");
        Path jar = mod(tmp.resolve("in.jar"), "in", "1", ",\"depends\":{\"java\":\">=25\"}");
        DroppedMods.Result r = drop(pack("fabric-loader", Map.of(
                "overrides/mods/in.jar", Files.readAllBytes(jar), "overrides/options.txt", utf8("theirs"),
                "overrides/config/x.json", utf8("shared"), "client-overrides/config/x.json", utf8("client"))));
        assertTrue(r.ok(), r.message());
        assertEquals("1.21.11", r.game());
        assertEquals("mine", Files.readString(options));
        assertEquals("client", Files.readString(root.resolve("game/config/x.json")));
        DroppedMods.Pack pack = dropped.activePack("1.21.11");
        assertEquals(1, DroppedMods.jars(pack.mods()).size());
        assertEquals(25, dropped.javaFor(21, pack, "1.21.11"));
        dropped.setOn(pack, false);
        assertNull(dropped.activePack("1.21.11"));
        assertEquals(21, dropped.javaFor(21, null, "1.21.11"));
        dropped.removePack(pack);
        assertTrue(dropped.packs().isEmpty());
        assertFalse(Files.exists(pack.dir()));
    }

    @Test
    void crashingPackFirstLosesBoostThenIsTurnedOff() throws IOException {
        drop(pack("fabric-loader", Map.of()));
        DroppedMods.Pack pack = dropped.activePack("1.21.11");
        assertTrue(pack.boost());
        assertNotNull(crash(pack));
        pack = dropped.activePack("1.21.11");
        assertFalse(pack.boost());
        assertNotNull(crash(pack));
        assertNull(dropped.activePack("1.21.11"));
        Files.createDirectories(root.resolve("game"));
        Files.writeString(root.resolve("game").resolve(GameInstaller.LOADED_MARKER), "ok");
        assertNull(crash(pack));
    }

    private DroppedMods.Pack crash(DroppedMods.Pack pack) throws IOException {
        return GameInstaller.changePackAfterCrash(new GameInstaller.Prepared(List.of(), root.resolve("game"),
                dropped.userMods("1.21.11"), pack), dropped);
    }

    @Test
    void packCannotEscapeTheGameFolder() throws IOException {
        DroppedMods.Result r = drop(pack("fabric-loader", Map.of("overrides/../../evil.txt", utf8("x"))));
        assertFalse(r.ok());
        assertFalse(Files.exists(root.resolve("evil.txt")) || Files.exists(tmp.resolve("evil.txt")));
        assertTrue(dropped.packs().isEmpty());
    }

    @Test
    void wrongFilesAreExplained() throws IOException {
        assertTrue(drop(pack("neoforge", Map.of())).message().contains("NeoForge"));
        assertTrue(drop(zip(tmp.resolve("f.jar"), Map.of("META-INF/mods.toml", utf8("x")))).message().contains("Forge"));
        assertTrue(drop(zip(tmp.resolve("c.zip"), Map.of("manifest.json", utf8("{\"manifestType\":\"minecraftModpack\"}")))).message().contains("CurseForge"));
        assertTrue(drop(zip(tmp.resolve("r.zip"), Map.of("pack.mcmeta", utf8("{}")))).message().contains("resource pack"));
        Path junk = Files.writeString(tmp.resolve("junk.mrpack"), "not a zip");
        assertTrue(drop(junk).message().contains("damaged"));
        assertFalse(drop(Files.writeString(tmp.resolve("junk.jar"), "not a zip")).ok());
    }

    @Test
    void removedModIsGoneAndLockedOneWaits() throws IOException {
        Path jar = mod(dropped.userMods("1.21.11").resolve("m.jar"), "m", "1", "");
        Files.writeString(jar.resolveSibling(".vyran-remove.txt"), "m.jar\n");
        assertTrue(dropped.mods("1.21.11").isEmpty());
        dropped.removeMod(jar);
        assertFalse(Files.exists(jar));
    }
}
