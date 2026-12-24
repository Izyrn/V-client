package com.vclient;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Headless launcher: installs mods and launches the game without the GUI. */
public class Launcher {
    public static void main(String[] args) throws Exception {
        Path home = Path.of(System.getenv("APPDATA"), "VYRAN");
        Account account = Account.load(home.resolve("account.json"));
        if (account == null) account = Account.offline("Player");
        Settings settings = Settings.load(home.resolve("settings.json"));
        String version = args.length > 0 ? args[0] : settings.version();
        if (version.isEmpty()) version = "26.4";
        boolean bench = args.length > 1 && args[1].equals("bench");

        System.out.println("VYRAN headless: version=" + version + " account=" + account.name()
                + " mods=" + settings.enabledMods().size() + " bench=" + bench);

        GameInstaller.Prepared prepared = new GameInstaller(home).prepare(
                version, account, settings,
                (step, f) -> System.out.println("[" + (int) (f * 100) + "%] " + step),
                System.out::println);

        List<String> command = new ArrayList<>(prepared.command());
        Boost.preferDedicatedGpu(settings.dedicatedGpu(), Path.of(command.get(0)));

        Path result = prepared.gameDir().resolve("vyran-benchmark.txt");
        if (bench) {
            command.add(1, "-Dvyran.bench=60");
            Files.deleteIfExists(result);
        }

        System.out.println("Launching Minecraft " + version + " with " + settings.memoryGb() + " GB");
        Process process = new ProcessBuilder(command).directory(prepared.gameDir().toFile())
                .redirectErrorStream(true).inheritIO().start();
        int code = process.waitFor();
        System.out.println("Minecraft exited: " + code);

        if (bench && Files.isRegularFile(result)) {
            System.out.println("=== BENCHMARK ===");
            System.out.println(Files.readString(result));
        }
    }
}
