package com.vyran.mod;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Restarts Minecraft with the same command it was started with. Fabric loads mods (and their mixins) only while
 * the game starts, so this is how newly downloaded mods get loaded.
 */
public final class Restart {
    private Restart() {}

    public static void now() {
        List<String> cmd = new ArrayList<>();
        Path javaw = Path.of(System.getProperty("java.home"), "bin", File.separatorChar == '\\' ? "javaw.exe" : "java");
        // The launcher starts the game from a renamed copy, so Windows shows "vyran-game"; keep that name.
        Path named = javaw.resolveSibling("vyran-game.exe");
        cmd.add((java.nio.file.Files.isRegularFile(named) ? named : javaw).toString());
        cmd.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
        cmd.add("-cp");
        cmd.add(System.getProperty("java.class.path"));
        String main = System.getProperty("sun.java.command", "net.fabricmc.loader.impl.launch.knot.KnotClient");
        cmd.add(main.split(" ", 2)[0]);
        for (String a : FabricLoader.getInstance().getLaunchArguments(false)) cmd.add(a);

        File dir = FabricLoader.getInstance().getGameDir().toFile();
        // Start the new game only once this one has shut down, so they never fight over the same files.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                new ProcessBuilder(cmd).directory(dir).redirectErrorStream(true)
                        .redirectOutput(new File(dir, "logs/vyran-restart.log")).start();
            } catch (Exception e) {
                System.err.println("[VYRAN] Restart failed: " + e);
            }
        }, "VYRAN restart"));
        Minecraft.getInstance().stop();
    }
}
