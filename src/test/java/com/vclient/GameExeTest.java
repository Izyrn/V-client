package com.vclient;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class GameExeTest {
    @TempDir Path tmp;

    @Test
    void renamesACopyAndRepairsIt() throws Exception {
        Path source = Path.of(System.getProperty("java.home"), "bin", "javaw.exe");
        Assumptions.assumeTrue(Files.isRegularFile(source));
        Path javaw = Files.copy(source, tmp.resolve("javaw.exe"));

        Path exe = GameExe.named(javaw);
        assertEquals("vyran-game.exe", exe.getFileName().toString());
        byte[] made = Files.readAllBytes(exe);
        assertTrue(new String(made, StandardCharsets.ISO_8859_1).contains(
                new String("vyran-game\0".getBytes(StandardCharsets.UTF_16LE), StandardCharsets.ISO_8859_1)));
        assertEquals(-1, Files.mismatch(source, javaw));

        Files.writeString(exe, "broken");
        assertArrayEquals(made, Files.readAllBytes(GameExe.named(javaw)));
    }

    @Test
    void keepsJavaWhenItCannotBeRenamed() throws Exception {
        assertEquals(Path.of("javaw.exe"), GameExe.named(Path.of("javaw.exe")));
        Path bad = Files.writeString(tmp.resolve("javaw.exe"), "not a program").toAbsolutePath();
        assertEquals(bad, GameExe.named(bad));
    }
}
