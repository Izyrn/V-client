package com.vclient;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real install + launch of the Performance profile (downloads everything, opens a game window). Off by default:
 * {@code mvn test -Dtest=PerformanceLiveProbe -Dperf.live=true -Dperf.minecraft=<VYRN minecraft folder>}.
 * The instance goes into the test data folder (vyrn.dataDir), never the player's real instances.
 */
@EnabledIfSystemProperty(named = "perf.live", matches = "true")
class PerformanceLiveProbe {
    @Test
    void installsAndReachesTheMainMenu() throws Exception {
        Path minecraft = Path.of(System.getProperty("perf.minecraft"));
        String version = System.getProperty("perf.version", "1.21.11");
        MinecraftLauncher launcher = new MinecraftLauncher(new JavaRuntimeManager()::resolve);
        PerformancePack.Result result = PerformancePack.install(launcher, minecraft, version, System.out::println);
        System.out.println("RESULT " + result);
        Path instance = PerformancePack.instanceDirectory(version);
        if (Boolean.getBoolean("perf.installOnly")) return;
        PerformanceState state = PerformanceState.load(instance);
        MinecraftLauncher.InstalledVersion profile = PerformancePack.installedProfile(minecraft, state);
        Path log = instance.resolve("logs").resolve("latest.log");
        Files.deleteIfExists(log);
        Thread game = new Thread(() -> {
            try {
                launcher.launchInstance(minecraft, instance, profile, state.memoryGb,
                        PlayerAccount.offline("PerfProbe"), line -> System.out.println("GAME " + line), false);
            } catch (Exception e) {
                System.out.println("LAUNCH FAILED " + e.getMessage());
            }
        });
        game.start();
        long deadline = System.nanoTime() + Duration.ofMinutes(8).toNanos();
        boolean menu = false;
        while (System.nanoTime() < deadline && game.isAlive()) {
            Thread.sleep(3000);
            if (Files.isRegularFile(log) && Files.readString(log).contains("Sound engine started")) {
                Thread.sleep(40_000); // stay on the title screen a while to catch late errors
                menu = game.isAlive();
                break;
            }
        }
        ProcessHandle.current().descendants().forEach(ProcessHandle::destroy);
        game.join(30_000);
        System.out.println("MAIN_MENU_REACHED=" + menu + " LOG=" + log);
        assertTrue(menu, "the game did not reach the main menu; see " + log);
    }
}
