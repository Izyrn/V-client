package com.vyran.mod;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Started with -Dvyran.bench=SECONDS: opens (or creates) a fixed-seed world, waits for chunks, then spins the camera
 * and samples FPS once a second. Writes vyran-benchmark.txt in the game folder and closes the game.
 */
final class Benchmark {
    private static final String WORLD = "vyran-benchmark";
    private static final int WARMUP_SECONDS = 15;

    private enum State { OFF, WAIT_TITLE, LOADING, WARMUP, MEASURE, DONE }

    private static State state = State.OFF;
    private static int seconds;
    private static int ticks;
    private static final List<Integer> samples = new ArrayList<>();

    private Benchmark() {}

    static void init() {
        String prop = System.getProperty("vyran.bench");
        if (prop == null) return;
        seconds = Math.max(10, Integer.parseInt(prop));
        state = State.WAIT_TITLE;
        ClientTickEvents.END_CLIENT_TICK.register(Benchmark::tick);
    }

    private static void tick(Minecraft mc) {
        switch (state) {
            case WAIT_TITLE -> {
                if ((mc.gui.screen() instanceof TitleScreen || mc.gui.screen() instanceof VyranTitleScreen) && mc.level == null) {
                    state = State.LOADING;
                    // Nobody touches the keys during the test, so the AFK limiter would cap it at 30 FPS.
                    mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
                    if (mc.getLevelSource().levelExists(WORLD)) {
                        mc.createWorldOpenFlows().openWorld(WORLD, () -> {});
                    } else {
                        LevelSettings settings = new LevelSettings("VYRAN Benchmark", GameType.CREATIVE,
                                new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false), false,
                                WorldDataConfiguration.DEFAULT);
                        mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(20261223L, true, false),
                                WorldPresets::createNormalWorldDimensions, mc.gui.screen());
                    }
                    System.out.println("[VYRAN-BENCH] opening world");
                }
            }
            case LOADING -> {
                if (mc.player != null && mc.level != null && mc.gui.screen() == null) {
                    state = State.WARMUP;
                    ticks = 0;
                    System.out.println("[VYRAN-BENCH] in world, warming up " + WARMUP_SECONDS + "s");
                }
            }
            case WARMUP -> {
                if (++ticks >= WARMUP_SECONDS * 20) {
                    state = State.MEASURE;
                    ticks = 0;
                }
            }
            case MEASURE -> {
                if (mc.player == null) return;
                mc.player.setYRot(mc.player.getYRot() + 1.5f);
                mc.player.setXRot(0f);
                if (++ticks % 20 == 0) {
                    samples.add(mc.getFps());
                    System.out.println("[VYRAN-BENCH] fps=" + mc.getFps());
                }
                if (ticks >= seconds * 20) finish(mc);
            }
            default -> {}
        }
    }

    private static void finish(Minecraft mc) {
        state = State.DONE;
        List<Integer> sorted = new ArrayList<>(samples);
        Collections.sort(sorted);
        double avg = sorted.stream().mapToInt(Integer::intValue).average().orElse(0);
        int min = sorted.isEmpty() ? 0 : sorted.get(0);
        int low = sorted.isEmpty() ? 0 : sorted.get(Math.max(0, (int) Math.floor(sorted.size() * 0.05) - 0));
        String result = String.format("avg=%.0f min=%d low5=%d max=%d samples=%d", avg, min, low,
                sorted.isEmpty() ? 0 : sorted.get(sorted.size() - 1), sorted.size());
        System.out.println("[VYRAN-BENCH] RESULT " + result);
        try {
            Files.writeString(FabricLoader.getInstance().getGameDir().resolve("vyran-benchmark.txt"), result + "\n");
        } catch (Exception ignored) {
        }
        mc.stop();
    }

    static void drawOverlay(GuiGraphicsExtractor g, Font font) {
        if (state != State.WARMUP && state != State.MEASURE) return;
        String text = state == State.WARMUP ? "VYRAN BENCHMARK · loading chunks " + (ticks / 20) + "/" + WARMUP_SECONDS + "s"
                : "VYRAN BENCHMARK · " + (ticks / 20) + "/" + seconds + "s";
        int w = font.width(text);
        int x = (g.guiWidth() - w) / 2;
        g.fill(x - 6, 4, x + w + 6, 18, 0xCC000000);
        g.fill(x - 6, 4, x + w + 6, 5, VyranMod.ACCENT);
        g.text(font, text, x, 7, VyranMod.ACCENT, false);
    }
}
