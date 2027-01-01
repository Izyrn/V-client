package com.vclient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * Gives the game its own name in Windows. Task Manager shows a program's built-in description, which for Java is the
 * vendor's ("Zulu Platform x64 Architecture"). This makes a copy of javaw.exe next to it, called vyran-game.exe,
 * with that description changed. The original stays untouched, so its integrity check keeps working.
 */
final class GameExe {
    static final String NAME = "vyran-game";

    private GameExe() {}

    /** The renamed copy of {@code javaw}, or {@code javaw} itself when a copy cannot be made. */
    static Path named(Path javaw) {
        if (!javaw.isAbsolute() || !javaw.getFileName().toString().equalsIgnoreCase("javaw.exe")) return javaw;
        Path exe = javaw.resolveSibling(NAME + ".exe");
        try {
            byte[] want = describe(Files.readAllBytes(javaw), NAME);
            // Compared on every start, so a changed or outdated copy is replaced. A running game keeps its copy open.
            if (!Files.isRegularFile(exe) || !Arrays.equals(Files.readAllBytes(exe), want)) Files.write(exe, want);
            return exe;
        } catch (IOException | RuntimeException e) {
            return javaw; // only the name is lost
        }
    }

    /** {@code pe} with its FileDescription replaced; the new text must fit in the space of the old one. */
    static byte[] describe(byte[] pe, String description) throws IOException {
        byte[] out = pe.clone();
        byte[] key = "FileDescription\0".getBytes(StandardCharsets.UTF_16LE);
        int at = indexOf(out, key);
        if (at < 4) throw new IOException("no FileDescription");
        int room = u16(out, at - 4) * 2; // wValueLength, in characters including the final zero
        int value = at + key.length;
        while (u16(out, value) == 0) value += 2; // alignment
        byte[] text = (description + "\0").getBytes(StandardCharsets.UTF_16LE);
        if (text.length > room) throw new IOException("description too long");
        Arrays.fill(out, value, value + room, (byte) 0);
        System.arraycopy(text, 0, out, value, text.length);

        // The vendor's signature does not cover the changed file, so drop it instead of leaving an invalid one.
        int optional = i32(out, 60) + 24;
        int security = optional + (u16(out, optional) == 0x20b ? 112 : 96) + 4 * 8;
        int start = i32(out, security), size = i32(out, security + 4);
        Arrays.fill(out, security, security + 8, (byte) 0);
        return start > 0 && start + size == out.length ? Arrays.copyOf(out, start) : out;
    }

    private static int indexOf(byte[] data, byte[] key) {
        for (int i = 0; i <= data.length - key.length; i++) {
            if (Arrays.equals(data, i, i + key.length, key, 0, key.length)) return i;
        }
        return -1;
    }

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xff) | (b[i + 1] & 0xff) << 8;
    }

    private static int i32(byte[] b, int i) {
        return u16(b, i) | u16(b, i + 2) << 16;
    }
}
