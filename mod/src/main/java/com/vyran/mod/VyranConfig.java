package com.vyran.mod;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/** On/off switches for the in-game modules, saved in config/vyran.properties. */
public final class VyranConfig {
    public static final Map<String, Boolean> MODULES = new LinkedHashMap<>();
    private static Path file;

    static {
        MODULES.put("FPS", true);
        MODULES.put("CPS", true);
        MODULES.put("Coordinates", false);
        MODULES.put("Keystrokes", true);
        MODULES.put("Toggle Sprint", false);
        MODULES.put("Now Playing", false);
    }

    private VyranConfig() {}

    public static boolean on(String module) {
        return MODULES.getOrDefault(module, false);
    }

    public static void toggle(String module) {
        MODULES.put(module, !on(module));
        save();
    }

    static void load(Path configDir) {
        file = configDir.resolve("vyran.properties");
        if (!Files.isRegularFile(file)) return;
        Properties p = new Properties();
        try (var in = Files.newInputStream(file)) {
            p.load(in);
        } catch (IOException e) {
            return;
        }
        for (String k : MODULES.keySet()) {
            String v = p.getProperty(k.replace(' ', '_'));
            if (v != null) MODULES.put(k, Boolean.parseBoolean(v));
        }
    }

    static void save() {
        if (file == null) return;
        Properties p = new Properties();
        MODULES.forEach((k, v) -> p.setProperty(k.replace(' ', '_'), v.toString()));
        try {
            Files.createDirectories(file.getParent());
            try (var out = Files.newOutputStream(file)) {
                p.store(out, "VYRAN");
            }
        } catch (IOException ignored) {
        }
    }
}
